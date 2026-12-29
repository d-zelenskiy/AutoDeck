package dev.caraalink

import android.content.Intent
import android.graphics.Color
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.caraalink.aa.AaSessionProbe
import dev.caraalink.aa.AaTlsReceiver
import dev.caraalink.aa.AaVersionProbe
import dev.caraalink.service.UsbLinkForegroundService
import dev.caraalink.usb.UsbAccessoryConnection
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.AboutScreen
import dev.caraalink.ui.AutoPermissionPrompt
import dev.caraalink.ui.DiagnosticsScreen
import dev.caraalink.ui.HelpScreen
import dev.caraalink.ui.HomeScreen
import dev.caraalink.ui.NearbyCarsScreen
import dev.caraalink.ui.SettingsScreen
import dev.caraalink.ui.SetupScreen
import dev.caraalink.ui.UpdateAvailableDialog
import dev.caraalink.ui.isCarConnected
import dev.caraalink.ui.theme.AaBridgeTheme
import dev.caraalink.updates.UpdateChecker
import kotlinx.coroutines.launch

enum class Screen { SETUP, HOME, SETTINGS, HELP, ABOUT, DIAGNOSTICS, NEARBY }

/** The phone app: one Compose activity; also where Android sends the car's USB attach. */
class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val AUTO_UPDATE_CHECK_INTERVAL_MS = 30_000L
        const val EXTRA_REQUEST_PERMISSIONS = "request_permissions"
        @Volatile private var startupServerChecked = false
        @Volatile private var lastUpdateCheckAt = 0L
    }

    /** Newer release found by the automatic check on app open. */
    private val pendingUpdate = mutableStateOf<UpdateChecker.Release?>(null)
    private val permissionRequestNonce = mutableIntStateOf(0)
    private var skipNextUpdateCheckForAttach = false
    /** USB accessory from an attach intent waiting for the activity to be RESUMED. */
    private var pendingAttachAccessory: UsbAccessory? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge stays enabled; AaBridgeTheme toggles system bar icon contrast with the active palette.
        val dark = AppSettings.carLauncherDark(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            },
        )
        Log.i(TAG, "onCreate: launch intent action=${intent?.action} extras=${intent?.extras}")
        dev.caraalink.diagnostics.CrashMarker.consumeLastCrash(this)?.let { summary ->
            Toast.makeText(this, getString(R.string.toast_restarted_after_crash, summary), Toast.LENGTH_LONG).show()
        }
        maybeAutoStartOnAttach(intent)
        maybeStartAaTls(intent)
        if (maybeStartCarAppsPreview(intent)) return
        skipNextUpdateCheckForAttach = intent?.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED
        val firstScreen = if (AppSettings.setupComplete(this)) Screen.HOME else Screen.SETUP
        setContent {
            AaBridgeTheme {
                AutoPermissionPrompt(requestNonce = permissionRequestNonce.intValue) {
                var screen by rememberSaveable { mutableStateOf(firstScreen) }
                var fromSettings by rememberSaveable { mutableStateOf(false) }
                var fromSetup by rememberSaveable { mutableStateOf(false) }
                var nearbyFrom by rememberSaveable { mutableStateOf(Screen.HOME) }
                val back = {
                    screen = when {
                        screen == Screen.NEARBY -> nearbyFrom
                        fromSettings && (screen == Screen.HELP || screen == Screen.ABOUT || screen == Screen.DIAGNOSTICS) -> Screen.SETTINGS
                        screen == Screen.SETTINGS && (!AppSettings.setupComplete(this) || fromSetup) -> Screen.SETUP
                        else -> Screen.HOME
                    }
                    if (screen == Screen.HOME) { fromSettings = false; fromSetup = false }
                    if (screen == Screen.SETUP) fromSetup = false
                }
                val openNearby = { from: Screen -> nearbyFrom = from; screen = Screen.NEARBY }
                BackHandler(enabled = screen != Screen.HOME && screen != Screen.SETUP) { back() }
                when (screen) {
                    Screen.SETUP -> SetupScreen(
                        onDone = { fromSetup = false; screen = Screen.HOME },
                        onOpenSettings = { fromSetup = true; screen = Screen.SETTINGS },
                    )
                    Screen.HOME -> HomeScreen(
                        onOpenSettings = { fromSettings = false; fromSetup = false; screen = Screen.SETTINGS },
                        onOpenNearby = { openNearby(Screen.HOME) },
                    )
                    Screen.SETTINGS -> SettingsScreen(
                        onBack = back,
                        onHelp = { fromSettings = true; screen = Screen.HELP },
                        onAbout = { fromSettings = true; screen = Screen.ABOUT },
                        onDiagnostics = { fromSettings = true; screen = Screen.DIAGNOSTICS },
                    )
                    Screen.HELP -> HelpScreen(onBack = back, onRunSetup = { fromSettings = false; screen = Screen.SETUP })
                    Screen.ABOUT -> AboutScreen(onBack = back)
                    Screen.DIAGNOSTICS -> DiagnosticsScreen(onBack = back)
                    Screen.NEARBY -> NearbyCarsScreen(onBack = back, onConnecting = { screen = Screen.HOME })
                }
                }
                pendingUpdate.value?.let { release ->
                    UpdateAvailableDialog(release, onDismiss = {
                        AppSettings.setDismissedUpdateTag(this@MainActivity, release.tag)
                        pendingUpdate.value = null
                    })
                }
            }
        }
    }

    /**
     * Debug-build-only headless entry point for the AA TLS receiver, so it can
     * be driven over adb rather than by tapping Developer Tools:
     *
     *   adb shell am start -n dev.dzelenskiy.autodeck/dev.caraalink.MainActivity --es aa_tls start \
     *       [--es aa_mode dial|listen] [--es aa_role server|client|auto] \
     *       [--ei aa_port 5277] [--es aa_host 127.0.0.1]
     *
     *   adb shell am start -n dev.dzelenskiy.autodeck/dev.caraalink.MainActivity --es aa_tls stop
     *
     * Refuses to do anything outside a debuggable build, so a release APK
     * can't be poked into opening a listener from the shell.
     */
    private fun maybeStartAaTls(intent: Intent?) {
        val probe = intent?.getStringExtra("aa_probe")
        if (probe != null) {
            if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                when (probe) {
                    "stop" -> { AaVersionProbe.active?.stop(); AaSessionProbe.active?.stop() }
                    "session" -> if (AaSessionProbe.active == null) {
                        val cfg = AaSessionProbe.Config(
                            versionMajor = intent.getIntExtra("aa_vmajor", -1).takeIf { it >= 0 },
                            versionMinor = intent.getIntExtra("aa_vminor", -1).takeIf { it >= 0 },
                        )
                        AaSessionProbe(this, cfg).start()
                    }
                    else -> if (AaVersionProbe.active == null) AaVersionProbe(this).start()
                }
            }
            return
        }

        val op = intent?.getStringExtra("aa_tls") ?: return
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) {
            Log.w(TAG, "aa_tls='$op' ignored: not a debuggable build")
            return
        }

        if (op == "stop") {
            Log.i(TAG, "aa_tls: stopping receiver")
            AaTlsReceiver.active?.stop()
            Toast.makeText(this, "AA TLS receiver stopped", Toast.LENGTH_SHORT).show()
            return
        }

        if (AaTlsReceiver.active != null) {
            Log.w(TAG, "aa_tls: receiver already running, ignoring '$op'")
            Toast.makeText(this, "AA TLS receiver already running", Toast.LENGTH_SHORT).show()
            return
        }

        val mode = when (intent.getStringExtra("aa_mode")?.lowercase()) {
            "listen" -> AaTlsReceiver.Mode.LISTEN
            else -> AaTlsReceiver.Mode.DIAL
        }
        val role = when (intent.getStringExtra("aa_role")?.lowercase()) {
            "server" -> AaTlsReceiver.TlsRole.SERVER
            "client" -> AaTlsReceiver.TlsRole.CLIENT
            else -> AaTlsReceiver.TlsRole.AUTO
        }
        val config = AaTlsReceiver.Config(
            mode = mode,
            host = intent.getStringExtra("aa_host") ?: "127.0.0.1",
            port = intent.getIntExtra("aa_port", 5277),
            tlsRole = role,
        )
        Log.i(TAG, "aa_tls: starting receiver $config")
        AaTlsReceiver(this, config).start()
        Toast.makeText(this, "AA TLS receiver: ${mode.name}/${role.name}", Toast.LENGTH_SHORT).show()
    }

    /** Debug-build-only shortcut to the on-phone Car Apps preview: --ez car_apps_preview true */
    private fun maybeStartCarAppsPreview(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra("car_apps_preview", false) != true) return false
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false
        startActivity(Intent(this, dev.caraalink.carapp.CarAppsPreviewActivity::class.java))
        // The preview replaces this task's root so Back from it closes the task instead of
        // returning to MainActivity. DeveloperTools' own launch keeps its back stack.
        finish()
        return true
    }

    private fun maybeAutoStartOnAttach(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return
        @Suppress("DEPRECATION")
        val accessory = intent.getParcelableExtra<UsbAccessory>(UsbManager.EXTRA_ACCESSORY) ?: return
        Log.i(TAG, "maybeAutoStartOnAttach: attach intent received, pending start when resumed")
        pendingAttachAccessory = accessory
        startPendingAttachIfResumed()
    }

    /**
     * Starts the car session for a pending USB attach intent only while RESUMED: Android 12+
     * forbids startForegroundService() from the background (e.g. onNewIntent while paused).
     */
    private fun startPendingAttachIfResumed() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val accessory = pendingAttachAccessory ?: return
        pendingAttachAccessory = null
        Log.i(TAG, "startPendingAttachIfResumed: starting car session")
        val serviceIntent = Intent(this, UsbLinkForegroundService::class.java)
            .setAction(UsbLinkForegroundService.ACTION_START_SESSION)
            .putExtra(UsbManager.EXTRA_ACCESSORY, accessory)
        try {
            startForegroundService(serviceIntent)
        } catch (e: IllegalStateException) {
            // Includes ForegroundServiceStartNotAllowedException without referencing it (API 31+ class).
            pendingAttachAccessory = accessory
            Log.w(TAG, "startPendingAttachIfResumed: startForegroundService not allowed yet, deferring", e)
        }
    }

    override fun onResume() {
        super.onResume()
        startPendingAttachIfResumed()
    }

    // When the app is already running, picking it in the USB chooser delivers
    // the attach intent here instead of onCreate.
    override fun onStart() {
        super.onStart()
        if (!startupServerChecked) {
            startupServerChecked = true
            checkAaServerOnLaunch()
        }
        maybeCheckForUpdate()
        // Opening the app connects to the remembered car; the cable and a running attempt both win.
        // Without Nearby devices the scan can only fail; Home's Connect without a cable asks for it instead.
        val canScan = checkSelfPermission(dev.caraalink.ui.NEARBY_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        // A physically attached head unit always wins over an automatic Wi-Fi attempt. The USB attach
        // intent launches this activity and onStart runs before the cable service updates its snapshot,
        // so checking the snapshot alone leaves a race where Wi-Fi starts right after USB and kills it.
        val cableAttached = UsbAccessoryConnection.isHeadUnitAttached(this)
        if (AppSettings.autoConnectWireless(this) && canScan && !cableAttached &&
            dev.caraalink.ui.shouldAutoConnect(dev.caraalink.connection.ConnectionStateHolder.snapshot, AppSettings.wirelessCar(this) != null)) {
            dev.caraalink.ui.startWireless(this)
        }
    }

    /** Checks GitHub Releases each time the app comes to the foreground; silent on failure/up-to-date. */
    private fun maybeCheckForUpdate() {
        if (!AppSettings.setupComplete(this)) return
        // A USB attach launch is about starting the car session; don't cover the phone screen with a dialog.
        if (skipNextUpdateCheckForAttach) {
            skipNextUpdateCheckForAttach = false
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckAt < AUTO_UPDATE_CHECK_INTERVAL_MS) return
        lastUpdateCheckAt = now
        val logger = dev.caraalink.diagnostics.DiagnosticLogger(applicationContext, "update")
        lifecycleScope.launch {
            when (val result = UpdateChecker.check(BuildConfig.VERSION_NAME)) {
                is UpdateChecker.Result.Available -> {
                    logger.log("update available: ${result.release.tag} (installed ${BuildConfig.VERSION_NAME})")
                    if (AppSettings.dismissedUpdateTag(this@MainActivity) != result.release.tag) {
                        pendingUpdate.value = result.release
                    }
                }
                is UpdateChecker.Result.UpToDate ->
                    logger.log("up to date: ${result.release?.tag ?: "no release"} (installed ${BuildConfig.VERSION_NAME})")
                is UpdateChecker.Result.Failed ->
                    logger.log("check failed: ${result.reason} ${result.detail ?: ""}")
            }
        }
    }

    /** On a cold app launch, refresh a stopped or previously-wedged AA head-unit server via Wi‑Fi ADB. */
    private fun checkAaServerOnLaunch() {
        if (AppSettings.standaloneCarApps(this)) return
        if (dev.caraalink.connection.ConnectionStateHolder.snapshot.phase.isCarConnected()) return
        val server = dev.caraalink.aa.AndroidAutoServer
        if (!server.canAutoRestart(this) && !server.canLaunchApp(this)) return
        val app = applicationContext
        val running = server.isRunning()
        val suspect = server.isServerSuspect(app)
        if (running && !suspect) return
        Thread({
            val logger = dev.caraalink.diagnostics.DiagnosticLogger(app, "aa-startup")
            logger.log("app launch: checking AA server (running=$running, suspect=$suspect)")
            val uiShown = java.util.concurrent.atomic.AtomicBoolean(false)
            val ok = server.restartBlocking(app, onUiShown = { uiShown.set(true) }) { logger.log("AA restart: $it") }
            if (ok && uiShown.get() && dev.caraalink.desktop.DirectAdb.canRunShell(app)) {
                dev.caraalink.desktop.DirectAdb.runShellCommand(app, "input keyevent 4", { logger.log("return to app: $it") })
            }
            logger.log("app launch: AA server ${if (ok) "restarted" else "restart failed"}")
        }, "AA-startup-check").start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Log.i(TAG, "onNewIntent: action=${intent.action}")
        skipNextUpdateCheckForAttach = intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED
        if (intent.getBooleanExtra(EXTRA_REQUEST_PERMISSIONS, false)) {
            permissionRequestNonce.intValue++
            intent.removeExtra(EXTRA_REQUEST_PERMISSIONS)
        }
        maybeAutoStartOnAttach(intent)
        maybeStartAaTls(intent)
        if (maybeStartCarAppsPreview(intent)) return
    }

}
