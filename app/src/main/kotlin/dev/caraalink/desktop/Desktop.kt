package dev.caraalink.desktop

import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Full-screen apps on the car ("car apps"): the app side of the shell helper.
 *
 * The phone's own wireless debugging (ADB over Wi-Fi) gives the helper shell rights
 * without Shizuku. The helper ([ShellDisplayService]) is started on demand through an
 * ADB shell and kept while a car session uses it.
 */
object Desktop {

    enum class Status { NEEDS_PAIRING, DEBUGGING_OFF, READY }

    private const val TAG = "Desktop"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var shell: IShellDisplay? = null
        private set
    private val waiting = mutableListOf<(IShellDisplay?) -> Unit>()

    fun status(context: Context): Status {
        if (!DirectAdb.paired(context)) return Status.NEEDS_PAIRING
        if (!DirectAdb.wirelessDebuggingEnabled(context) || !DirectAdb.wifiAvailable(context)) return Status.DEBUGGING_OFF
        return Status.READY
    }

    /** The one step that gets [status] closer to READY, run from a screen the driver is looking at. */
    fun fixNextStep(context: Context) {
        when (status(context)) {
            Status.NEEDS_PAIRING -> {
                DirectAdb.startPairing(context)
                runCatching {
                    context.startActivity(DirectAdb.developerSettingsIntent())
                }
            }
            Status.DEBUGGING_OFF -> runCatching {
                context.startActivity(DirectAdb.developerSettingsIntent())
            }
            Status.READY -> Unit
        }
    }

    /**
     * Hands the helper to [onReady] on the main thread, starting it if needed; null when it
     * can't start. Every caller gets an answer within [CONNECT_TIMEOUT_MS].
     */
    fun connect(context: Context, log: (String) -> Unit = {}, onReady: (IShellDisplay?) -> Unit) = main.post {
        shell?.let { if (it.asBinder().isBinderAlive) { onReady(it); return@post } }
        shell = null
        if (status(context) != Status.READY) {
            onReady(null)
            return@post
        }
        waiting += onReady
        main.postDelayed({
            if (waiting.remove(onReady)) {
                log("helper didn't answer in ${CONNECT_TIMEOUT_MS / 1000} s")
                // Next time start it from scratch instead of waiting on this attach forever.
                unbind()
                Thread({ DirectAdb.readHelperLog(context, log = log) }, "Desktop-shell-log").start()
                finish(null)
            }
        }, CONNECT_TIMEOUT_MS)
        if (launching) return@post
        launching = true
        helperLog = log
        log("starting helper (Wi-Fi ADB, port ${DirectAdb.connectPort(context)})")
        Thread({
            val ok = DirectAdb.launchHelper(context, log)
            if (!ok) {
                main.post {
                    launching = false
                    finish(null)
                }
            }
        }, "Desktop-helper-start").start()
    }

    /** AutoDeck's side of the helper's life: while this lives, the helper does too. */
    val appToken: IBinder = android.os.Binder()

    @Volatile private var launching = false
    @Volatile private var helperLog: (String) -> Unit = {}

    /** From [HelperProvider], on a binder thread. */
    internal fun onHelperAttached(binder: IBinder) = main.post {
        val s = IShellDisplay.Stub.asInterface(binder)
        launching = false
        runCatching { binder.linkToDeath({ main.post { if (shell === s) shell = null } }, 0) }
        shell = s
        helperLog("helper connected")
        finish(s)
    }

    private fun unbind() {
        runCatching { shell?.destroy() }
        shell = null
        launching = false
    }

    private const val CONNECT_TIMEOUT_MS = 25_000L

    private fun finish(s: IShellDisplay?) {
        val callbacks = waiting.toList()
        waiting.clear()
        callbacks.forEach { it(s) }
    }

    /**
     * Settings' "test" without a car: start the helper and have it make a small display.
     * [onResult] gets a one-line answer on the main thread; details go to the log.
     */
    fun selfTest(context: Context, log: (String) -> Unit, onResult: (ok: Boolean, text: String) -> Unit) {
        connect(context, log) { s ->
            if (s == null) {
                onResult(false, "helper didn't start")
                return@connect
            }
            val reader = android.media.ImageReader.newInstance(640, 360, android.graphics.PixelFormat.RGBA_8888, 2)
            val id = runCatching { s.create(reader.surface, 640, 360, 160) }.getOrElse { log("test display: $it"); -1 }
            runCatching { s.release() }
            reader.close()
            if (id < 0) onResult(false, "helper started, display failed") else onResult(true, "helper and display OK ($id)")
        }
    }

    /** Opens an app on the car display; off the main thread, since `am start` takes a moment. */
    fun launch(component: String, onError: (String) -> Unit = {}) {
        val s = shell ?: return onError("not connected")
        Thread({
            val err = runCatching { s.start(component) }.getOrElse { it.toString() }
            if (err != null) {
                Log.w(TAG, "launch $component: $err")
                main.post { onError(err) }
            }
        }, "Desktop-launch").start()
    }
}
