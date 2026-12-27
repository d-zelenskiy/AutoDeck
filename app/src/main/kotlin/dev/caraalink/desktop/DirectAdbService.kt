package dev.caraalink.desktop

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.caraalink.MainActivity
import dev.caraalink.R
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Pairs AutoDeck with this phone's own wireless debugging and saves the connect port.
 * The 6-digit pairing code is typed into a notification reply field, so the user never
 * leaves the system "Pair device with pairing code" dialog (leaving it closes the dialog).
 */
class DirectAdbService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val codes = LinkedBlockingQueue<String>()
    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    private var discovery: MdnsAdb? = null
    private lateinit var manager: NotificationManager

    private class Cancelled : Exception()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, getString(R.string.desktop_adb_notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_CODE, getString(R.string.desktop_adb_notif_channel), NotificationManager.IMPORTANCE_HIGH),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID_PROGRESS, progressNotification(getString(R.string.desktop_adb_step_searching)), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        when (intent?.action) {
            ACTION_START -> if (worker?.isAlive != true) {
                cancelled = false
                codes.clear()
                val pairPort = intent.getIntExtra(EXTRA_PAIR_PORT, 0)
                val code = intent.getStringExtra(EXTRA_CODE)?.trim()?.takeIf { it.isNotEmpty() }
                val connectPort = intent.getIntExtra(EXTRA_CONNECT_PORT, 0)
                worker = Thread({ run(pairPort, code, connectPort) }, "direct-adb-pairing").also { it.start() }
            }
            ACTION_CODE -> {
                val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString().orEmpty().trim()
                manager.notify(ID_CODE, codeReceivedNotification())
                if (worker?.isAlive == true) codes.offer(typed) else { manager.cancel(ID_CODE); stopSelf() }
            }
            ACTION_CANCEL -> {
                cancelled = true
                codes.offer("")
                if (worker?.isAlive != true) stopSelf()
            }
            else -> if (worker?.isAlive != true) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelled = true
        codes.offer("")
        stopDiscovery()
        manager.cancel(ID_CODE)
        if (DirectAdb.status.step != DirectAdb.Step.IDLE) DirectAdb.status = DirectAdb.Status()
        super.onDestroy()
    }

    private fun run(manualPairPort: Int, manualCode: String?, manualConnectPort: Int) {
        try {
            if (!DirectAdb.wirelessDebuggingEnabled(this)) throw DirectAdb.Failure("DEBUGGING_OFF")
            if (!DirectAdb.wifiAvailable(this)) throw DirectAdb.Failure("NO_WIFI")
            startDiscovery()
            if (manualPairPort > 0 && manualCode != null) {
                if (!isValidPort(manualPairPort)) throw DirectAdb.Failure("INVALID_PORT")
                if (!isValidCode(manualCode)) throw DirectAdb.Failure("INVALID_CODE")
                step(DirectAdb.Step.PAIRING, R.string.desktop_adb_step_pairing)
                pairAt(MdnsAdb.Endpoint(null, manualPairPort), manualCode)
                DirectAdb.markPaired(this)
            } else {
                pairFromNotification()
            }
            findAndSaveConnectPort(manualConnectPort)
            DirectAdb.status = DirectAdb.Status()
            postDone()
        } catch (e: Cancelled) {
            DirectAdb.status = DirectAdb.Status()
        } catch (e: DirectAdb.Failure) {
            fail(e.reason)
        } catch (e: KadbBridge.AdbException) {
            fail(e.reason)
        } catch (e: Exception) {
            fail("INTERNAL")
        } finally {
            finishWork()
        }
    }

    private fun pairFromNotification() {
        val deadline = SystemClock.elapsedRealtime() + CODE_WAIT_MS
        step(DirectAdb.Step.SEARCHING, R.string.desktop_adb_step_searching)
        var lastError: String? = null
        while (true) {
            step(DirectAdb.Step.WAIT_CODE, R.string.desktop_adb_step_wait_code)
            showCodeNotification(lastError)
            val left = deadline - SystemClock.elapsedRealtime()
            val code = (if (left > 0) codes.poll(left, TimeUnit.MILLISECONDS) else null)
                ?: throw DirectAdb.Failure("TIMEOUT")
            if (cancelled || code.isEmpty()) throw Cancelled()
            if (!isValidCode(code)) {
                lastError = "INVALID_CODE"
                continue
            }
            step(DirectAdb.Step.PAIRING, R.string.desktop_adb_step_pairing)
            val endpoint = waitFor(PAIRING_WAIT_MS) { discovery?.pairing }
            if (endpoint == null) {
                lastError = "NO_PAIRING_PORT"
                continue
            }
            try {
                pairAt(endpoint, code)
                DirectAdb.markPaired(this)
                manager.cancel(ID_CODE)
                return
            } catch (e: KadbBridge.AdbException) {
                if (e.reason in ASK_AGAIN) {
                    lastError = e.reason
                    continue
                }
                throw e
            }
        }
    }

    private fun pairAt(endpoint: MdnsAdb.Endpoint, code: String) {
        val hosts = listOfNotNull("127.0.0.1", endpoint.host?.takeIf { it.isNotBlank() && it != "127.0.0.1" }).distinct()
        var last: KadbBridge.AdbException? = null
        for (host in hosts) {
            if (cancelled) throw Cancelled()
            try {
                KadbBridge.pair(DirectAdb.keyFile(this), host, endpoint.port, code)
                return
            } catch (e: KadbBridge.AdbException) {
                last = e
                if (e.reason == "REFUSED" || e.reason == "TIMEOUT" || e.reason == "UNREACHABLE") continue
                throw e
            }
        }
        throw last ?: DirectAdb.Failure("UNREACHABLE")
    }

    private fun findAndSaveConnectPort(manualConnectPort: Int) {
        step(DirectAdb.Step.CONNECTING, R.string.desktop_adb_step_connecting)
        val saved = DirectAdb.connectPort(this)
        val deadline = SystemClock.elapsedRealtime() + CONNECT_WAIT_MS
        var lastReason = "NO_CONNECT_PORT"
        while (true) {
            val endpoint = discovery?.connect
            val ports = linkedSetOf<Int>()
            if (manualConnectPort in 1..65535) ports += manualConnectPort
            if (endpoint != null) ports += endpoint.port
            if (saved in 1..65535) ports += saved
            for (port in ports) {
                if (cancelled) throw Cancelled()
                val host = if (endpoint?.port == port) endpoint.host else null
                val hosts = listOfNotNull("127.0.0.1", host?.takeIf { it.isNotBlank() && it != "127.0.0.1" }).distinct()
                for (h in hosts) {
                    try {
                        val result = KadbBridge.shell(
                            DirectAdb.keyFile(this), h, port, "id -u", 2_500, 6_000,
                        )
                        if (result.exitCode == 0 && result.output.trim() == "2000") {
                            DirectAdb.saveConnectPort(this, port)
                            step(DirectAdb.Step.VERIFYING, R.string.desktop_adb_step_verifying)
                            return
                        }
                        lastReason = "SHELL"
                    } catch (e: KadbBridge.AdbException) {
                        lastReason = e.reason
                        if (e.reason == "NOT_PAIRED") break
                    }
                }
            }
            if (SystemClock.elapsedRealtime() >= deadline) throw DirectAdb.Failure(lastReason)
            Thread.sleep(300)
        }
    }

    private fun <T : Any> waitFor(timeoutMs: Long, value: () -> T?): T? {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            value()?.let { return it }
            if (cancelled) throw Cancelled()
            if (SystemClock.elapsedRealtime() >= until) return null
            Thread.sleep(200)
        }
    }

    private fun isValidPort(port: Int) = port in 1..65535

    private fun isValidCode(code: String) = code.length == 6 && code.all { it in '0'..'9' }

    private fun startDiscovery() {
        main.post {
            if (discovery == null) discovery = MdnsAdb(this).also { it.start() }
        }
    }

    private fun stopDiscovery() {
        main.post {
            discovery?.close()
            discovery = null
        }
    }

    private fun step(step: DirectAdb.Step, textRes: Int) {
        DirectAdb.status = DirectAdb.Status(step)
        manager.notify(ID_PROGRESS, progressNotification(getString(textRes)))
    }

    private fun fail(reason: String) {
        DirectAdb.status = DirectAdb.Status(DirectAdb.Step.FAILED, reason)
        val text = getString(R.string.desktop_adb_notif_failed, DirectAdb.reasonText(this, reason))
        manager.notify(ID_RESULT, resultNotification(getString(R.string.desktop_adb_notif_progress), text))
    }

    private fun postDone() {
        manager.cancel(ID_CODE)
        val text = getString(R.string.desktop_adb_notif_done)
        manager.notify(ID_RESULT, resultNotification(getString(R.string.desktop_adb_notif_progress), text))
    }

    private fun finishWork() {
        stopDiscovery()
        manager.cancel(ID_CODE)
        main.post {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    // --- notifications ---

    private fun progressNotification(text: String): android.app.Notification {
        val cancel = servicePending(ACTION_CANCEL, 1, mutable = false)
        val open = PendingIntent.getActivity(
            this, 2, DirectAdb.developerSettingsIntent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.desktop_adb_notif_progress))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(NotificationCompat.Action.Builder(
                R.drawable.ic_stat_bridge,
                getString(R.string.desktop_adb_notif_cancel),
                cancel,
            ).build())
            .build()
    }

    private fun showCodeNotification(error: String?) {
        val input = RemoteInput.Builder(KEY_CODE)
            .setLabel(getString(R.string.desktop_adb_notif_code_label))
            .build()
        val reply = servicePending(ACTION_CODE, 2, mutable = true)
        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_bridge, getString(R.string.desktop_adb_notif_reply), reply,
        ).addRemoteInput(input).build()
        val open = PendingIntent.getActivity(
            this, 3, DirectAdb.developerSettingsIntent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (error == null) getString(R.string.desktop_adb_notif_code_text)
        else getString(R.string.desktop_adb_notif_code_error, DirectAdb.reasonText(this, error))
        val notification = NotificationCompat.Builder(this, CHANNEL_CODE)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.desktop_adb_notif_code_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(replyAction)
            .build()
        manager.notify(ID_CODE, notification)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID_PROGRESS, progressNotification(getString(R.string.desktop_adb_step_wait_code)), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    /** Clears the reply field's "sending" spinner before the real result (or a retry) arrives. */
    private fun codeReceivedNotification(): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 3, DirectAdb.developerSettingsIntent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_CODE)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(getString(R.string.desktop_adb_notif_code_title))
            .setContentText(getString(R.string.desktop_adb_step_pairing))
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun resultNotification(title: String, text: String): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 4, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    private fun servicePending(action: String, code: Int, mutable: Boolean): PendingIntent {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getService(this, code, intent(this, action), flags)
    }

    companion object {
        const val ACTION_START = "dev.caraalink.direct_adb.START"
        const val ACTION_CODE = "dev.caraalink.direct_adb.CODE"
        const val ACTION_CANCEL = "dev.caraalink.direct_adb.CANCEL"
        const val EXTRA_PAIR_PORT = "pair_port"
        const val EXTRA_CODE = "code"
        const val EXTRA_CONNECT_PORT = "connect_port"
        private const val KEY_CODE = "pairing_code"
        private const val CHANNEL_PROGRESS = "direct_adb_progress"
        private const val CHANNEL_CODE = "direct_adb_code"
        private const val ID_PROGRESS = 51
        private const val ID_CODE = 52
        private const val ID_RESULT = 53
        private const val CODE_WAIT_MS = 5 * 60_000L
        private const val PAIRING_WAIT_MS = 10_000L
        private const val CONNECT_WAIT_MS = 15_000L
        private val ASK_AGAIN = setOf("PAIR_REJECTED", "INVALID_CODE", "NO_PAIRING_PORT")

        fun intent(context: Context, action: String): Intent =
            Intent(context, DirectAdbService::class.java).setAction(action)
    }
}
