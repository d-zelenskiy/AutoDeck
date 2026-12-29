package dev.caraalink.service

import dev.caraalink.carapp.fauto.ui.car.PhoneStatusMonitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import dev.caraalink.link.CarSession
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.caraalink.MainActivity
import dev.caraalink.connection.ConnectionPhase
import dev.caraalink.connection.ConnectionSnapshot
import dev.caraalink.connection.ConnectionStateHolder
import dev.caraalink.R
import dev.caraalink.settings.AppSettings
import dev.caraalink.connection.CarLink
import dev.caraalink.connection.WirelessPhase
import dev.caraalink.diagnostics.AdbHandshakeProbe
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.link.SocketTransport
import dev.caraalink.media.PlaybackStopper
import dev.caraalink.usb.UsbAccessoryConnection
import dev.caraalink.wireless.CarHello
import dev.caraalink.wireless.CarMatch
import dev.caraalink.wireless.NearbyDevice
import dev.caraalink.wireless.RememberedCar
import dev.caraalink.wireless.WirelessLink
import dev.caraalink.wireless.findCar
import java.net.InetAddress
import dev.caraalink.diagnostics.UsbSnifferDiagnostic

/**
 * Keeps the USB link alive while the app is backgrounded (screen off is
 * expected and fine — see claude/roadmap.md; this does NOT force the screen
 * on, only holds a partial wake lock so the CPU doesn't doze mid-read).
 * Currently only drives [UsbSnifferDiagnostic]; swap in the real protocol
 * once Phase 3 lands.
 */
class UsbLinkForegroundService : Service() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    /** Keeps Wi-Fi Direct out of power-save: prevents stalls when the phone screen turns on/off. */
    private var wifiLock: WifiManager.WifiLock? = null
    private var sniffer: UsbSnifferDiagnostic? = null
    private var adbProbe: AdbHandshakeProbe? = null
    private var session: CarSession? = null
    private var pendingAccessory: UsbAccessory? = null
    private var resumeActiveMode: ((UsbAccessory) -> Unit)? = null
    private var detachStopRunnable: Runnable? = null
    // Confirmed from real logs (chatgpt-status.md "EIO" findings): the
    // Mirror transport dies with "read failed: EIO" after sustained use,
    // at a different request count every time -- not a fixed timeout or
    // counter, looks like CarbitLink itself dropping the link. Previously
    // this always fell straight to stopSelfCleanly(), which is the actual
    // mechanism behind the long-standing "have to manually toggle head
    // unit server" complaint. The accessory is usually still physically
    // attached when this happens (unlike a real unplug, which the
    // detachReceiver below already handles separately with its own grace
    // period) -- reusing the already-granted [pendingAccessory] avoids
    // re-triggering Android's accessory chooser (see maybeScheduleReconnect's
    // comment for why a *fresh* openAccessory() retry loop was avoided
    // before). Capped and backed off so a permanently-dead link still gives
    // up instead of retrying forever.
    private var transportReconnectAttempts = 0
    private var transportReconnectRunnable: Runnable? = null
    private var sessionIsQd = false
    private var stopping = false
    /** True between a cable detach and the delayed hand-over to the remembered wireless car. */
    private var autoSwitchPending = false
    private var autoSwitchRunnable: Runnable? = null

    private val wirelessLog by lazy { DiagnosticLogger(this, "wireless") }
    private var wirelessLink: WirelessLink? = null
    private var wirelessTarget: RememberedCar? = null
    private var connectingTo: String? = null
    private var carHost: Pair<String, InetAddress?>? = null
    private var wirelessStreamed = false
    private var wirelessTimeout: Runnable? = null
    private var reconnectUntil = 0L

    private var stateListenerRegistered = false
    private var foregroundStarted = false
    private var foregroundLocationType = false
    @Volatile private var lastCarAppsState = false

    private fun attachStateListener() {
        if (stateListenerRegistered) return
        ConnectionStateHolder.addListener(stateListener)
        stateListenerRegistered = true
    }

    private fun detachStateListener() {
        if (!stateListenerRegistered) return
        stateListenerRegistered = false
        ConnectionStateHolder.removeListener(stateListener)
    }

    private val stateListener: (ConnectionSnapshot) -> Unit = stateListener@{ snapshot ->
        if (!stateListenerRegistered) return@stateListener
        updateNotification(snapshot)
        // A reconnect that streams again refills the budget; a dead link never streams, so it still gives up.
        if (snapshot.phase == ConnectionPhase.STREAMING && snapshot.link == CarLink.WIRELESS && snapshot.wireless != WirelessPhase.IDLE) {
            handler.post { onWirelessStreaming() }
        }
        if (snapshot.phase == ConnectionPhase.STREAMING) {
            handler.post { transportReconnectAttempts = 0 }
            AppSettings.setCarConnectedOnce(this)
        }
        // Standalone Car Apps needs the location foreground type while its host reads GPS.
        if (snapshot.carApps != lastCarAppsState) {
            lastCarAppsState = snapshot.carApps
            handler.post { updateForegroundLocationType() }
        }
    }

    // Shouldn't keep running (and showing a notification) indefinitely once
    // actually unplugged from the car -- 30s grace in case it's a brief
    // reseat, then quietly stop: no lingering service, no lingering AA
    // reconnect loop, notification gone.
    private var detaching = false

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Log.i(TAG, "USB_ACCESSORY_DETACHED")
            handleUsbDetached()
        }
    }

    /** Physical USB unplug (or transport gone with no accessory): tear the cable session down quietly. */
    private fun handleUsbDetached() {
        val linkBefore = ConnectionStateHolder.snapshot.link
        // A quiet-period/reconnect wait can be pending before the link ever became CABLE.
        val cablePending = pendingAccessory != null || transportReconnectRunnable != null ||
            (session != null && linkBefore != CarLink.WIRELESS)
        if (linkBefore != CarLink.CABLE && !cablePending) {
            Log.i(TAG, "USB detach ignored: link=$linkBefore")
            return
        }
        detaching = true
        // The accessory is physically gone: stop retrying the dead transport and forget the
        // stale accessory, otherwise retries fail with "openAccessory() returned null" and
        // leave the UI stuck in ERROR. A replug starts a fresh session from its own intent.
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        transportReconnectAttempts = 0
        pendingAccessory = null
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        sniffer?.stop()
        adbProbe?.stop()
        adbProbe = null
        val car = AppSettings.wirelessCar(this@UsbLinkForegroundService)
        val switchingToWireless = shouldAutoSwitchOnDetach(
            enabled = AppSettings.autoSwitchWireless(this@UsbLinkForegroundService),
            hasRememberedCar = car != null,
            hasPermission = hasNearbyPermission(),
            stopping = stopping,
            link = linkBefore,
        )
        // End the dead session quietly: releases AA probe, encoder and displays without
        // reporting ERROR or stopping the service during the replug grace period. When
        // switching to the remembered wireless car, keep AA/media alive for that handover.
        val ended = session
        if (ended != null) recordQdCloseIfNeeded()
        if (switchingToWireless) ended?.stopForHandover() else ended?.stopFromDetach()
        sessionSilencedMedia = ended?.silencedMediaOnRelease == true
        if (session === ended) session = null
        ConnectionStateHolder.update {
            it.copy(
                link = CarLink.NONE, phase = ConnectionPhase.DISCONNECTED, lastError = null,
                mirroring = false, desktop = false, carApps = false,
            )
        }
        if (switchingToWireless && car != null) {
            Log.i(TAG, "USB detached -- switching to wireless '${car.name}' in ${AUTO_SWITCH_DELAY_MS}ms")
            detachStopRunnable?.let { handler.removeCallbacks(it) }
            detachStopRunnable = null
            autoSwitchPending = true
            sessionSilencedMedia = false
            autoSwitchRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable {
                autoSwitchRunnable = null
                if (autoSwitchPending) autoSwitchToWireless(car)
            }
            autoSwitchRunnable = runnable
            handler.postDelayed(runnable, AUTO_SWITCH_DELAY_MS)
            return
        }
        Log.i(TAG, "USB_ACCESSORY_DETACHED -- stopping in 30s unless reattached")
        if (linkBefore != CarLink.CABLE) {
            // Still waiting for the cable session to come up (quiet period / reconnect): nothing
            // is live to keep through the 30s grace, and the pending runnables were just cancelled.
            // Keep sessionSilencedMedia from the session's own release so stopMediaPlayback
            // doesn't silence a second time, and stop right away.
            Log.i(TAG, "USB_ACCESSORY_DETACHED -- no cable session yet, stopping now")
            stopping = true
            stopSelfCleanly()
            return
        }
        // The delayed stop runs later; media may play meanwhile, so don't let the just-released
        // session's dedup flag suppress the final stop-media in cleanUp()/onDestroy().
        sessionSilencedMedia = false
        val runnable = Runnable {
            Log.i(TAG, "detachStopRunnable: still unplugged after 30s, stopping")
            stopping = true
            stopSelfCleanly()
        }
        detachStopRunnable = runnable
        handler.postDelayed(runnable, 30_000L)
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        attachStateListener()
        val filter = IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(detachReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(detachReceiver, filter)
        }
        PhoneStatusMonitor.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand: action=${intent?.action}")
        // A fresh START can arrive on this same instance after cleanUp() removed the listener.
        if (intent?.action != ACTION_STOP) attachStateListener()
        when (intent?.action) {
            ACTION_START_SNIFFER -> handleStart(intent) { accessory -> beginSniffing(accessory) }
            ACTION_START_ADB_PROBE -> handleStart(intent) { accessory -> beginAdbProbe(accessory) }
            ACTION_START_SESSION -> handleStart(intent) { accessory -> beginSession(accessory) }
            ACTION_START_WIRELESS -> {
                val address = intent.getStringExtra(EXTRA_CAR_ADDRESS)
                val target = address?.let { RememberedCar(intent.getStringExtra(EXTRA_CAR_NAME) ?: it, it) }
                    ?: AppSettings.wirelessCar(this)
                beginWireless(target)
            }
            ACTION_START_MIRROR -> beginMirror(intent)
            ACTION_STOP_MIRROR -> session?.stopMirror(openAa = intent.getBooleanExtra(EXTRA_OPEN_AA, false))
            ACTION_MIRROR_DENIED -> session?.onMirrorDenied()
            ACTION_START_DESKTOP -> session?.startDesktop()
            ACTION_STOP_DESKTOP -> session?.stopDesktop(openAa = intent.getBooleanExtra(EXTRA_OPEN_AA, false))
            ACTION_START_CARAPPS -> session?.startCarApps()
            ACTION_STOP_CARAPPS -> session?.stopCarApps(openAa = intent.getBooleanExtra(EXTRA_OPEN_AA, false))
            ACTION_OPEN_AA -> session?.openAndroidAutoFromUser()
            ACTION_STOP -> {
                Log.i(TAG, "onStartCommand: ACTION_STOP")
                stopping = true
                stopSelfCleanly()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent, begin: (UsbAccessory) -> Unit) {
        val accessory = intent.getParcelableExtra<UsbAccessory>(UsbManager.EXTRA_ACCESSORY)
        if (accessory == null) {
            Log.w(TAG, "handleStart: ${intent.action} with no EXTRA_ACCESSORY")
            return
        }
        Log.i(TAG, "handleStart: ${intent.action} with accessory=${accessory.manufacturer}/${accessory.model}")
        attachStateListener()
        pendingAccessory = accessory
        // The cable wins: drop any wireless search or pending hand-over before the cable session starts.
        autoSwitchPending = false
        autoSwitchRunnable?.let { handler.removeCallbacks(it) }
        autoSwitchRunnable = null
        closeWireless(disconnect = true)
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        // A fresh connect request from outside (user action, accessory
        // attach) -- not an internal transport-failure retry -- so the
        // backoff/stop state from any earlier reconnect attempt no longer
        // applies. QDLink re-enumerates the accessory immediately after a
        // session closes, so don't let that reset its quiet period/backoff.
        val qd = UsbAccessoryConnection.isQdLink(accessory)
        val quietLeftMs = if (qd && lastQdCloseAt > 0L) {
            (QD_MIN_QUIET_MS - (SystemClock.elapsedRealtime() - lastQdCloseAt)).coerceAtLeast(0L)
        } else 0L
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        if (quietLeftMs == 0L) transportReconnectAttempts = 0
        stopping = false
        detaching = false
        mediaSilenced = false
        sessionSilencedMedia = false
        // CRASH SEEN ON REAL HARDWARE (claude/roadmap.md): starting a
        // connectedDevice-typed foreground service throws SecurityException
        // once the accessory's permission grant has lapsed (e.g. it was
        // unplugged between the intent being sent and this running). Don't
        // let that take the whole app down.
        val started = try {
            startForegroundWithMic()
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "startForeground(connectedDevice) refused -- accessory permission likely lapsed", e)
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = "No USB accessory permission") }
            stopSelf()
            false
        }
        if (started) {
            acquireWakeLock()
            if (quietLeftMs > 0L) {
                Log.i(TAG, "handleStart: QDLink quiet period, waiting ${quietLeftMs}ms before reopening")
                val runnable = Runnable {
                    transportReconnectRunnable = null
                    if (!stopping && !detaching && pendingAccessory === accessory &&
                        UsbAccessoryConnection.isHeadUnitAttached(this)) {
                        begin(accessory)
                    } else if (!UsbAccessoryConnection.isHeadUnitAttached(this)) {
                        stopSelfCleanly()
                    }
                }
                transportReconnectRunnable = runnable
                handler.postDelayed(runnable, quietLeftMs)
            } else {
                begin(accessory)
            }
        }
    }

    private fun beginSniffing(accessory: UsbAccessory) {
        Log.i(TAG, "beginSniffing: ${accessory.manufacturer}/${accessory.model}")
        adbProbe?.stop()
        sniffer?.stop()
        val s = UsbSnifferDiagnostic(this)
        sniffer = s
        resumeActiveMode = ::beginSniffing
        s.start(accessory)
    }

    private fun beginAdbProbe(accessory: UsbAccessory) {
        Log.i(TAG, "beginAdbProbe: ${accessory.manufacturer}/${accessory.model}")
        sniffer?.stop()
        adbProbe?.stop()
        val p = AdbHandshakeProbe(this)
        adbProbe = p
        resumeActiveMode = ::beginAdbProbe
        p.start(accessory)
    }

    private fun beginSession(accessory: UsbAccessory) {
        // Stop a wireless session while link is still WIRELESS, so its ERROR can't stop the service.
        // It keeps Android Auto running, and the cable session attaches to it (openAndroidAuto).
        if (ConnectionStateHolder.snapshot.link == CarLink.WIRELESS) {
            session?.stop()
            session = null
        }
        ConnectionStateHolder.update { it.copy(link = CarLink.CABLE, wireless = WirelessPhase.IDLE, suggestion = null) }
        mediaSilenced = false
        sessionSilencedMedia = false
        Log.i(TAG, "beginSession: ${accessory.manufacturer}/${accessory.model}")
        sniffer?.stop()
        adbProbe?.stop()
        if (session != null) recordQdCloseIfNeeded()
        sessionIsQd = UsbAccessoryConnection.isQdLink(accessory)
        session?.stop()
        lateinit var s: CarSession
        s = CarSession(this, accessory) { reason ->
            handler.post {
                if (session !== s) return@post
                Log.i(TAG, "session ended: $reason")
                if (UsbAccessoryConnection.isQdLink(accessory)) lastQdCloseAt = SystemClock.elapsedRealtime()
                sessionIsQd = false
                sessionSilencedMedia = s.silencedMediaOnRelease
                session = null
                if (autoSwitchPending) {
                    Log.i(TAG, "session ended while waiting to switch to wireless")
                } else if (!stopping && isTransportIoFailure(reason) && pendingAccessory != null) {
                    scheduleTransportReconnect()
                } else {
                    stopSelfCleanly()
                }
            }
        }
        session = s
        if (!s.start()) {
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = "openAccessory() returned null") }
            if (sessionIsQd) lastQdCloseAt = SystemClock.elapsedRealtime()
            sessionIsQd = false
            session = null
            // openAccessory() can fail this way for a beat right after a
            // physical USB-C reconnect (uevent port0-partner "add" lands a
            // few hundred ms before the accessory is actually openable) --
            // confirmed live: a reconnect attempt landed here mid-retry
            // sequence and this unconditionally called stopSelfCleanly(),
            // throwing away the remaining retry budget even though the
            // accessory physically came back ~4s later. Route through the
            // same retry path as a transport read/write failure instead of
            // giving up on the first miss.
            if (!stopping && pendingAccessory != null) {
                scheduleTransportReconnect()
            } else {
                stopSelfCleanly()
            }
            return
        }
    }

    override fun onDestroy() {
        autoSwitchPending = false
        detaching = false
        autoSwitchRunnable?.let { handler.removeCallbacks(it) }
        autoSwitchRunnable = null
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        pendingAccessory = null
        stopping = true
        foregroundStarted = false
        foregroundLocationType = false
        lastCarAppsState = false
        closeWireless(disconnect = true)
        detachStateListener()
        if (session != null) recordQdCloseIfNeeded()
        val ended = session
        session = null
        ended?.stop()
        // Covers OS destroying the service directly (not only ACTION_STOP/cleanUp): AA, media and TTS.
        stopMediaPlayback(alreadySilenced = alreadySilencedBySession(ended))
        sessionSilencedMedia = false
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        runCatching { unregisterReceiver(detachReceiver) }
        PhoneStatusMonitor.stop()
        sniffer?.stop()
        adbProbe?.stop()
        releaseWakeLock()
        // Safety net if the notification was posted after stopForeground or the service was killed directly.
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Called by the sniffer/transport layer (via ConnectionStateHolder) on
     * link loss. No auto-retry here (holding/retrying the accessory blocked
     * Android's app chooser on the next plug-in) -- just release everything;
     * [detachReceiver] handles the real "give it 30s in case it's a brief
     * reseat" grace period off the actual USB detach event instead.
     */
    private var lastPhase: ConnectionPhase? = null

    private fun maybeScheduleReconnect(snapshot: ConnectionSnapshot) {
        val previous = lastPhase
        lastPhase = snapshot.phase
        if (autoSwitchPending || detaching) return
        // Wireless runs its own reconnect window; see onWirelessSessionEnded.
        if (!shouldStopOnError(previous, snapshot)) return
        // A cable session's end callback reopens or stops; stopping here left its reopen running unprotected.
        if (session != null) return
        stopSelfCleanly()
    }

    /**
     * Android 14 refuses a microphone-typed start from the background (transport reconnects run there),
     * so fall back to connectedDevice alone rather than failing the session. The location type is
     * added only when the Car Apps host is active (or Wi-Fi Direct scanning needs it on Android <= 12)
     * and a location permission is granted; otherwise a background location-type start would throw.
     */
    private fun startForegroundWithMic(wireless: Boolean = false) {
        val notification = buildNotification(ConnectionStateHolder.snapshot)
        val micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        // The microphone type only exists from Android 11; on 10 it's an undeclared type and throws.
        val micType = if (micGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val location = if (wantsLocationForegroundType(wireless)) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val mirror = mirrorType()
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        // Try the richest type set first, dropping microphone/location when the system refuses it
        // (missing permission, background while-in-use restriction). Mirror stays in every attempt so
        // the screen-sharing flow still sees a refusal and can deny mirroring.
        val attempts = listOf(
            base or micType or location or mirror,
            base or micType or mirror,
            base or location or mirror,
            base or mirror,
        ).distinct()
        var lastError: RuntimeException? = null
        for (types in attempts) {
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                foregroundStarted = true
                foregroundLocationType = (types and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) != 0
                return
            } catch (e: RuntimeException) {
                lastError = e
                Log.w(TAG, "startForeground types=0x${types.toString(16)} refused -- trying simpler types", e)
            }
        }
        throw lastError ?: RuntimeException("startForeground failed")
    }

    private fun hasAnyLocationPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun wantsLocationForegroundType(wireless: Boolean): Boolean {
        // Wi-Fi Direct scans count as location access up to Android 12, so a reconnect mid-drive needs this type.
        val wifiScan = wireless && needsLocationForWifiDirect() && hasFineLocation()
        // The standalone Car Apps host reads GPS for hosted apps while the phone screen may be off.
        val carAppsHost = ConnectionStateHolder.snapshot.carApps && hasAnyLocationPermission()
        return wifiScan || carAppsHost
    }

    /** Adds/removes the location foreground type when Car Apps starts or stops on the car. */
    private fun updateForegroundLocationType() {
        if (!stateListenerRegistered || !foregroundStarted || stopping) return
        val snapshot = ConnectionStateHolder.snapshot
        val wireless = snapshot.link == CarLink.WIRELESS
        val want = wantsLocationForegroundType(wireless)
        if (want == foregroundLocationType) return
        runCatching { startForegroundWithMic(wireless = wireless) }
            .onFailure { Log.w(TAG, "foreground location type update failed", it) }
    }

    /** True from the moment sharing is allowed until the session ends; every later startForeground keeps the type. */
    @Volatile private var mirrorGranted = false
    @Volatile private var wasMirroring = false

    /** Android only hands out the screen capture once the service runs as a mediaProjection foreground service. */
    private fun beginMirror(intent: Intent) {
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        val s = session
        mirrorGranted = true
        try {
            startForegroundWithMic(wireless = ConnectionStateHolder.snapshot.link == CarLink.WIRELESS)
        } catch (e: RuntimeException) {
            Log.w(TAG, "startForeground for screen sharing failed", e)
            mirrorGranted = false
            s?.onMirrorDenied()
            return
        }
        if (s == null || data == null) {
            Log.w(TAG, "screen sharing allowed but no car session")
            mirrorGranted = false
            startForegroundWithMic(wireless = ConnectionStateHolder.snapshot.link == CarLink.WIRELESS)
            if (s == null && ConnectionStateHolder.snapshot.link == CarLink.NONE &&
                detachStopRunnable == null && !autoSwitchPending && !detaching && !stopping
            ) stopSelfCleanly()
            return
        }
        val projection = getSystemService(android.media.projection.MediaProjectionManager::class.java)
            .getMediaProjection(code, data)
        if (projection == null) {
            mirrorGranted = false
            s.onMirrorDenied()
            return
        }
        s.startMirror(projection)
    }

    private fun mirrorType() = if (mirrorGranted) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0

    private fun needsLocationForWifiDirect() = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2

    private fun hasFineLocation() =
        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun hasNearbyPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            android.Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            android.Manifest.permission.ACCESS_FINE_LOCATION
        }
        return checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** Cable was unplugged while a remembered wireless car is available: hand over instead of shutting down. */
    private fun autoSwitchToWireless(car: RememberedCar) {
        autoSwitchPending = false
        if (stopping) return
        detaching = false
        Log.i(TAG, "auto-switch: switching from cable to wireless '${car.name}'")
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        transportReconnectAttempts = 0
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        pendingAccessory = null
        sniffer?.stop()
        adbProbe?.stop()
        adbProbe = null
        if (session != null) recordQdCloseIfNeeded()
        // Handover: the AA session was kept alive for wireless by stopForHandover().
        val ended = session
        ended?.stopForHandover()
        sessionSilencedMedia = ended?.silencedMediaOnRelease == true
        session = null
        ConnectionStateHolder.update {
            it.copy(link = CarLink.NONE, phase = ConnectionPhase.DISCONNECTED, mirroring = false, desktop = false)
        }
        beginWireless(car)
    }

    // --- wireless ---

    private fun beginWireless(target: RememberedCar?) {
        // startForegroundService needs startForeground even when there turns out to be nothing to do.
        startForegroundWithMic(wireless = true)
        autoSwitchPending = false
        autoSwitchRunnable?.let { handler.removeCallbacks(it) }
        autoSwitchRunnable = null
        val cableWins = ConnectionStateHolder.snapshot.link == CarLink.CABLE ||
            UsbAccessoryConnection.isHeadUnitAttached(this)
        if (target == null || cableWins) {
            wirelessLog.log("start wireless ignored: ${if (target == null) "no car" else "cable session active"}")
            if (session == null) stopSelfCleanly()
            return
        }
        wirelessLog.log("start wireless: looking for '${target.name}' ${target.address}")
        stopping = false
        mediaSilenced = false
        sessionSilencedMedia = false
        acquireWakeLock()
        closeWireless(disconnect = false)
        acquireWifiLock()
        wirelessTarget = target
        wirelessStreamed = false
        ConnectionStateHolder.update {
            it.copy(link = CarLink.WIRELESS, wireless = WirelessPhase.SEARCHING, suggestion = null,
                phase = ConnectionPhase.DISCONNECTED, target = target)
        }
        startWirelessSession()
        wirelessLink = WirelessLink(this, wirelessLog, wirelessListener).also { it.scan() }
        armWirelessTimeout(SEARCH_TIMEOUT_MS) { endWireless(WirelessPhase.NOT_FOUND) }
    }

    private fun startWirelessSession() {
        session?.stop()
        session = null
        lateinit var s: CarSession
        s = CarSession(this, null, keepAndroidAuto = true) { reason -> handler.post { if (session === s) onWirelessSessionEnded(reason) } }
        session = s
        s.startWireless()
    }

    private val wirelessListener = object : WirelessLink.Listener {
        override fun onPeers(peers: List<NearbyDevice>) {
            val target = wirelessTarget ?: return
            if (connectingTo != null || carHost != null) return
            when (val match = findCar(peers, target)) {
                is CarMatch.Found -> {
                    connectingTo = match.device.address
                    val found = target.copy(name = match.device.name)
                    wirelessTarget = found
                    val reconnecting = reconnectUntil > 0
                    ConnectionStateHolder.update {
                        it.copy(wireless = if (reconnecting) WirelessPhase.RECONNECTING else WirelessPhase.CONNECTING, suggestion = null, target = found)
                    }
                    wirelessLink?.connect(match.device.address)
                    if (!reconnecting) armWirelessTimeout(CONNECT_TIMEOUT_MS) { onAttemptFailed() }
                }
                is CarMatch.SameName -> ConnectionStateHolder.update { it.copy(suggestion = match.device) }
                CarMatch.None -> {}
            }
        }

        override fun onCarReachable(host: String, local: InetAddress?) {
            carHost = host to local
            if (ConnectionStateHolder.snapshot.wireless == WirelessPhase.SEARCHING) {
                ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.CONNECTING) }
                armWirelessTimeout(CONNECT_TIMEOUT_MS) { onAttemptFailed() }
            }
            sendHello(host, local)
        }

        override fun onGroupLost() {
            carHost = null
            connectingTo = null
            if (stopping || wirelessTarget == null) return
            if (!wirelessStreamed) {
                wirelessLink?.scan()
                return
            }
            if (needsLocationForWifiDirect() && !hasFineLocation()) {
                notifyOpenToReconnect()
                endWireless(WirelessPhase.IDLE)
                return
            }
            wirelessLog.log("link lost -- reconnecting for up to ${RECONNECT_WINDOW_MS / 1000}s")
            reconnectUntil = android.os.SystemClock.elapsedRealtime() + RECONNECT_WINDOW_MS
            ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.RECONNECTING) }
            startWirelessSession()
            wirelessLink?.scan()
            armWirelessTimeout(RECONNECT_WINDOW_MS) { endWireless(WirelessPhase.IDLE) }
        }

        override fun onWifiOff() = endWireless(WirelessPhase.WIFI_OFF)
    }

    /** Our own name first; CarbitLink's only if the car hasn't connected back within 3 s. */
    private fun sendHello(host: String, local: InetAddress?) {
        Thread({
            val before = SocketTransport.accepted
            for ((label, pkg) in listOf("own" to packageName, "carbitlink" to CarHello.CARBITLINK_PACKAGE)) {
                val answered = CarHello.send(host, local, pkg)
                val until = android.os.SystemClock.elapsedRealtime() + HELLO_WAIT_MS
                while (SocketTransport.accepted == before && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(100)
                if (SocketTransport.accepted > before) {
                    wirelessLog.log("hello answered: $label (reply=$answered)")
                    return@Thread
                }
                wirelessLog.log("hello as $label: no connect-back (reply=$answered)")
            }
            handler.post { if (carHost?.first == host) onAttemptFailed() }
        }, "car-hello").start()
    }

    /** Gives up, or inside the reconnect window drops the attempt and scans again. */
    private fun onAttemptFailed() {
        val phase = afterFailedAttempt(reconnectUntil, android.os.SystemClock.elapsedRealtime())
        if (phase != null) {
            endWireless(phase)
            return
        }
        wirelessLog.log("attempt failed -- scanning again inside the reconnect window")
        connectingTo = null
        carHost = null
        wirelessLink?.disconnect()
        wirelessLink?.scan()
    }

    private fun onWirelessStreaming() {
        val target = wirelessTarget ?: return
        cancelWirelessTimeout()
        reconnectUntil = 0L
        wirelessStreamed = true
        // The initial lock acquired in beginWireless can be dropped while Wi-Fi
        // Direct reconfigures the radio (group formation disables/re-enables Wi-Fi).
        // Re-acquire once the session is actually streaming so the lock is held
        // for the whole session, not just during discovery.
        acquireWifiLock(force = true)
        AppSettings.setWirelessCar(this, target)
        ConnectionStateHolder.update { it.copy(wireless = WirelessPhase.IDLE, suggestion = null) }
        wirelessLog.log("streaming to '${target.name}' -- remembered")
    }

    /** The car closed its connections; a group that is still up gets a fresh session and one more hello. */
    private fun onWirelessSessionEnded(reason: String) {
        session = null
        if (stopping || wirelessLink == null) return
        wirelessLog.log("wireless session ended: $reason")
        val host = carHost ?: return
        startWirelessSession()
        sendHello(host.first, host.second)
    }

    private fun endWireless(phase: WirelessPhase) {
        wirelessLog.log("wireless ended: $phase")
        ConnectionStateHolder.update { it.copy(wireless = phase) }
        stopping = true
        stopSelfCleanly()
    }

    private fun closeWireless(disconnect: Boolean) {
        cancelWirelessTimeout()
        wirelessLink?.let {
            if (disconnect) it.disconnect()
            it.close()
        }
        wirelessLink = null
        releaseWifiLock()
        wirelessTarget = null
        connectingTo = null
        carHost = null
        reconnectUntil = 0L
    }

    private fun armWirelessTimeout(ms: Long, onTimeout: () -> Unit) {
        cancelWirelessTimeout()
        val r = Runnable { wirelessTimeout = null; onTimeout() }
        wirelessTimeout = r
        handler.postDelayed(r, ms)
    }

    private fun cancelWirelessTimeout() {
        wirelessTimeout?.let { handler.removeCallbacks(it) }
        wirelessTimeout = null
    }

    private fun notifyOpenToReconnect() {
        val name = wirelessTarget?.name ?: return
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.wireless_open_to_reconnect, name))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(OPEN_TO_RECONNECT_ID, n) }
    }

    /** Transport-level read/write failure, as opposed to a clean close or a real unplug. */
    private fun isTransportIoFailure(reason: String): Boolean =
        reason.contains("read failed", ignoreCase = true) || reason.contains("write failed", ignoreCase = true) ||
            reason.startsWith("watchdog")

    private fun recordQdCloseIfNeeded() {
        if (sessionIsQd) lastQdCloseAt = SystemClock.elapsedRealtime()
        sessionIsQd = false
    }

    private fun scheduleTransportReconnect() {
        // A retry/backoff delays the final stop; media can start before we give up, so the
        // release-time dedup flag must not suppress cleanUp()/onDestroy() media stopping.
        sessionSilencedMedia = false
        val accessory = pendingAccessory ?: return
        if (!UsbAccessoryConnection.isHeadUnitAttached(this)) {
            Log.i(TAG, "scheduleTransportReconnect: accessory gone -- treating as USB detach")
            handleUsbDetached()
            return
        }
        val qd = UsbAccessoryConnection.isQdLink(accessory)
        // QDLink keeps trying while plugged in; an unplug still stops the service through detachReceiver.
        if (!qd && transportReconnectAttempts >= MAX_TRANSPORT_RECONNECT_ATTEMPTS) {
            Log.w(TAG, "scheduleTransportReconnect: giving up after $transportReconnectAttempts attempts")
            stopSelfCleanly()
            return
        }
        transportReconnectAttempts++
        val baseDelayMs = if (qd) QD_RECONNECT_DELAYS_MS[minOf(transportReconnectAttempts, QD_RECONNECT_DELAYS_MS.size) - 1]
            else TRANSPORT_RECONNECT_BASE_DELAY_MS * (1L shl (transportReconnectAttempts - 1))
        val quietLeftMs = if (qd && lastQdCloseAt > 0L) {
            (QD_MIN_QUIET_MS - (SystemClock.elapsedRealtime() - lastQdCloseAt)).coerceAtLeast(0L)
        } else 0L
        val delayMs = maxOf(baseDelayMs, quietLeftMs)
        Log.i(TAG, "scheduleTransportReconnect: attempt $transportReconnectAttempts in ${delayMs}ms")
        val runnable = Runnable {
            transportReconnectRunnable = null
            if (!stopping) beginSession(accessory)
        }
        transportReconnectRunnable = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private var cleaningUp = false
    /** True once this service instance has silenced AA/media/TTS for the current stop. */
    private var mediaSilenced = false
    /** Set when a session's own release already stopped AA and paused media (even after session became null). */
    @Volatile private var sessionSilencedMedia = false

    private fun alreadySilencedBySession(ended: CarSession?): Boolean =
        sessionSilencedMedia ||
            (ended != null && sessionReleaseSilencedMedia(ended.handsOverAndroidAuto, ended.silencedMediaOnRelease))

    /**
     * App turned off / disconnected: stop AA playback and any music, video sound or speech still playing.
     * [alreadySilenced] skips the duplicated AA stop/media pause when the session's own release just did it.
     */
    private fun stopMediaPlayback(alreadySilenced: Boolean = false) {
        if (mediaSilenced) return
        mediaSilenced = true
        if (!alreadySilenced) {
            dev.caraalink.aa.AaSessionProbe.active?.stop()
            PlaybackStopper.pauseActiveMedia(applicationContext)
        }
        dev.caraalink.carapp.fauto.notify.CarNotificationListener.instance?.stopSpeaking()
    }

    private fun stopSelfCleanly() {
        // A session stopped in here reports ERROR, which reaches maybeScheduleReconnect and calls back in.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { stopSelfCleanly() }
            return
        }
        if (cleaningUp) return
        cleaningUp = true
        try {
            cleanUp()
        } finally {
            cleaningUp = false
        }
    }

    private fun cleanUp() {
        stopping = true
        detaching = false
        autoSwitchPending = false
        autoSwitchRunnable?.let { handler.removeCallbacks(it) }
        autoSwitchRunnable = null
        transportReconnectRunnable?.let { handler.removeCallbacks(it) }
        transportReconnectRunnable = null
        detachStopRunnable?.let { handler.removeCallbacks(it) }
        detachStopRunnable = null
        pendingAccessory = null
        closeWireless(disconnect = true)
        if (session != null) recordQdCloseIfNeeded()
        val ended = session
        session = null
        ended?.stop()
        // Wireless sessions leave Android Auto running for a handover; the service ending is the last owner.
        stopMediaPlayback(alreadySilenced = alreadySilencedBySession(ended))
        sessionSilencedMedia = false
        // Searching phases end with the service; NOT_FOUND, FAILED and WIFI_OFF stay for Home.
        ConnectionStateHolder.update {
            val active = it.wireless == WirelessPhase.SEARCHING || it.wireless == WirelessPhase.CONNECTING || it.wireless == WirelessPhase.RECONNECTING
            it.copy(
                link = CarLink.NONE, wireless = if (active) WirelessPhase.IDLE else it.wireless,
                phase = ConnectionPhase.DISCONNECTED, lastError = null, mirroring = false, desktop = false, carApps = false,
            )
        }
        sniffer?.stop()
        adbProbe?.stop()
        adbProbe = null
        releaseWakeLock()
        // Stop tracking state before leaving the foreground so a late update can't redraw the notification.
        detachStateListener()
        foregroundStarted = false
        foregroundLocationType = false
        lastCarAppsState = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "caraalink:usb-link").apply {
            setReferenceCounted(false)
            acquire(/* no timeout — released explicitly on stop/destroy */)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun acquireWifiLock(force: Boolean = false) {
        if (!force && wifiLock?.isHeld == true) return
        releaseWifiLock()
        val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
        runCatching {
            val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "caraalink:wireless")
            lock.setReferenceCounted(false)
            lock.acquire()
            wifiLock = lock
            wirelessLog.log("wifi low-latency lock acquired (held=${lock.isHeld})")
        }.onFailure {
            wirelessLog.log("wifi lock failed: $it")
        }
    }

    private fun releaseWifiLock() {
        wifiLock?.let {
            if (it.isHeld) {
                it.release()
                wirelessLog.log("wifi low-latency lock released")
            }
        }
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.fgs_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updateNotification(snapshot: ConnectionSnapshot) {
        // Late/queued updates after cleanUp() detached the listener must not re-post the notification.
        if (!stateListenerRegistered) return
        // Sharing ended (exit, unplug, stopped from the phone): later foreground starts mustn't claim it any more.
        if (wasMirroring && !snapshot.mirroring) mirrorGranted = false
        wasMirroring = snapshot.mirroring
        maybeScheduleReconnect(snapshot)
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: ConnectionSnapshot): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, UsbLinkForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )

        // Drivers see this on every drive, so plain words; the raw error stays in the logs.
        val carName = wirelessTarget?.name ?: snapshot.carName ?: ""
        val statusText = when {
            snapshot.link == CarLink.WIRELESS && snapshot.wireless == WirelessPhase.RECONNECTING ->
                getString(R.string.fgs_reconnecting_wireless, carName)
            snapshot.link == CarLink.WIRELESS && snapshot.phase == ConnectionPhase.STREAMING ->
                getString(R.string.fgs_connected_wireless, carName)
            else -> cableStatus(snapshot)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                when {
                    snapshot.mirroring -> getString(R.string.fgs_mirroring)
                    snapshot.desktop -> getString(R.string.fgs_desktop)
                    snapshot.carApps -> getString(R.string.fgs_carapps)
                    else -> statusText
                },
            )
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
        if (snapshot.mirroring || snapshot.desktop || snapshot.carApps) {
            val action = when {
                snapshot.desktop -> ACTION_STOP_DESKTOP
                snapshot.carApps -> ACTION_STOP_CARAPPS
                else -> ACTION_STOP_MIRROR
            }
            val backToAa = PendingIntent.getService(
                this, 1,
                Intent(this, UsbLinkForegroundService::class.java)
                    .setAction(action)
                    .putExtra(EXTRA_OPEN_AA, true),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.mirror_back_to_aa), backToAa)
        }
        return builder.addAction(0, getString(R.string.fgs_stop), stopIntent).build()
    }

    private fun cableStatus(snapshot: ConnectionSnapshot): String = when (snapshot.phase) {
        ConnectionPhase.STREAMING -> getString(R.string.fgs_connected)
        ConnectionPhase.ERROR -> getString(R.string.fgs_problem)
        ConnectionPhase.SNIFFING -> "Diagnostic sniffer running (${snapshot.bytesRead} bytes)"
        else -> getString(R.string.fgs_connecting)
    }

    companion object {
        private const val TAG = "UsbLinkForegroundService"
        private const val CHANNEL_ID = "usb_link"
        private const val NOTIFICATION_ID = 1
        private const val MAX_TRANSPORT_RECONNECT_ATTEMPTS = 4
        private const val TRANSPORT_RECONNECT_BASE_DELAY_MS = 2_000L
        /** Shared across service instances: QDLink ignores a cable session within ~6 s of the last one. */
        @Volatile private var lastQdCloseAt = 0L
        /** Stay safely past that quiet-period boundary. */
        private const val QD_MIN_QUIET_MS = 7_000L
        private val QD_RECONNECT_DELAYS_MS = longArrayOf(7_000, 10_000, 20_000, 30_000, 60_000)
        private const val OPEN_TO_RECONNECT_ID = 4
        /** Long enough to outlast a Wi-Fi Direct that answers BUSY for a while after the last drive. */
        private const val SEARCH_TIMEOUT_MS = 60_000L
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val RECONNECT_WINDOW_MS = 120_000L
        private const val HELLO_WAIT_MS = 3_000L
        private const val AUTO_SWITCH_DELAY_MS = 3_000L

        const val ACTION_START_SNIFFER = "dev.caraalink.service.action.START_SNIFFER"
        const val ACTION_START_ADB_PROBE = "dev.caraalink.service.action.START_ADB_PROBE"
        const val ACTION_STOP = "dev.caraalink.service.action.STOP"
        const val ACTION_START_SESSION = "dev.caraalink.service.action.START_SESSION"
        /** A session that just failed stops the service; a leftover ERROR seen by a later update must not. */
        internal fun shouldStopOnError(previous: ConnectionPhase?, snapshot: ConnectionSnapshot): Boolean =
            snapshot.phase == ConnectionPhase.ERROR && previous != ConnectionPhase.ERROR && snapshot.link != CarLink.WIRELESS

        /** A session release silenced media only when it did not hand Android Auto over to the next link. */
        internal fun sessionReleaseSilencedMedia(handsOverAndroidAuto: Boolean, silencedOnRelease: Boolean): Boolean =
            !handsOverAndroidAuto && silencedOnRelease

        /** Cable detach should start the remembered wireless car instead of stopping the service. */
        internal fun shouldAutoSwitchOnDetach(
            enabled: Boolean,
            hasRememberedCar: Boolean,
            hasPermission: Boolean,
            stopping: Boolean,
            link: CarLink?,
        ): Boolean = enabled && hasRememberedCar && hasPermission && !stopping && link == CarLink.CABLE

        /** Null keeps trying: inside the mid-drive window a failed attempt goes back to scanning. */
        internal fun afterFailedAttempt(reconnectUntil: Long, now: Long): WirelessPhase? =
            if (now < reconnectUntil) null else WirelessPhase.FAILED

        const val ACTION_START_WIRELESS = "dev.caraalink.service.action.START_WIRELESS"
        const val ACTION_START_MIRROR = "dev.caraalink.service.action.START_MIRROR"
        const val ACTION_STOP_MIRROR = "dev.caraalink.service.action.STOP_MIRROR"
        const val ACTION_MIRROR_DENIED = "dev.caraalink.service.action.MIRROR_DENIED"
        const val ACTION_START_DESKTOP = "dev.caraalink.service.action.START_DESKTOP"
        const val ACTION_STOP_DESKTOP = "dev.caraalink.service.action.STOP_DESKTOP"
        const val ACTION_START_CARAPPS = "dev.caraalink.service.action.START_CARAPPS"
        const val ACTION_STOP_CARAPPS = "dev.caraalink.service.action.STOP_CARAPPS"
        const val ACTION_OPEN_AA = "dev.caraalink.service.action.OPEN_AA"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_OPEN_AA = "open_aa"
        const val EXTRA_CAR_ADDRESS = "car_address"
        const val EXTRA_CAR_NAME = "car_name"
    }
}
