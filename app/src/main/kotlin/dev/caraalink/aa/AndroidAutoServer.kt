package dev.caraalink.aa

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.ActivityManager
import android.content.Context
import android.os.Process
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import dev.caraalink.R
import dev.caraalink.desktop.DirectAdb
import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.link.CarSession
import dev.caraalink.video.CarScreen
import java.util.concurrent.atomic.AtomicBoolean

/** Android Auto's developer head unit server: detection, opening its settings, and the "needs a tap" notification. */
object AndroidAutoServer {
    const val PORT = 5277
    private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
    private const val SETTINGS_COMPONENT = "$ANDROID_AUTO_PACKAGE/.companion.settings.DefaultSettingsActivity"
    private const val UI_DUMP = "/data/local/tmp/autobridge-aa-ui.xml"
    private const val CHANNEL_ID = "aa_needs_tap"
    private const val NOTIFICATION_ID = 3
    private const val PREFS = "aa_server_state"
    private const val KEY_SUSPECT = "suspect"

    private val main: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val restarting = AtomicBoolean(false)

    fun isRunning(): Boolean = CarSession.isListening(PORT)

    /** True until this head-unit server has been proven healthy in this install/session. */
    fun isServerSuspect(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_SUSPECT, true)

    fun markServerSuspect(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SUSPECT, true).apply()
    }

    fun clearServerSuspect(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SUSPECT, false).apply()
    }

    /** Only a waiting car reopens Android Auto by itself; Closed waits for the driver. */
    fun shouldAutoOpen(screen: CarScreen, serverRunning: Boolean): Boolean =
        serverRunning && (screen == CarScreen.WAITING || screen == CarScreen.NOT_RESPONDING)

    /** Android Auto's settings deep link first, then its settings activity, launcher, and app info. */
    fun settingsIntent(context: Context): Intent? = listOfNotNull(
        Intent("com.google.android.projection.gearhead.SETTINGS").setPackage(ANDROID_AUTO_PACKAGE),
        Intent().setClassName(
            ANDROID_AUTO_PACKAGE,
            "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity",
        ),
        context.packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$ANDROID_AUTO_PACKAGE")),
    ).firstOrNull { it.resolveActivity(context.packageManager) != null }
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openSettings(context: Context): Boolean {
        val intent = settingsIntent(context) ?: return false
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /** True when the Wi-Fi ADB shell helper can restart Android Auto without showing the settings menu. */
    fun canAutoRestart(context: Context): Boolean = DirectAdb.canRunShell(context)

    /** True when Android Auto has a launcher activity we can start directly. */
    fun canLaunchApp(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE) != null

    /**
     * Home / setup button: try bringing the server up automatically (direct app launch, then
     * Wi-Fi ADB shell when available); if that fails, open AA settings for a manual tap.
     */
    fun startServerOrOpenSettings(context: Context) {
        Toast.makeText(context, R.string.aa_restarting, Toast.LENGTH_SHORT).show()
        val app = context.applicationContext
        Thread({
            val logger = DiagnosticLogger(app, "aa-server")
            val ok = restartBlocking(app) { logger.log("restart: $it") }
            if (!ok) main.post { openSettings(context) }
        }, "AA-server-restart-ui").start()
    }

    /**
     * Starts Android Auto's own app so its developer head-unit server comes up. Tries the
     * Wi-Fi ADB shell when available; otherwise starts the activity directly from the app
     * process (works while AutoDeck is in the foreground, e.g. on USB attach).
     */
    fun launchAppAndWait(
        context: Context,
        log: (String) -> Unit = {},
        timeoutMs: Long = 6_000,
        onUiShown: () -> Unit = {},
    ): Boolean {
        if (isRunning()) return true
        val launched = if (DirectAdb.canRunShell(context)) {
            val r = DirectAdb.runShellCommand(
                context,
                "monkey -p $ANDROID_AUTO_PACKAGE -c android.intent.category.LAUNCHER 1",
                log,
                socketTimeoutMs = 8_000,
            )
            val ok = r != null && r.exitCode == 0
            if (ok) onUiShown()
            ok
        } else {
            launchAppDirectly(context, log)
        }
        if (!launched) return false
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isRunning()) {
                log("head unit server is up after launching Android Auto")
                clearServerSuspect(context)
                return true
            }
            Thread.sleep(200)
        }
        log("Android Auto launched but port $PORT is still not listening")
        return false
    }

    private fun appInForeground(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        val mine = am.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() } ?: return false
        return mine.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun launchAppDirectly(context: Context, log: (String) -> Unit): Boolean {
        if (!appInForeground(context)) {
            log("direct AA launch skipped: AutoDeck is not in the foreground (Android blocks background activity starts)")
            return false
        }
        val intent = (context.packageManager.getLaunchIntentForPackage(ANDROID_AUTO_PACKAGE) ?: run {
            log("Android Auto launch intent not found")
            return false
        }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent) }.isSuccess
        log("direct AA launch: ${if (ok) "started" else "failed"}")
        return ok
    }

    /**
     * Force-stops the current Android Auto process and starts its developer head-unit server again
     * by tapping the same ⋮ → Start head unit server menu item in AA settings. Requires the
     * AutoDeck Wi-Fi ADB shell (the phone's own wireless debugging) and an unlocked screen.
     * Blocking; call from a worker thread. Returns true once port 5277 is listening again.
     */
    fun restartBlocking(
        context: Context,
        onUiShown: () -> Unit = {},
        log: (String) -> Unit = {},
    ): Boolean {
        if (!restarting.compareAndSet(false, true)) {
            log("restart already in progress -- waiting for it")
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (restarting.get() && SystemClock.elapsedRealtime() < deadline) Thread.sleep(150)
            val ok = isRunning()
            log("other restart finished; server up=$ok")
            return ok
        }
        try {
            val shell = DirectAdb.canRunShell(context)
            if (!shell) {
                log("shell unavailable (paired=${DirectAdb.paired(context)}, wirelessDebugging=${DirectAdb.wirelessDebuggingEnabled(context)})")
            }
            if (isRunning()) {
                // Listening but possibly wedged: only the force-stop/settings path can restart it.
                log("server is listening but needs a restart")
                if (!shell) {
                    log("cannot force-restart a running AA server without ADB shell")
                    return false
                }
            } else {
                // Fast path: simply launching Android Auto usually brings its head-unit server up;
                // only fall back to the settings-menu automation when that did not work.
                log("trying direct Android Auto launch (shell=$shell)")
                if (launchAppAndWait(context, log, timeoutMs = 6_000, onUiShown = onUiShown)) return true
                if (!shell) {
                    log("Android Auto server did not come up without ADB shell")
                    return false
                }
            }
            onUiShown()
            val first = dumpAfter(context, log,
                "input keyevent 224; wm dismiss-keyguard; " +
                    "am force-stop $ANDROID_AUTO_PACKAGE; sleep 0.6; " +
                    "am start -n $SETTINGS_COMPONENT >/dev/null 2>&1; sleep 1.8")
            if (first == null) return false
            val menu = findOverflowButton(first)
            if (menu == null) {
                log("Android Auto settings overflow button not found (screen locked or UI changed)")
                return false
            }
            log("opening AA settings menu at ${menu.cx},${menu.cy}")
            val menuDump = dumpAfter(context, log,
                "input tap ${menu.cx} ${menu.cy}; sleep 0.7")
            if (menuDump == null) return false
            val item = findServerToggle(menuDump)
            if (item == null) {
                log("Start head unit server menu item not found")
                return false
            }
            log("tapping '${item.text}' at ${item.cx},${item.cy}")
            DirectAdb.runShellCommand(context, "input tap ${item.cx} ${item.cy}; sleep 0.8", log)
            val deadline = SystemClock.elapsedRealtime() + 6_000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (isRunning()) {
                    log("head unit server is up")
                    clearServerSuspect(context)
                    return true
                }
                Thread.sleep(200)
            }
            log("server did not start after tapping the menu item")
            return false
        } catch (e: Exception) {
            log("restart failed: ${e.javaClass.simpleName}: ${e.message}")
            return false
        } finally {
            restarting.set(false)
        }
    }

    private fun dumpAfter(context: Context, log: (String) -> Unit, prefix: String): String? {
        val command = "$prefix; uiautomator dump $UI_DUMP >/dev/null 2>&1; cat $UI_DUMP"
        repeat(2) { attempt ->
            val result = DirectAdb.runShellCommand(context, command, log, socketTimeoutMs = 25_000)
            if (result != null && result.output.contains("<hierarchy")) return result.output
            if (attempt == 0) Thread.sleep(400)
        }
        log("uiautomator dump failed")
        return null
    }

    private data class UiNode(
        val text: String,
        val desc: String,
        val resourceId: String,
        val className: String,
        val clickable: Boolean,
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
    ) {
        val cx: Int get() = (x1 + x2) / 2
        val cy: Int get() = (y1 + y2) / 2
    }

    private fun parseUiNodes(xml: String): List<UiNode> {
        val attr = Regex("([A-Za-z0-9_:-]+)=\"([^\"]*)\"")
        val bounds = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")
        val nodes = ArrayList<UiNode>()
        for (match in Regex("<node\\b[^>]*>").findAll(xml)) {
            val tag = match.value
            val values = attr.findAll(tag).associate { it.groupValues[1] to it.groupValues[2] }
            val box = bounds.find(values["bounds"].orEmpty()) ?: continue
            val (x1, y1, x2, y2) = box.destructured
            nodes += UiNode(
                text = unescapeXml(values["text"].orEmpty()),
                desc = unescapeXml(values["content-desc"].orEmpty()),
                resourceId = values["resource-id"].orEmpty(),
                className = values["class"].orEmpty(),
                clickable = values["clickable"] == "true",
                x1 = x1.toInt(), y1 = y1.toInt(), x2 = x2.toInt(), y2 = y2.toInt(),
            )
        }
        return nodes
    }

    private fun unescapeXml(value: String): String = value
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

    private fun findOverflowButton(xml: String): UiNode? {
        val nodes = parseUiNodes(xml)
        val screenWidth = nodes.maxOfOrNull { it.x2 } ?: return null
        val descriptions = setOf(
            "Еще", "Ещё", "More options", "Дополнительно", "更多", "المزيد", "Plus d'options", "Weitere Optionen",
        )
        val byDesc = nodes.firstOrNull { it.clickable && it.desc in descriptions }
        if (byDesc != null) return byDesc
        return nodes.filter {
            it.clickable && it.className.contains("ImageView") &&
                it.y1 < 500 && it.x1 > screenWidth / 2
        }.minByOrNull { it.y1 }
    }

    private fun findServerToggle(xml: String): UiNode? {
        val nodes = parseUiNodes(xml)
        val titles = nodes.filter {
            it.resourceId.endsWith(":id/title") && it.text.isNotBlank()
        }.sortedBy { it.y1 }
        if (titles.isEmpty() || titles.size > 8) return null
        val start = titles.firstOrNull { node ->
            val text = node.text.lowercase()
            val mentionsServer = text.contains("head unit server") || text.contains("сервер") || text.contains("خادم")
            val starts = text.startsWith("start") || text.startsWith("вкл") || text.startsWith("включ") ||
                text.startsWith("запуст") || text.contains("启动") || text.contains("ابدأ")
            val stops = text.startsWith("stop") || text.startsWith("останов") || text.contains("关闭") ||
                text.contains("إيقاف")
            mentionsServer && starts && !stops
        }
        if (start != null) return start
        // Language-independent fallback: the AA overflow menu always has Help, Developer settings,
        // the head-unit-server toggle, then Exit developer mode. We only trust it when the popup
        // actually contains the developer-settings entry.
        val hasDeveloper = titles.any {
            val t = it.text.lowercase()
            t.contains("разработчик") || t.contains("developer") || t.contains("开发") || t.contains("مطور")
        }
        return if (hasDeveloper && titles.size >= 3) titles[2] else null
    }

    fun notifyNeedsTap(context: Context, notResponding: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        val open = settingsIntent(context)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val title = if (notResponding) R.string.notif_not_responding_title else R.string.notif_needs_tap_title
        val text = if (notResponding) R.string.notif_not_responding_text else R.string.notif_needs_tap_text
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle(context.getString(title))
            .setContentText(context.getString(text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(text)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .apply {
                if (open != null) {
                    setContentIntent(open)
                    addAction(0, context.getString(R.string.notif_open_aa), open)
                }
            }
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    fun cancelNeedsTap(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
