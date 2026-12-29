package dev.caraalink.aa

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.media.PlaybackStopper

/** On-phone stand-in for the car screen: a live, interactive Android Auto session for testing without the car. */
class AaPreviewActivity : Activity() {
    companion object {
        private const val MAX_PREVIEW_RESTARTS = 2
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    private var decoder: AaVideoDecoder? = null
    private var probe: AaSessionProbe? = null
    private val restartLock = Any()
    private var previewRestarts = 0

    private fun startProbe() {
        val existing = AaSessionProbe.active
        val target = existing ?: AaSessionProbe(
            this,
            AaSessionProbe.Config(
                // A listening-but-deaf gearhead server is wedged: fail quickly and
                // restart it instead of sitting on 8 x 15s read timeouts.
                preview = true,
                maxAttempts = 2,
                retryDelayMs = 500,
                handshakeTimeoutMs = 2_500,
                unlimitedReconnect = false,
            ),
        ).also { p ->
            p.onEstablished = { synchronized(restartLock) { previewRestarts = 0 } }
            p.onGaveUp = { onProbeGaveUp() }
        }
        target.attachVideoSink { ts, nal -> decoder?.feed(ts, nal) }
        probe = target
        if (existing == null) target.start()
    }

    private fun onProbeGaveUp() {
        if (isFinishing || isDestroyed) return
        val attempt: Int
        synchronized(restartLock) {
            if (previewRestarts >= MAX_PREVIEW_RESTARTS) return
            previewRestarts++
            attempt = previewRestarts
        }
        if (!AndroidAutoServer.canAutoRestart(this)) return
        Thread({
            val logger = DiagnosticLogger(this, "aa-preview")
            logger.log("preview handshake gave up -- restarting AA server ($attempt/$MAX_PREVIEW_RESTARTS)")
            val ok = AndroidAutoServer.restartBlocking(this) { logger.log("AA restart: $it") }
            if (!ok || isFinishing || isDestroyed) return@Thread
            // The restart opened AA's settings on top of us; Back returns to Car Preview.
            dev.caraalink.desktop.DirectAdb.runShellCommand(this, "input keyevent 4", { logger.log("return to preview: $it") })
            runCatching { Thread.sleep(800) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (AaSessionProbe.active == null) startProbe()
            }
        }, "AaPreview-restart").start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Otherwise the phone's ~30s screen timeout ends the AA session, gearhead
        // drops to EOF, and the next reconnect wedges its head-unit server.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showAaSession()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showAaSession() {
        // Must match what AaSessionProbe actually negotiates with the phone
        // (also configFromSettings) -- a decoder configured for a different
        // size than what's really arriving silently fails to produce frames.
        val config = AaServiceDiscovery.configFromSettings(this, preview = true)

        // Draw edge-to-edge with a black background, but pad the content to the safe area
        // (status bar, navigation/gesture bar, display cutout) so system chrome never covers
        // the AA top/bottom bars. The system bars stay visible.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val content = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            if (v.paddingLeft != safe.left || v.paddingTop != safe.top ||
                v.paddingRight != safe.right || v.paddingBottom != safe.bottom
            ) {
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            }
            insets
        }
        val surfaceView = SurfaceView(this)
        content.addView(surfaceView, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))

        // Fit (contain) the whole AA frame: scale by the smaller ratio and center it in the
        // safe content area, leaving black letterbox bars instead of cropping the AA top/bottom
        // bars to fill the phone's taller screen. The SurfaceView's own size/physical pixels
        // still map linearly to the negotiated AA resolution below, so touch stays accurate.
        content.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val targetW = config.resolution.width.toFloat()
            val targetH = config.resolution.height.toFloat()
            val availW = v.width
            val availH = v.height
            if (availW <= 0 || availH <= 0) return@addOnLayoutChangeListener
            val scale = minOf(availW / targetW, availH / targetH)
            val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
            val newW = (targetW * scale).toInt().coerceAtLeast(1)
            val newH = (targetH * scale).toInt().coerceAtLeast(1)
            if (lp.width != newW || lp.height != newH) {
                lp.width = newW
                lp.height = newH
                surfaceView.layoutParams = lp
            }
        }

        // Map this view's own pixels onto the AA video's coordinate space
        // (the resolution we told the phone we're rendering at) and forward
        // as touch events on the input channel -- lets this screen stand in
        // for the car head unit's touchscreen. ACTION_MOVE is coalesced to
        // one send per frame tick rather than one per raw pointer-move
        // event: at full rate a swipe can fire dozens of MotionEvents before
        // the previous send even reaches the phone, which is what made touch
        // feel laggy (on top of the logging fix in AaTlsChannel).
        // Multi-touch (pinch/rotate in Maps etc.): AA's TouchEvent.touch_location
        // is a repeated field (confirmed from mrmees/open-android-auto's
        // docs/protocol-reference.md, GPL-3.0, field numbers only) -- every
        // currently-down finger goes in one message, with actionIndex saying
        // which one triggered this particular down/up/move.
        var lastMoveAt = 0L
        surfaceView.setOnTouchListener { view, event ->
            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
                MotionEvent.ACTION_MOVE -> {
                    val now = System.currentTimeMillis()
                    if (now - lastMoveAt < 30) return@setOnTouchListener true
                    lastMoveAt = now
                    2
                }
                else -> return@setOnTouchListener false
            }
            val pointers = (0 until event.pointerCount).map { i ->
                val x = (event.getX(i) / view.width * config.resolution.width).toInt().coerceIn(0, config.resolution.width - 1)
                val y = (event.getY(i) / view.height * config.resolution.height).toInt().coerceIn(0, config.resolution.height - 1)
                Triple(x, y, event.getPointerId(i))
            }
            probe?.sendTouch(pointers, event.actionIndex, action)
            true
        }

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                val dec = AaVideoDecoder(config.resolution.width, config.resolution.height)
                dec.start(holder.surface)
                decoder = dec

                startProbe()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // Same fix as CarSession's real-car path: actually end the
                // session instead of just detaching the sink, so backing
                // out of the preview disconnects from the phone's own
                // head-unit-server mode instead of leaving it connected.
                probe?.stop()
                probe?.videoSink = null
                PlaybackStopper.pauseActiveMedia(this@AaPreviewActivity)
                decoder?.stop()
                decoder = null
            }
        })

        dev.caraalink.diagnostics.PerfStats.attachHud(this, root)

        setContentView(root)
        ViewCompat.requestApplyInsets(root)
    }

    override fun onBackPressed() {
        finish()
    }
}
