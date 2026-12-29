package dev.caraalink.link

import android.content.Context

import android.hardware.usb.UsbAccessory
import android.util.Log
import android.view.MotionEvent
import dev.caraalink.aa.AndroidAutoServer
import dev.caraalink.connection.ConnectionPhase
import dev.caraalink.connection.ConnectionStateHolder

import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.media.PlaybackStopper
import dev.caraalink.settings.AppSettings
import dev.caraalink.usb.UsbAccessoryConnection
import dev.caraalink.video.CarDisplay
import dev.caraalink.video.CarScreen
import dev.caraalink.video.CarVideoEncoder
import dev.caraalink.video.VideoQualityPolicy
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * One connection to the head unit: ADB transport, PXC control, mirror
 * control/data, H.264 encoder and what's on the car screen.
 */
class CarSession(
    private val context: Context,
    private val accessory: UsbAccessory?,
    /** Wireless sessions hand the running Android Auto session to the next car link instead of closing it. */
    private val keepAndroidAuto: Boolean = false,
    private val onEnded: (String) -> Unit,
) : MirrorHost {

    private val logger = DiagnosticLogger(context, "car-session")
    private var transport: CarTransport? = null
    private var config: CaptureConfig? = null
    private var lastBitRate: Int = -1
    private var baseBitRate: Int = 0
    private var currentBitRate: Int = 0
    private var stableVideoTicks: Int = 0
    private var lastDroppedAtStats: Long = 0L
    private var encoder: CarVideoEncoder? = null
    private var pxc: PxcChannel? = null
    private val features = CarFeatures(context)
    private val display = CarDisplay(context, onOpenAa = { openAndroidAuto() }, onMirror = { askForMirror() }, onDesktop = { startDesktop() }, onCarApps = { startCarApps() })

    /** True when this session's end leaves Android Auto (and its media) alive for the next link. */
    val handsOverAndroidAuto: Boolean get() = keepAndroidAuto

    /** Ends the AA session for good and silences whatever media was playing (leaving AA / closing the link). */
    private fun stopAaAndMedia() {
        dev.caraalink.aa.AaSessionProbe.active?.stop()
        PlaybackStopper.pauseActiveMedia(context)
    }

    /** The driver left Android Auto on purpose; stay on Closed until they tap to reopen. */
    private fun closeAa() {
        aaWatchdog.removeCallbacksAndMessages(null)
        stopAaAndMedia()
        display.showStatus(CarScreen.CLOSED)
    }

    @Volatile private var released = false
    /** True once release() stopped Android Auto and paused media for good (false for handover releases). */
    @Volatile var silencedMediaOnRelease: Boolean = false
        private set

    private val frameLock = Any()
    @Volatile private var dataStream: MirrorStream? = null
    private var codecConfig: ByteArray? = null
    private var configSent = false
    private val pullQueue = ArrayDeque<ByteArray>()
    private var framesSent = 0L
    private var framesEncoded = 0L
    private var frameRequests = 0L
    private var pendingRequests = 0
    private var waitingForKey = true

    fun start(): Boolean {
        val accessory = accessory ?: return false
        val conn = UsbAccessoryConnection.open(context, accessory) ?: run {
            logger.log("openAccessory() returned null")
            return false
        }
        logger.log("Opened accessory ${accessory.manufacturer}/${accessory.model}")
        ConnectionStateHolder.update {
            it.copy(phase = ConnectionPhase.ATTACHED, accessoryManufacturer = accessory.manufacturer,
                accessoryModel = accessory.model, lastError = null)
        }
        features.start()
        transport = if (UsbAccessoryConnection.isQdLink(accessory)) {
            QdTransport(conn, logger, this, ::onTransportClosed).also { it.start() }
        } else {
            AdbTransport(conn, logger, channels(), ::onTransportClosed).also { it.start() }
        }
        return true
    }

    /** The same channels over the car's Wi-Fi Direct TCP connections; the car shows up on its first CLIENT_INFO. */
    fun startWireless() {
        features.start()
        transport = SocketTransport(logger, channels(), ::onTransportClosed).also { it.start() }
    }

    private fun channels(): (String) -> AdbTransport.StreamHandler? {
        val pxc = PxcChannel(logger, { info -> onClientInfo(info) }, features::replyBody).also { this.pxc = it }
        val ctrl = MirrorControlChannel(logger, this, context)
        val data = MirrorDataChannel(logger, this)
        return { service ->
            when (service) {
                "tcp:10922" -> pxc
                "tcp:10921" -> ctrl
                "tcp:10920" -> data
                else -> null
            }
        }
    }

    private val releaseLock = Any()

    private fun onTransportClosed(reason: String) {
        Log.i(TAG, "transport closed: $reason")
        if (!release()) return
        if (stopSilently) return
        ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = reason) }
        onEnded(reason)
    }

    @Volatile private var stopSilently = false

    fun stop() {
        // User/service stop is a clean end, not an error for the UI.
        stopSilently = true
        runCatching { transport?.stop("stopped by user") }
        release()
    }

    /** Physical USB unplug: tear down quietly without reporting ERROR or ending the service's session. */
    fun stopFromDetach() {
        stopSilently = true
        runCatching { transport?.stop("unplugged") }
        release()
    }

    /**
     * Physical USB unplug on a cable→wireless auto-switch: tear the cable transport down but keep the
     * running Android Auto session (and its media) alive for the wireless link to attach to, matching
     * the wireless→cable handover semantics.
     */
    fun stopForHandover() {
        stopSilently = true
        runCatching { transport?.stop("unplugged") }
        release(forceHandover = true)
    }

    /** @return false when this session was already released (so callers must not emit end/error). */
    private fun release(forceHandover: Boolean = false): Boolean {
        val keepAa = keepsAndroidAutoOnRelease(keepAndroidAuto, forceHandover)
        synchronized(releaseLock) {
            if (released) return false
            released = true
            // Closing an Android Auto connection mid-handshake wedges its server ("Already connected" later).
            if (!keepAa) dev.caraalink.aa.AaSessionProbe.active?.stop()
        }
        // Handover leaves AA playing for the next link; a real end silences media too.
        if (!keepAa) {
            PlaybackStopper.pauseActiveMedia(context)
            silencedMediaOnRelease = true
        }
        ConnectionStateHolder.update { it.copy(mirroring = false, desktop = false, carApps = false) }
        watchdog.removeCallbacks(statsTicker)
        aaWatchdog.removeCallbacksAndMessages(null)
        pollThread?.interrupt()
        pollThread = null
        AndroidAutoServer.cancelNeedsTap(context)
        dev.caraalink.aa.AaReconnectBus.onVideoSettingsChanged = null
        aaDecoder?.stop()
        aaDecoder = null
        android.os.Handler(android.os.Looper.getMainLooper()).post { features.stop() }
        encoder?.release()
        encoder = null
        display.release()
        synchronized(frameLock) { dataStream = null; pullQueue.clear() }
        return true
    }

    private fun onClientInfo(info: JSONObject) {
        logger.log("Head unit: ${info.optString("HUName")} screenType=${info.optInt("screenType")} " +
            "mirror=${info.optBoolean("supportScreenMirroring")} touch=${info.optBoolean("supportScreenTouch")}")
        ConnectionStateHolder.update {
            val attached = if (it.phase == ConnectionPhase.DISCONNECTED || it.phase == ConnectionPhase.ERROR) ConnectionPhase.ATTACHED else it.phase
            it.copy(carName = info.optString("carBrand").ifBlank { null }, phase = attached, lastError = null)
        }
    }

    // --- car home screen actions ---

    private var aaDecoder: dev.caraalink.aa.AaVideoDecoder? = null

    /**
     * Starts the real AA receiver (dev.caraalink.aa.AaSessionProbe -- the
     * old AaTlsReceiver above this comment used to be wired here, but it's
     * a dead end that never got past a raw TLS handshake; superseded) and
     * shows its decoded video + live touch on the car's own screen, at
     * whatever resolution Settings > Video actually negotiates. Audio plays
     * on the *phone's* speaker -- CarbitLink's own wire protocol doesn't
     * carry audio to the car at all yet (not implemented anywhere, mirroring
     * included), so that's a separate, later piece of work.
     */
    // `active` is null between an old probe stopping and the new one starting on the thread
    // below, so two calls could race through; this flag closes that gap.
    @Volatile private var openingAa = false
    @Volatile private var aaOpenGeneration = 0
    @Volatile private var aaServerRestarts = 0

    private fun openAndroidAuto(fallbackToCarApps: Boolean = false) {
        if (released) return
        if (dev.caraalink.aa.AaSessionProbe.active != null) {
            // Already running (maybe unseen behind car apps or the phone screen): just bring it up.
            showAaSurface(evenIfAway = true)
            return
        }
        val openGen: Int
        synchronized(this) {
            if (openingAa) {
                logger.log("openAndroidAuto: already opening -- ignoring concurrent call")
                return
            }
            openingAa = true
            aaOpenGeneration++
            openGen = aaOpenGeneration
        }
        display.showStatus(CarScreen.STARTING)
        logger.log("openAndroidAuto: checking 127.0.0.1:5277 before starting")
        Thread({
            try {
                if (!AndroidAutoServer.isRunning()) {
                    logger.log("openAndroidAuto: server not listening -- trying automatic restart")
                    val restarted = AndroidAutoServer.restartBlocking(context) { logger.log("AA restart: $it") }
                    if (restarted) {
                        // Restart opens Android Auto settings on top of the app; go back to the app.
                        runCatching {
                            dev.caraalink.desktop.DirectAdb.runShellCommand(context, "input keyevent 4", { logger.log("return to app: $it") })
                        }
                    }
                }
                if (!AndroidAutoServer.isRunning()) {
                    if (fallbackToCarApps) {
                        logger.log("openAndroidAuto: server unavailable -- falling back to standalone Car Apps")
                        openingAa = false
                        main.post {
                            if (released || openGen != aaOpenGeneration) return@post
                            if (display.mode == CarDisplay.Mode.STATUS && display.screen == CarScreen.STARTING) {
                                startCarApps()
                            }
                        }
                        return@Thread
                    }
                    logger.log("openAndroidAuto: server not listening -- waiting for the driver to start it")
                    openingAa = false
                    main.post {
                        if (released) return@post
                        display.showStatus(CarScreen.WAITING)
                        AndroidAutoServer.notifyNeedsTap(context)
                        startServerPoll(SERVER_POLL_MS)
                    }
                    return@Thread
                }
                // Gearhead tears down the previous session for ~2s after an exit; don't race it.
                Thread.sleep(2000)
                if (!mayAutoOpenAa(released, display.screen)) {
                    logger.log("openAndroidAuto: unplugged or closed while starting -- not opening")
                    openingAa = false
                    // Entered the app launcher while AA was still starting: keep AA in the background.
                    if (!released && display.mode == CarDisplay.Mode.DESKTOP) startAndroidAutoBackground()
                    return@Thread
                }
                // Wait for the previous probe's graceful ShutdownRequest so gearhead isn't still
                // bound to the old socket when the new one connects.
                dev.caraalink.aa.AaSessionProbe.awaitPreviousStop()
                logger.log("openAndroidAuto: starting AA session probe")
                val probe = dev.caraalink.aa.AaSessionProbe(context)
                probe.onEstablished = {
                    aaServerRestarts = 0
                    AndroidAutoServer.cancelNeedsTap(context)
                }
                probe.onGaveUp = { main.post { onAaNotResponding() } }
                val started = synchronized(releaseLock) {
                    if (released || isStandaloneCarAppsActive()) false else {
                        probe.start()
                        true
                    }
                }
                openingAa = false
                if (!started) {
                    logger.log("openAndroidAuto: not starting AA (released or Car Apps active)")
                    return@Thread
                }
                main.post { if (!released) showAaSurface() }
            } catch (t: Throwable) {
                openingAa = false
                throw t
            }
        }, "AA-server-check").start()
    }

    @Volatile private var openingAaBackground = false

    /**
     * AutoDeck: start the emulated Android Auto head-unit session while the car screen stays on
     * the app launcher. The AA video sink is only attached later if the driver picks Android Auto.
     */
    private fun startAndroidAutoBackground() {
        if (released || dev.caraalink.aa.AaSessionProbe.active != null) return
        synchronized(this) {
            if (openingAa || openingAaBackground) return
            openingAaBackground = true
        }
        Thread({
            try {
                if (!AndroidAutoServer.isRunning()) {
                    logger.log("AA background: server not listening -- trying automatic restart")
                    val restarted = AndroidAutoServer.restartBlocking(context) { logger.log("AA background restart: $it") }
                    if (restarted) {
                        runCatching {
                            dev.caraalink.desktop.DirectAdb.runShellCommand(context, "input keyevent 4", { logger.log("return to app: $it") })
                        }
                    }
                }
                if (!AndroidAutoServer.isRunning()) {
                    logger.log("AA background: server unavailable -- app launcher stays active")
                    return@Thread
                }
                // Gearhead tears down the previous session for ~2s after an exit; don't race it.
                Thread.sleep(2000)
                if (released || dev.caraalink.aa.AaSessionProbe.active != null) return@Thread
                if (isStandaloneCarAppsActive()) return@Thread
                dev.caraalink.aa.AaSessionProbe.awaitPreviousStop()
                if (isStandaloneCarAppsActive()) return@Thread
                logger.log("AA background: starting AA session in background")
                val probe = dev.caraalink.aa.AaSessionProbe(context)
                probe.onEstablished = {
                    aaServerRestarts = 0
                    AndroidAutoServer.cancelNeedsTap(context)
                    logger.log("AA background: session established")
                }
                probe.onGaveUp = { logger.log("AA background: session probe gave up -- will retry when AA is opened") }
                val started = synchronized(releaseLock) {
                    if (released || isStandaloneCarAppsActive()) false else {
                        probe.start()
                        true
                    }
                }
                if (!started) logger.log("AA background: session not started (released or Car Apps active)")
            } finally {
                openingAaBackground = false
            }
        }, "AA-background-check").start()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var pollThread: Thread? = null

    /** Server listening but every handshake failed: try one shell restart, then tell the driver. */
    private fun onAaNotResponding() {
        if (!mayAutoOpenAa(released, display.screen)) return
        if (aaServerRestarts < MAX_AA_SERVER_RESTARTS) {
            aaServerRestarts++
            logger.log("AA handshake retries used up -- restarting server via shell ($aaServerRestarts/$MAX_AA_SERVER_RESTARTS)")
            display.showStatus(CarScreen.STARTING)
            Thread({
                val ok = AndroidAutoServer.restartBlocking(context) { logger.log("AA restart: $it") }
                main.post {
                    if (released) return@post
                    if (ok && AndroidAutoServer.isRunning() && mayAutoOpenAa(released, display.screen)) {
                        logger.log("AA server restarted -- trying to open Android Auto again")
                        openAndroidAuto()
                    } else {
                        onAaRestartFailed()
                    }
                }
            }, "AA-server-restart").start()
            return
        }
        onAaRestartFailed()
    }

    private fun onAaRestartFailed() {
        logger.log("AA handshake retries used up -- server not responding")
        display.showStatus(CarScreen.NOT_RESPONDING)
        AndroidAutoServer.notifyNeedsTap(context, notResponding = true)
        startServerPoll(NOT_RESPONDING_RETRY_MS)
    }

    /** While the car waits on the server, check it off the main thread and reopen Android Auto once it's up. */
    private fun startServerPoll(intervalMs: Long) {
        if (released || pollThread?.isAlive == true) return
        pollThread = Thread({
            var lastLaunchTryAt = android.os.SystemClock.elapsedRealtime()
            try {
                while (true) {
                    Thread.sleep(intervalMs)
                    val screen = display.screen
                    val waiting = screen == CarScreen.WAITING || screen == CarScreen.NOT_RESPONDING
                    if (display.mode != CarDisplay.Mode.STATUS || !waiting || isStandaloneCarAppsActive()) return@Thread
                    if (AndroidAutoServer.shouldAutoOpen(screen, AndroidAutoServer.isRunning())) {
                        main.post {
                            if (!released && display.mode == CarDisplay.Mode.STATUS &&
                                AndroidAutoServer.shouldAutoOpen(display.screen, true)
                            ) openAndroidAuto()
                        }
                        return@Thread
                    }
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (screen == CarScreen.WAITING && now - lastLaunchTryAt >= SERVER_LAUNCH_RETRY_MS &&
                        AndroidAutoServer.canLaunchApp(context)
                    ) {
                        lastLaunchTryAt = now
                        logger.log("AA-server-poll: server still down -- retrying Android Auto launch")
                        if (AndroidAutoServer.launchAppAndWait(context, { logger.log("AA launch: $it") })) {
                            main.post {
                                if (!released && display.mode == CarDisplay.Mode.STATUS &&
                                    AndroidAutoServer.shouldAutoOpen(display.screen, true)
                                ) openAndroidAuto()
                            }
                            return@Thread
                        }
                    }
                }
            } catch (_: InterruptedException) {
            }
        }, "AA-server-poll").also { it.isDaemon = true; it.start() }
    }

    /**
     * Auto-recovery for a frozen (not disconnected) AA session: the TCP
     * socket can stay open with no data ever arriving again (head unit
     * reboot on the AA side, a wedged gearhead service, etc.) without
     * throwing anything AaSessionProbe's own reconnect logic would catch --
     * that logic only fires on an actual socket/TLS error. This polls
     * [AaSessionProbe.lastVideoFrameAt] and, if it's gone stale while the
     * car is actually showing the AA screen, tears down and restarts the
     * whole session instead of leaving a dead picture up indefinitely.
     */
    private val aaWatchdog = android.os.Handler(android.os.Looper.getMainLooper())
    // Confirmed from a real log: when gearhead's own head-unit-server is
    // wedged/recovering, a fixed 10s stall timeout fires faster than it can
    // actually come back -- every restarted probe's FIRST attempt alone (TLS
    // handshake against an unresponsive peer) was eating most of that 10s,
    // so the watchdog kept killing and replacing the probe (always logging
    // "attempt 1/8", never getting to attempt 2) every ~10-15s for 42
    // straight seconds before one attempt happened to land. That's a worse,
    // self-inflicted version of "have to restart head unit server" -- back
    // off the stall threshold on each consecutive watchdog-triggered restart
    // instead of hammering it at the same fixed interval forever.
    private var watchdogRestartStreak = 0
    private var inactiveSince = 0L
    private var statsAt = Triple(0L, 0L, 0L)

    /** One line per watchdog tick so a drive log shows the rate at every stage. */
    private fun logStats() {
        val (req, sent, enc) = statsAt
        val requestDelta = frameRequests - req
        val sentDelta = framesSent - sent
        logger.log("stats 5s: requests=$requestDelta sent=$sentDelta encoded=${framesEncoded - enc} " +
            "queued=${pullQueue.size} pending=$pendingRequests | ${dev.caraalink.diagnostics.PerfStats.summary()}")
        statsAt = Triple(frameRequests, framesSent, framesEncoded)
        updateAdaptiveBitrate(activeTraffic = requestDelta > 0 || sentDelta > 0)
    }

    private fun thermalStatus(): Int = runCatching {
        context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus
            ?: VideoQualityPolicy.THERMAL_NONE
    }.getOrDefault(VideoQualityPolicy.THERMAL_NONE)

    /** Feeds one 5 s observation into [VideoQualityPolicy] and applies only actual changes. */
    private fun updateAdaptiveBitrate(activeTraffic: Boolean) {
        val base = baseBitRate
        if (base <= 0) return
        val dropped: Int
        val queued: Int
        synchronized(frameLock) {
            val droppedTotal = dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped
            dropped = (droppedTotal - lastDroppedAtStats).coerceAtLeast(0L).toInt()
            lastDroppedAtStats = droppedTotal
            queued = pullQueue.size
        }
        val backlog = dataStream?.backlogAgeMs() ?: 0L
        val pressure = activeTraffic && (dropped > 0 || queued > 1 || backlog > MAX_PUSH_LAG_MS)
        stableVideoTicks = if (pressure) 0 else stableVideoTicks + 1
        val thermal = thermalStatus()
        val next = VideoQualityPolicy.nextBitrate(
            currentBps = currentBitRate,
            baseBps = base,
            droppedFrames = dropped,
            queuedFrames = queued,
            backlogAgeMs = backlog,
            stableTicks = stableVideoTicks,
            thermalStatus = thermal,
            adaptiveEnabled = AppSettings.videoAdaptiveBitrate(context),
            thermalEnabled = AppSettings.videoThermalThrottle(context),
            maxPushLagMs = MAX_PUSH_LAG_MS,
            activeTraffic = activeTraffic,
        )
        if (next != currentBitRate && next > 0) {
            logger.log(
                "video bitrate $currentBitRate -> $next bps (base=$base dropped=$dropped queued=$queued " +
                    "backlog=${backlog}ms thermal=$thermal stable=$stableVideoTicks)",
            )
            currentBitRate = next
            encoder?.setBitrate(next)
        }
    }

    private val aaWatchdogTick = object : Runnable {
        override fun run() {
            val probe = dev.caraalink.aa.AaSessionProbe.active
            if (display.mode == CarDisplay.Mode.AA) {
                if (probe == null) {
                    // Session ended on its own (AA's Exit sends SHUTDOWN_REQUEST); don't leave a frozen frame up.
                    logger.log("AA watchdog: session ended on its own -- showing Closed")
                    watchdogRestartStreak = 0
                    PlaybackStopper.pauseActiveMedia(context)
                    display.showStatus(CarScreen.CLOSED)
                } else {
                    val staleMs = System.currentTimeMillis() - probe.lastVideoFrameAt
                    if (probe.isConnectionActive) inactiveSince = 0L
                    if (probe.hasReceivedVideo && !probe.isConnectionActive) {
                        // The probe owns reconnect backoff, but if it lasts this long the server is gone:
                        // fall back to the Waiting flow instead of leaving the last frame frozen.
                        val now = System.currentTimeMillis()
                        if (inactiveSince == 0L) inactiveSince = now
                        if (lostServer(connectionActive = false, inactiveForMs = now - inactiveSince)) {
                            logger.log("AA watchdog: no connection for ${now - inactiveSince}ms -- server lost")
                            inactiveSince = 0L
                            probe.stop()
                            if (mayAutoOpenAa(released, display.screen)) openAndroidAuto()
                            return
                        }
                        aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
                        return
                    }
                    if (!probe.hasReceivedVideo) {
                        val startupMs = staleMs
                        if (startupMs > AA_WATCHDOG_STARTUP_MS) {
                            // The server accepts but never answers ("goes deaf"); say so instead of a black screen.
                            logger.log("AA watchdog: no video after ${startupMs}ms startup grace -- not responding")
                            dev.caraalink.diagnostics.PerfStats.aaReconnects++
                            probe.stop()
                            onAaNotResponding()
                            return
                        }
                        aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
                        return
                    }
                    val stallThreshold = (AA_WATCHDOG_STALL_MS * (1 shl watchdogRestartStreak.coerceAtMost(3)))
                        .coerceAtMost(AA_WATCHDOG_STALL_MAX_MS)
                    if (staleMs > stallThreshold) {
                        logger.log("AA watchdog: no video frame in ${staleMs}ms (threshold ${stallThreshold}ms, " +
                            "streak $watchdogRestartStreak) -- restarting session")
                        dev.caraalink.diagnostics.PerfStats.aaReconnects++
                        watchdogRestartStreak++
                        probe.stop()
                        if (mayAutoOpenAa(released, display.screen)) openAndroidAuto()
                    } else if (staleMs < AA_WATCHDOG_CHECK_MS) {
                        // A frame actually arrived since the last tick -- the
                        // session is genuinely healthy again, not just early
                        // in its grace window. Reset the backoff.
                        watchdogRestartStreak = 0
                    }
                }
            }
            aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
        }
    }

    private fun showAaSurface(evenIfAway: Boolean = false) {
        if (!evenIfAway && (display.mode == CarDisplay.Mode.MIRROR || display.mode == CarDisplay.Mode.DESKTOP || display.mode == CarDisplay.Mode.CARAPPS)) {
            // Android Auto finished starting after the driver switched away: keep it ready in the background.
            logger.log("AA ready while ${display.mode} is on the car -- keeping it in the background")
            return
        }
        aaWatchdog.removeCallbacks(aaWatchdogTick)
        aaWatchdog.postDelayed(aaWatchdogTick, AA_WATCHDOG_CHECK_MS)
        // No mid-session resolution/DPI renegotiation exists in AA (confirmed,
        // see roadmap.md) -- the only way to apply a changed video setting is
        // a full reconnect, so arm the bus SettingsActivity signals through.
        dev.caraalink.aa.AaReconnectBus.onVideoSettingsChanged = {
            logger.log("AA video settings changed -- reconnecting session")
            dev.caraalink.aa.AaSessionProbe.active?.stop()
            // A warm restart needs a moment for gearhead to tear down the old session.
            aaWatchdog.postDelayed({ if (mayAutoOpenAa(released, display.screen)) openAndroidAuto() }, 1500)
        }
        val config = dev.caraalink.aa.AaServiceDiscovery.configFromSettings(context)
        val fillMode = dev.caraalink.settings.AppSettings.aaFillMode(context)
        logger.log(
            "AA config: resolution=${config.resolution.width}x${config.resolution.height} " +
                "fps=${config.frameRate} density=${config.density} " +
                "widthMargin=${config.widthMargin} heightMargin=${config.heightMargin} " +
                "autoCrop=${dev.caraalink.settings.AppSettings.aaAutoCrop(context)} fillMode=$fillMode " +
                "carScreen=${dev.caraalink.link.CarScreenInfo.width}x${dev.caraalink.link.CarScreenInfo.height}",
        )
        // A restart dismisses the old presentation while staying in AA; only a real exit
        // (showStatus sets mode away from AA first) should stop the probe in onSurface(null).
        val myProbe = dev.caraalink.aa.AaSessionProbe.active
        var myDecoder: dev.caraalink.aa.AaVideoDecoder? = null
        display.showAa(
            videoWidth = config.resolution.width,
            videoHeight = config.resolution.height,
            widthMargin = config.widthMargin,
            heightMargin = config.heightMargin,
            onSurface = { surface ->
                if (surface != null) {
                    val dec = dev.caraalink.aa.AaVideoDecoder(config.resolution.width, config.resolution.height)
                    dec.start(surface)
                    myDecoder = dec
                    aaDecoder = dec
                    myProbe?.attachVideoSink { ts, nal -> if (aaDecoder === dec) dec.feed(ts, nal) }
                } else {
                    val dec = myDecoder
                    if (dec != null && aaDecoder === dec) {
                        // End the session for real only when the driver closed Android Auto. Switching to car
                        // apps or the phone screen keeps it running unseen, so coming back is instant.
                        val mode = display.mode
                        if (mode == dev.caraalink.video.CarDisplay.Mode.STATUS &&
                            dev.caraalink.aa.AaSessionProbe.active === myProbe
                        ) {
                            stopAaAndMedia()
                        } else if (mode != dev.caraalink.video.CarDisplay.Mode.AA) {
                            logger.log("AA kept in the background while $mode is on the car")
                            myProbe?.attachVideoSink { _, _ -> }
                        }
                        dec.stop()
                        aaDecoder = null
                        myDecoder = null
                    } else {
                        // A dismissed presentation's late surfaceDestroyed must not kill the decoder
                        // of the presentation that replaced it.
                        dec?.stop()
                    }
                }
            },
            onTouch = { pointers, actionIndex, action ->
                dev.caraalink.aa.AaSessionProbe.active?.sendTouch(pointers, actionIndex, action)
            },
        )
    }

    // --- MirrorHost ---

    override fun onCaptureConfig(config: CaptureConfig) {
        val previous = this.config
        this.config = config
        CarScreenInfo.update(config.width, config.height)
        val fps = if (config.wantFps > 0) config.wantFps else 30
        // The car's own request, as CarbitLink sends it; the setting only covers a car that asks for none.
        val bitRate = if (config.bitRate > 0) config.bitRate else dev.caraalink.settings.AppSettings.videoBitrateKbps(context) * 1000
        // The dongle re-sends this CONFIG_CAPTURE control message on its own
        // periodically -- not just on an actual resolution/orientation change
        // -- confirmed from a real log: it showed up twice (~9s apart) during
        // a single unbroken AA session with nothing touched on either end.
        // Tearing down and reallocating the encoder/display on every one of
        // those stomped the surface AA's own video was actively streaming
        // into (BufferQueue abandoned, frames dropped), which is the visible
        // glitch/artifacting the owner reported -- and happened right before
        // that AA session died outright. Skip the rebuild when nothing the
        // encoder actually cares about changed.
        if (encoder != null && previous == config && bitRate == lastBitRate) {
            logger.log("CONFIG_CAPTURE repeated with no change -- not rebuilding encoder")
            return
        }
        lastBitRate = bitRate
        baseBitRate = bitRate
        val initialBitRate = VideoQualityPolicy.baselineBps(
            bitRate,
            thermalStatus(),
            AppSettings.videoThermalThrottle(context),
        )
        currentBitRate = initialBitRate
        stableVideoTicks = 0
        synchronized(frameLock) {
            lastDroppedAtStats = dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped
        }
        encoder?.release()
        val enc = CarVideoEncoder(config.encodeWidth, config.encodeHeight, fps, initialBitRate, ::onEncodedFrame)
        try {
            enc.start()
        } catch (e: Exception) {
            logger.log("encoder start failed: $e")
            return
        }
        synchronized(frameLock) {
            codecConfig = null
            configSent = false
            pullQueue.clear()
        }
        encoder = enc
        display.attach(enc.inputSurface, config.encodeWidth, config.encodeHeight)
        watchdog.removeCallbacks(statsTicker)
        watchdog.postDelayed(statsTicker, STATS_INTERVAL_MS)
        // AutoDeck: the car screen always starts with the emulated Android Auto head-unit
        // session: the phone's Android Auto UI and all its apps are projected through the
        // emulated AA link. The app launcher stays an explicit mode reached from the car's
        // status screen (or the notification), never started on top of AA automatically.
        if (!autoLaunchedAa) {
            autoLaunchedAa = true
            if (AppSettings.standaloneCarApps(context)) {
                logger.log("AutoDeck: starting standalone Car Apps (no Android Auto)")
                startCarApps()
            } else {
                logger.log("AutoDeck: starting Android Auto emulation")
                openAndroidAuto(fallbackToCarApps = true)
            }
        }
    }

    @Volatile private var autoLaunchedAa = false

    override fun onStartVideo(): Boolean {
        encoder?.requestKeyFrame()
        return encoder != null
    }

    override fun onTouch(action: Int, x: Int, y: Int) {
        val c = config ?: return
        val enc = encoder ?: return
        // Car coordinates are in its own screen size; the encoder may be a few pixels smaller.
        val fx = x * enc.width.toFloat() / c.width
        val fy = y * enc.height.toFloat() / c.height
        when (display.mode) {
            CarDisplay.Mode.MIRROR -> mirrorTouch(action, enc.width, enc.height, fx, fy)
            else -> display.touch(action, fx, fy)
        }
    }

    override fun onKey(key: Int) {
        logger.log("car key $key")
        if (display.mode == CarDisplay.Mode.DESKTOP) {
            when (key) {
                MirrorControlChannel.KEY_BACK -> runCatching { dev.caraalink.desktop.Desktop.shell?.key(android.view.KeyEvent.KEYCODE_BACK) }
                MirrorControlChannel.KEY_HOME -> showCarLauncher()
            }
            return
        }
        if (display.mode == CarDisplay.Mode.MIRROR) {
            when (key) {
                MirrorControlChannel.KEY_BACK -> dev.caraalink.mirror.MirrorInputService.back()
                MirrorControlChannel.KEY_HOME -> stopMirror(openAa = false)
            }
            return
        }
        if (display.mode == CarDisplay.Mode.CARAPPS) {
            when (key) {
                MirrorControlChannel.KEY_BACK -> main.post {
                    if (display.mode == CarDisplay.Mode.CARAPPS && !display.back()) stopCarApps(openAa = false)
                }
                MirrorControlChannel.KEY_HOME -> main.post {
                    if (display.mode == CarDisplay.Mode.CARAPPS && !display.home()) stopCarApps(openAa = false)
                }
            }
            return
        }
        if (key == MirrorControlChannel.KEY_HOME || key == MirrorControlChannel.KEY_BACK) closeAa()
    }

    // --- phone screen mirroring ---

    /** The car's "Phone screen" button: ask on the phone, and say so on the car meanwhile. */
    private fun askForMirror() {
        if (released) return
        logger.log("mirror: driver asked for the phone screen")
        ConnectionStateHolder.update { it.copy(carApps = false) }
        display.showStatus(CarScreen.MIRROR_ASK)
        dev.caraalink.mirror.MirrorConsentActivity.request(context, fromBackground = true)
    }

    /** Sharing was allowed: the phone screen replaces whatever the car shows. */
    fun startMirror(projection: android.media.projection.MediaProjection) {
        if (released) {
            projection.stop()
            return
        }
        logger.log("mirror: started, touch control ${if (dev.caraalink.mirror.MirrorInputService.isRunning) "on" else "off"}")
        aaWatchdog.removeCallbacks(aaWatchdogTick)
        pollThread?.interrupt()
        pollThread = null
        AndroidAutoServer.cancelNeedsTap(context)
        display.showMirror(projection) { stopMirror(openAa = false) }
        ConnectionStateHolder.update { it.copy(mirroring = true, desktop = false, carApps = false) }
    }

    /** Back from the phone screen to Closed, or straight to Android Auto with [openAa]. */
    fun stopMirror(openAa: Boolean) {
        main.post {
            if (released) return@post
            val wasMirroring = display.mode == CarDisplay.Mode.MIRROR
            if (!wasMirroring && display.screen != CarScreen.MIRROR_ASK) return@post
            logger.log("mirror: stopped (openAa=$openAa)")
            ConnectionStateHolder.update { it.copy(mirroring = false, carApps = false) }
            if (openAa) openAndroidAuto() else {
                // Closed ends any AA session kept in the background while mirroring.
                stopAaAndMedia()
                display.showStatus(CarScreen.CLOSED)
            }
        }
    }

    /** Sharing was refused on the phone: leave the "allow on your phone" screen. */
    fun onMirrorDenied() {
        main.post {
            if (!released && display.mode == CarDisplay.Mode.STATUS && display.screen == CarScreen.MIRROR_ASK) {
                display.showStatus(CarScreen.CLOSED)
            }
        }
    }

    private fun mirrorTouch(action: Int, frameW: Int, frameH: Int, fx: Float, fy: Float) {
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        context.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)?.getRealSize(size) ?: return
        val p = dev.caraalink.mirror.MirrorTouch.map(frameW, frameH, size.x, size.y, fx, fy)
        // A finger that slides off the picture onto a bar still has to lift on the phone.
        val target = p ?: if (action == MotionEvent.ACTION_UP) lastMirrorTouch ?: return else return
        if (p != null) lastMirrorTouch = p
        dev.caraalink.mirror.MirrorInputService.touch(action, target.x, target.y)
    }

    private var lastMirrorTouch: dev.caraalink.mirror.MirrorTouch.Point? = null

    // --- full-screen apps (Shizuku) ---

    /** From the car's button or the app: car-sized display with the CarLink launcher on it. */
    fun startDesktop() {
        main.post {
            if (released) return@post
            ConnectionStateHolder.update { it.copy(carApps = false) }
            val status = dev.caraalink.desktop.Desktop.status(context)
            logger.log("car apps: asked, Wi‑Fi ADB $status")
            if (status != dev.caraalink.desktop.Desktop.Status.READY) {
                display.showStatus(CarScreen.DESKTOP_SETUP)
                return@post
            }
            // Don't switch the car to STATUS while AA is on screen: dismissing the AA
            // presentation in STATUS stops its probe. Keep AA visible until showDesktop
            // takes over, so its session stays alive in the background.
            val aaOnScreen = display.mode == CarDisplay.Mode.AA
            if (!aaOnScreen) display.showStatus(CarScreen.STARTING)
            dev.caraalink.desktop.Desktop.connect(context, log = { logger.log("car apps: $it") }) { shell ->
                if (released) return@connect
                if (shell == null) {
                    logger.log("car apps: helper didn't start")
                    if (!aaOnScreen) display.showStatus(CarScreen.DESKTOP_FAILED)
                    else logger.log("car apps: keeping Android Auto on screen after helper failure")
                    return@connect
                }
                aaWatchdog.removeCallbacks(aaWatchdogTick)
                pollThread?.interrupt()
                pollThread = null
                AndroidAutoServer.cancelNeedsTap(context)
                display.showDesktop(
                    shell,
                    onReady = { id, fresh ->
                        logger.log("car apps: display $id${if (fresh) " (new)" else " (back)"}")
                        ConnectionStateHolder.update { it.copy(desktop = true, mirroring = false, carApps = false) }
                        AppSettings.setUsedCarApps(context)
                        // Keep the emulated AA session in the background unless the user opted into
                        // standalone Car Apps mode.
                        if (!AppSettings.standaloneCarApps(context)) startAndroidAutoBackground()
                        if (fresh) {
                            Thread({
                                val keyboard = AppSettings.carKeyboard(context)
                                runCatching { shell.setImeLocal(keyboard) }
                                    .onSuccess { err -> if (err != null) logger.log("car apps: keyboard on car: $err") }
                            }, "Desktop-ime").start()
                            // Pick up where the driver left off, but inside the launcher's slot
                            // rather than as a full-screen window on top of it.
                            val last = AppSettings.lastCarApp(context)
                            AppSettings.setRestoreLastCarApp(context, last != null && AppSettings.openLastCarApp(context))
                        }
                        // Coming back from Android Auto or a helper restart must never leave the
                        // helper display empty: on a fresh display put the launcher on it. On an
                        // existing one the driver's current screen (app or launcher) stays as is.
                        if (fresh) {
                            showCarLauncher()
                        }
                    },
                    onFailed = { why ->
                        logger.log("car apps: $why")
                        if (aaOnScreen) logger.log("car apps: keeping Android Auto on screen after display failure")
                        else display.showStatus(CarScreen.DESKTOP_FAILED)
                    },
                    onBack = { runCatching { shell.key(android.view.KeyEvent.KEYCODE_BACK) } },
                    onApps = { showCarLauncher() },
                    onAndroidAuto = { stopDesktop(openAa = true) },
                )
            }
        }
    }

    private fun showCarLauncher() {
        dev.caraalink.desktop.Desktop.launch("${context.packageName}/${dev.caraalink.desktop.CarLauncherActivity::class.java.name}") {
            logger.log("car apps: launcher didn't open: $it")
            // Don't leave the last Android Auto frame frozen on the car.
            display.showStatus(CarScreen.DESKTOP_FAILED)
        }
    }

    // --- standalone Car Apps host (alpha, no Android Auto) ---

    /** True while the standalone host is on screen (or requested): background AA must stay off. */
    private fun isStandaloneCarAppsActive(): Boolean =
        ConnectionStateHolder.snapshot.carApps || display.mode == CarDisplay.Mode.CARAPPS

    /** The car's "Car Apps" button or the standalone startup setting: host Car App Library apps ourselves. */
    fun startCarApps() {
        main.post {
            if (released) return@post
            logger.log("car apps host: starting standalone (no Android Auto)")
            aaWatchdog.removeCallbacks(aaWatchdogTick)
            pollThread?.interrupt()
            pollThread = null
            AndroidAutoServer.cancelNeedsTap(context)
            // Standalone mode must not keep a gearhead session alive in the background.
            stopAaAndMedia()
            ConnectionStateHolder.update { it.copy(carApps = true, desktop = false, mirroring = false) }
            display.showCarApps(onExit = {
                if (released) Unit else stopCarApps(openAa = false)
            })
        }
    }

    /** Back from standalone Car Apps to Closed, or straight to Android Auto with [openAa]. */
    fun stopCarApps(openAa: Boolean) {
        main.post {
            if (released) return@post
            val active = display.mode == CarDisplay.Mode.CARAPPS
            ConnectionStateHolder.update { it.copy(carApps = false) }
            if (!active) return@post
            logger.log("car apps host: stopped (openAa=$openAa)")
            if (openAa) openAndroidAuto() else {
                stopAaAndMedia()
                display.showStatus(CarScreen.CLOSED)
            }
        }
    }

    /** Back from full-screen apps to Closed, or straight to Android Auto with [openAa]. */
    fun stopDesktop(openAa: Boolean) {
        main.post {
            if (released) return@post
            val active = display.mode == CarDisplay.Mode.DESKTOP
            if (!active && display.screen != CarScreen.DESKTOP_SETUP && display.screen != CarScreen.DESKTOP_FAILED) return@post
            logger.log("car apps: stopped (openAa=$openAa)")
            ConnectionStateHolder.update { it.copy(desktop = false, carApps = false) }
            if (openAa) openAndroidAuto() else {
                // Closed ends the background AA session started with the desktop, and its media.
                stopAaAndMedia()
                display.showStatus(CarScreen.CLOSED)
            }
        }
    }

    /** Phone Home mode sheet: switch the car to Android Auto from any other mode or status screen. */
    fun openAndroidAutoFromUser() {
        main.post {
            if (released) return@post
            when (display.mode) {
                CarDisplay.Mode.MIRROR -> stopMirror(openAa = true)
                CarDisplay.Mode.DESKTOP -> stopDesktop(openAa = true)
                CarDisplay.Mode.CARAPPS -> stopCarApps(openAa = true)
                CarDisplay.Mode.AA -> showAaSurface(evenIfAway = true)
                CarDisplay.Mode.STATUS -> openAndroidAuto()
            }
        }
    }

    override fun onDataStreamOpen(stream: MirrorStream) {
        synchronized(frameLock) {
            dataStream = stream
            configSent = false
            waitingForKey = true
            pendingRequests = 0
            pullQueue.clear()
            lastDroppedAtStats = dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped
        }
        logger.log("data stream open; encoded so far=$framesEncoded, requesting keyframe")
        ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.STREAMING) }
        encoder?.requestKeyFrame()
        display.redraw()
    }

    override fun onDataStreamClosed(stream: MirrorStream) {
        synchronized(frameLock) {
            if (dataStream === stream) {
                dataStream = null
                lastDroppedAtStats = dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped
            }
        }
        logger.log("data stream closed; requests=$frameRequests sent=$framesSent encoded=$framesEncoded")
    }

    override fun onFrameRequested(stream: MirrorStream) {
        frameRequests++
        if (frameRequests <= 3 || frameRequests % 100 == 0L) logger.log("frame request #$frameRequests (queued=${pullQueue.size})")
        synchronized(frameLock) {
            // CarbitLink waits up to 200 ms for the encoder instead of answering "none",
            // so hold the request and answer when the next frame lands.
            val next = pullQueue.poll()
            if (next == null) {
                pendingRequests++
                scheduleStarvationCheck(stream)
                return
            }
            sendFrameLocked(stream, next)
        }
    }

    private val watchdog = android.os.Handler(android.os.Looper.getMainLooper())
    /** Rate limit for forced redraws on starvation; the car can poll far faster than 30 fps. */
    private var lastRedrawAt = 0L

    /** Runs independent of Android Auto, so bitrate control also works in mirror/desktop modes. */
    private val statsTicker = object : Runnable {
        override fun run() {
            if (released) return
            logStats()
            if (display.mode == CarDisplay.Mode.DESKTOP && !display.desktopShellAlive()) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDesktopRecoverAt > DESKTOP_RECOVER_MS) {
                    lastDesktopRecoverAt = now
                    logger.log("car apps: helper died -- restarting helper and launcher")
                    startDesktop()
                }
            }
            watchdog.postDelayed(this, STATS_INTERVAL_MS)
        }
    }

    private var lastDesktopRecoverAt = 0L

    /** If the encoder stalls, answer with an empty frame as CarbitLink does; replaying an old one jumps the picture back. */
    private fun scheduleStarvationCheck(stream: MirrorStream) {
        val sentBefore = framesSent
        watchdog.postDelayed({
            var redraw = false
            synchronized(frameLock) {
                // Anything sent since this request means the encoder is alive and the request will be answered.
                if (framesSent == sentBefore && pendingRequests > 0 && dataStream === stream) {
                    pendingRequests--
                    stream.write(MirrorDataChannel.NO_FRAME)
                    // A still screen gives the encoder nothing, so a waiting car never got a keyframe.
                    // Only poke the display a few times a second: the car polls ~75-80 times/s and
                    // invalidating the whole virtual display on every starved request was burning the
                    // main thread and GPU for nothing.
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastRedrawAt >= REDRAW_MIN_INTERVAL_MS) {
                        lastRedrawAt = now
                        redraw = true
                    }
                }
            }
            if (redraw) display.redraw()
        }, ENCODER_STALL_MS)
    }

    /** Caller holds [frameLock]. Codec config always precedes the first frame. */
    private fun sendFrameLocked(stream: MirrorStream, frame: ByteArray) {
        val cfg = codecConfig
        if (!configSent && cfg != null) {
            stream.write(MirrorDataChannel.frame(cfg) + MirrorDataChannel.frame(frame))
            configSent = true
        } else {
            stream.write(MirrorDataChannel.frame(frame))
        }
        framesSent++
        if (framesSent <= 3 || framesSent % 300 == 0L) logger.log("frame sent #$framesSent (${frame.size} bytes)")
    }

    private fun onEncodedFrame(data: ByteArray, isConfig: Boolean, isKey: Boolean) {
        framesEncoded++
        if (!isConfig) dev.caraalink.diagnostics.PerfStats.recordMirrorFrame(data.size)
        if (framesEncoded <= 2) logger.log("encoder output #$framesEncoded config=$isConfig key=$isKey ${data.size} bytes")
        val pull = (config?.wantFps ?: 0) == 0
        synchronized(frameLock) {
            if (isConfig) {
                codecConfig = data
                configSent = false
                return
            }
            val stream = dataStream ?: return
            // The car's decoder needs to start on a keyframe, and to restart on one after a dropped frame.
            if (waitingForKey) {
                if (!isKey) {
                    dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped++
                    configSent = false
                    stream.clearBacklog()
                    return
                }
                waitingForKey = false
            }
            if (pull) {
                if (pendingRequests > 0) {
                    pendingRequests--
                    sendFrameLocked(stream, data)
                    return
                }
                if (pullQueue.size >= MAX_PULL_QUEUE) {
                    // Every later P-frame references this dropped one, so hold them all until a keyframe.
                    if (!isKey) {
                        dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped += pullQueue.size + 1
                        pullQueue.clear()
                        waitingForKey = true
                        configSent = false
                        stream.clearBacklog()
                        encoder?.requestKeyFrame()
                        return
                    }
                    dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped += pullQueue.size
                    pullQueue.clear()
                    configSent = false
                    stream.clearBacklog()
                }
                pullQueue.add(data)
                return
            }
            if (stream.backlogAgeMs() > MAX_PUSH_LAG_MS) {
                if (!isKey) {
                    dev.caraalink.diagnostics.PerfStats.mirrorFramesDropped++
                    waitingForKey = true
                    configSent = false
                    stream.clearBacklog()
                    encoder?.requestKeyFrame()
                    return
                }
                configSent = false
                stream.clearBacklog()
            }
            sendFrameLocked(stream, data)
        }
    }

    companion object {
        private const val TAG = "CarSession"
        private const val APPSTATUS_BACKGROUND = 0x20030
        private const val MAX_PULL_QUEUE = 4
        private const val ENCODER_STALL_MS = 200L
        private const val STATS_INTERVAL_MS = 5_000L
        private const val DESKTOP_RECOVER_MS = 15_000L
        private const val REDRAW_MIN_INTERVAL_MS = 400L
        /** A frame queued longer than this means the car fell behind: skip ahead to a fresh keyframe. */
        private const val MAX_PUSH_LAG_MS = 150L
        private const val AA_WATCHDOG_CHECK_MS = 5_000L
        private const val AA_WATCHDOG_STALL_MS = 10_000L
        private const val AA_WATCHDOG_STARTUP_MS = 60_000L
        private const val AA_WATCHDOG_STALL_MAX_MS = 60_000L
        private const val SERVER_POLL_MS = 2_000L
        private const val SERVER_LAUNCH_RETRY_MS = 20_000L
        private const val NOT_RESPONDING_RETRY_MS = 5_000L
        private const val MAX_AA_SERVER_RESTARTS = 1

        private const val LOST_SERVER_MS = 30_000L

        /** A wireless session (or an explicit handover stop) keeps Android Auto/media alive for the next link. */
        internal fun keepsAndroidAutoOnRelease(configuredHandover: Boolean, forceHandover: Boolean): Boolean =
            configuredHandover || forceHandover

        /** Automatic reopens (restarts, retries, polls) must not undo an unplug or a deliberate exit. */
        internal fun mayAutoOpenAa(released: Boolean, screen: CarScreen): Boolean =
            !released && screen != CarScreen.CLOSED && screen != CarScreen.MIRROR_ASK && screen != CarScreen.DESKTOP_SETUP && screen != CarScreen.DESKTOP_FAILED

        /** Reconnect backoff that long means Android Auto's server is gone, not just restarting. */
        internal fun lostServer(connectionActive: Boolean, inactiveForMs: Long): Boolean =
            !connectionActive && inactiveForMs >= LOST_SERVER_MS

        // AA's head unit server never answers again after a connection we close, so probe by bind, not connect.
        internal fun isListening(port: Int): Boolean = runCatching {
            java.net.ServerSocket(port, 1, java.net.InetAddress.getByName("127.0.0.1")).close()
            false
        }.getOrElse { it is java.net.BindException }
    }
}
