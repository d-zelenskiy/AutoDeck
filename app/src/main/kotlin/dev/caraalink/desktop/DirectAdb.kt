package dev.caraalink.desktop

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.provider.Settings
import dev.caraalink.R
import java.io.File

/**
 * Full-screen car apps without Shizuku: the app pairs with this phone's own wireless
 * debugging (ADB over Wi-Fi), then launches the same shell helper through an ADB shell.
 * The helper runs detached as the shell user, so the phone screen can stay off.
 */
object DirectAdb {

    enum class Step { IDLE, SEARCHING, WAIT_CODE, PAIRING, CONNECTING, VERIFYING, FAILED }
    data class Status(val step: Step = Step.IDLE, val reason: String? = null)

    @Volatile var status: Status = Status()
    val busy: Boolean get() = status.step != Step.IDLE && status.step != Step.FAILED

    private const val PREFS = "direct_adb"
    private const val KEY_PAIRED = "paired"
    private const val KEY_CONNECT_PORT = "connect_port"
    private const val HELPER_LOG = "/data/local/tmp/autobridge-direct-helper.log"
    private const val SHELL_PACKAGE = "com.android.shell"

    class Failure(val reason: String) : Exception(reason)

    fun keyFile(context: Context): File = File(context.noBackupFilesDir, KadbBridge.IDENTITY_FILE)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The phone accepted our ADB key at least once and the key is still on disk. */
    fun paired(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PAIRED, false) && KadbBridge.hasIdentity(keyFile(context))

    internal fun markPaired(context: Context) {
        prefs(context).edit().putBoolean(KEY_PAIRED, true).apply()
    }

    fun connectPort(context: Context): Int = prefs(context).getInt(KEY_CONNECT_PORT, 0)

    internal fun saveConnectPort(context: Context, port: Int) {
        prefs(context).edit().putInt(KEY_CONNECT_PORT, port).apply()
    }

    /** System setting for the developer-options "Wireless debugging" switch (Android 11+). */
    fun wirelessDebuggingEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun wifiAvailable(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        manager.allNetworks.any { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(false)

    fun developerSettingsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun startPairing(context: Context, pairPort: Int = 0, code: String? = null, connectPort: Int = 0) {
        if (busy) return
        context.startForegroundService(
            DirectAdbService.intent(context, DirectAdbService.ACTION_START)
                .putExtra(DirectAdbService.EXTRA_PAIR_PORT, pairPort)
                .putExtra(DirectAdbService.EXTRA_CODE, code)
                .putExtra(DirectAdbService.EXTRA_CONNECT_PORT, connectPort),
        )
    }

    fun cancel(context: Context) {
        if (!busy) return
        context.startService(DirectAdbService.intent(context, DirectAdbService.ACTION_CANCEL))
    }

    fun forget(context: Context) {
        KadbBridge.forget(keyFile(context))
        prefs(context).edit().clear().apply()
        status = Status()
    }

    // --- worker-thread operations ---

    private fun shell(
        context: Context, host: String, port: Int, command: String,
        connectTimeoutMs: Int = 3_000, socketTimeoutMs: Int = 12_000,
    ): KadbBridge.ShellResult = KadbBridge.shell(keyFile(context), host, port, command, connectTimeoutMs, socketTimeoutMs)

    private fun tryEndpoint(context: Context, host: String?, port: Int, log: (String) -> Unit): String? {
        val hosts = listOfNotNull("127.0.0.1", host?.takeIf { it.isNotBlank() && it != "127.0.0.1" }).distinct()
        var lastReason = "UNREACHABLE"
        for (h in hosts) {
            try {
                val result = shell(context, h, port, "id -u", connectTimeoutMs = 2_500, socketTimeoutMs = 6_000)
                if (result.exitCode == 0 && result.output.trim() == "2000") return h
                log("direct adb: port $port answered uid=${result.output.trim().take(20)}")
            } catch (e: KadbBridge.AdbException) {
                lastReason = e.reason
                log("direct adb: port $port ${e.reason}")
                if (e.reason == "NOT_PAIRED") break
            } catch (e: Exception) {
                lastReason = "IO"
                log("direct adb: port $port ${e.javaClass.simpleName}")
            }
        }
        lastFailReason = lastReason
        return null
    }

    @Volatile private var lastFailReason: String? = null

    /**
     * Finds the current wireless-debugging connect port: saved port first, then mDNS, and
     * verifies it by running `id -u` (must be the shell user). Blocking; worker thread only.
     */
    fun findConnectPort(context: Context, log: (String) -> Unit = {}, waitMs: Long = 8_000): Int {
        if (!paired(context)) throw Failure("NOT_PAIRED")
        if (!wirelessDebuggingEnabled(context)) throw Failure("DEBUGGING_OFF")
        val tried = mutableSetOf<Int>()
        val discovery = MdnsAdb(context)
        discovery.start()
        try {
            val saved = connectPort(context)
            if (saved in 1..65535) {
                tried += saved
                if (tryEndpoint(context, null, saved, log) != null) {
                    saveConnectPort(context, saved)
                    return saved
                }
            }
            val deadline = SystemClock.elapsedRealtime() + waitMs
            while (SystemClock.elapsedRealtime() < deadline) {
                val endpoint = discovery.connect
                if (endpoint != null && endpoint.port !in tried) {
                    tried += endpoint.port
                    if (tryEndpoint(context, endpoint.host, endpoint.port, log) != null) {
                        saveConnectPort(context, endpoint.port)
                        return endpoint.port
                    }
                }
                Thread.sleep(150)
            }
        } finally {
            discovery.close()
        }
        throw Failure(lastFailReason ?: "NO_CONNECT_PORT")
    }

    /**
     * Starts the shell helper through the phone's own adbd, detached from the ADB stream
     * (setsid + nohup) so it keeps running while AutoDeck uses it. Blocking; worker only.
     */
    fun launchHelper(context: Context, log: (String) -> Unit = {}): Boolean {
        val port = try {
            findConnectPort(context, log)
        } catch (e: Failure) {
            log("direct adb: connect failed (${e.reason})")
            return false
        } catch (e: Exception) {
            log("direct adb: connect failed (${e.javaClass.simpleName})")
            return false
        }
        val apk = context.applicationInfo.sourceDir.replace("'", "'\\''")
        val pkg = context.packageName
        val cmd = "CLASSPATH='$apk' /system/bin/setsid /system/bin/nohup /system/bin/app_process /system/bin " +
            "--nice-name=$pkg:cardisplay ${ShellMain::class.java.name} $pkg " +
            "</dev/null >$HELPER_LOG 2>&1 & echo AUTOBRIDGE_DISPATCHED"
        return try {
            val result = shell(context, "127.0.0.1", port, cmd, connectTimeoutMs = 3_000, socketTimeoutMs = 12_000)
            val ok = result.exitCode == 0 && result.output.contains("AUTOBRIDGE_DISPATCHED")
            log("direct adb: helper launch ${if (ok) "dispatched" else "not confirmed"} (exit ${result.exitCode})")
            if (ok) {
                markPaired(context)
            } else {
                readHelperLog(context, port, log)
            }
            ok
        } catch (e: KadbBridge.AdbException) {
            log("direct adb: helper launch failed (${e.reason})")
            false
        } catch (e: Exception) {
            log("direct adb: helper launch failed (${e.javaClass.simpleName})")
            false
        }
    }

    /** True when the phone is paired and wireless debugging is on, so shell commands can be sent. */
    fun canRunShell(context: Context): Boolean = paired(context) && wirelessDebuggingEnabled(context)

    /** Runs one command through the phone's own wireless-debugging adbd. Blocking; worker thread only. */
    fun runShellCommand(
        context: Context,
        command: String,
        log: (String) -> Unit = {},
        socketTimeoutMs: Int = 20_000,
    ): KadbBridge.ShellResult? {
        if (!canRunShell(context)) {
            log("direct adb: shell unavailable (not paired or wireless debugging off)")
            return null
        }
        return try {
            val port = findConnectPort(context, log)
            val result = shell(context, "127.0.0.1", port, command, connectTimeoutMs = 3_000, socketTimeoutMs = socketTimeoutMs)
            log("direct adb: shell exit=${result.exitCode} out=${result.output.length} err=${result.errorOutput.take(120)}")
            result
        } catch (e: Failure) {
            log("direct adb: shell failed (${e.reason})")
            null
        } catch (e: KadbBridge.AdbException) {
            log("direct adb: shell failed (${e.reason})")
            null
        } catch (e: Exception) {
            log("direct adb: shell failed (${e.javaClass.simpleName})")
            null
        }
    }

    /** Localised one-line reason for a failure code from the bridge or service. */
    fun reasonText(context: Context, reason: String?): String {
        val res = when (reason) {
            "NO_WIFI" -> R.string.desktop_adb_err_no_wifi
            "DEBUGGING_OFF" -> R.string.desktop_adb_err_debugging_off
            "INVALID_PORT" -> R.string.desktop_adb_err_invalid_port
            "INVALID_CODE" -> R.string.desktop_adb_err_invalid_code
            "NO_PAIRING_PORT" -> R.string.desktop_adb_err_no_pairing_port
            "NO_CONNECT_PORT" -> R.string.desktop_adb_err_no_connect_port
            "REFUSED" -> R.string.desktop_adb_err_refused
            "TIMEOUT" -> R.string.desktop_adb_err_timeout
            "UNREACHABLE" -> R.string.desktop_adb_err_unreachable
            "PAIR_REJECTED" -> R.string.desktop_adb_err_pair_rejected
            "NOT_PAIRED" -> R.string.desktop_adb_err_not_paired
            "TLS" -> R.string.desktop_adb_err_tls
            "CLOSED" -> R.string.desktop_adb_err_closed
            "IDENTITY" -> R.string.desktop_adb_err_identity
            "SHELL" -> R.string.desktop_adb_err_shell
            "IO" -> R.string.desktop_adb_err_io
            else -> R.string.desktop_adb_err_internal
        }
        return context.getString(res)
    }

    /** Helper's own stderr/stdout, kept in a shell-owned log file for diagnostics. */
    fun readHelperLog(context: Context, port: Int = connectPort(context), log: (String) -> Unit = {}) {
        if (port !in 1..65535) return
        try {
            val result = shell(
                context, "127.0.0.1", port,
                "tail -c 4000 $HELPER_LOG 2>/dev/null",
                connectTimeoutMs = 2_500, socketTimeoutMs = 6_000,
            )
            val text = (result.output + result.errorOutput).trim()
            if (text.isNotEmpty()) log("direct helper log:\n$text")
        } catch (_: Exception) {
        }
    }
}
