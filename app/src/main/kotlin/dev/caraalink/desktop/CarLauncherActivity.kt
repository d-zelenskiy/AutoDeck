package dev.caraalink.desktop

import android.content.Context
import android.content.Intent
import android.Manifest
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import dev.caraalink.R
import dev.caraalink.aa.AaMetadata
import dev.caraalink.connection.ConnectionStateHolder
import dev.caraalink.service.UsbLinkForegroundService
import dev.caraalink.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The car's home screen in full-screen apps mode: Material 3 Expressive launcher with app slots,
 * navigation/media/weather cards, switchable palettes and day/night mode.
 */
class CarLauncherActivity : ComponentActivity() {

    /** Bumped on every return to the list, so favorites/theme changed on the phone show up. */
    private val resumes = mutableStateOf(0)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    override fun onResume() {
        super.onResume()
        dev.caraalink.ui.applyImmersiveFullscreen(window)
        resumes.value++
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) dev.caraalink.ui.applyImmersiveFullscreen(window)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dev.caraalink.carapp.fauto.ui.car.PhoneStatusMonitor.start(this)
        dev.caraalink.ui.applyImmersiveFullscreen(window)
        setContent {
            var apps by remember { mutableStateOf<List<LauncherApp>?>(null) }
            LaunchedEffect(Unit) { if (apps == null) loadApps { apps = it } }
            Launcher(
                allApps = apps.orEmpty(),
                loading = apps == null,
                onPickApps = { pickApps() },
                onBack = { backToAndroidAuto() },
            )
        }
    }

    override fun onDestroy() {
        dev.caraalink.carapp.fauto.ui.car.PhoneStatusMonitor.stop()
        super.onDestroy()
    }

    private fun loadApps(onLoaded: (List<LauncherApp>) -> Unit) {
        Executors.newSingleThreadExecutor().execute {
            val list = runCatching {
                val pm = packageManager
                val iconPx = (48 * resources.displayMetrics.density).toInt()
                val fallback = pm.defaultActivityIcon
                pm.queryIntentActivities(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                    PackageManager.MATCH_ALL,
                )
                    .filter { it.activityInfo.packageName != packageName }
                    .mapNotNull { info ->
                        runCatching {
                            val drawable = runCatching { info.loadIcon(pm) }.getOrNull() ?: fallback
                            val bitmap = runCatching {
                                drawable.toBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
                            }.getOrElse {
                                fallback.toBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
                            }
                            LauncherApp(
                                info.loadLabel(pm).toString(),
                                "${info.activityInfo.packageName}/${info.activityInfo.name}",
                                bitmap.asImageBitmap(),
                            )
                        }.getOrNull()
                    }
                    .sortedBy { it.label.lowercase() }
            }.getOrElse { emptyList() }
            runOnUiThread { onLoaded(list) }
        }
    }

    private fun isOnCarDisplay(): Boolean = if (android.os.Build.VERSION.SDK_INT >= 30) {
        (display?.displayId ?: android.view.Display.DEFAULT_DISPLAY) != android.view.Display.DEFAULT_DISPLAY
    } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.displayId != android.view.Display.DEFAULT_DISPLAY
    }

    private fun pickApps() {
        if (isOnCarDisplay()) {
            Toast.makeText(this, getString(R.string.hud_apps_pick_hint), Toast.LENGTH_LONG).show()
        } else {
            startActivity(Intent(this, CarAppsActivity::class.java))
        }
    }

    private fun backToAndroidAuto() {
        val snapshot = ConnectionStateHolder.snapshot
        if (snapshot.link == dev.caraalink.connection.CarLink.NONE) {
            val aa = packageManager.getLaunchIntentForPackage("com.google.android.projection.gearhead")
            if (aa != null) {
                startActivity(aa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                startActivity(Intent(this, dev.caraalink.MainActivity::class.java))
            }
            finish()
            return
        }
        startService(
            Intent(this, UsbLinkForegroundService::class.java)
                .setAction(UsbLinkForegroundService.ACTION_STOP_DESKTOP)
                .putExtra(UsbLinkForegroundService.EXTRA_OPEN_AA, true),
        )
    }

    @Composable
    private fun Launcher(
        allApps: List<LauncherApp>,
        loading: Boolean,
        onPickApps: () -> Unit,
        onBack: () -> Unit,
    ) {
        val context = LocalContext.current
        var themeId by remember(resumes.value) { mutableStateOf(AppSettings.carLauncherTheme(context)) }
        var dark by remember(resumes.value) { mutableStateOf(AppSettings.carLauncherDark(context)) }
        // The launcher can be visible on the car display while the user changes its palette in
        // the phone's Settings. A secondary-display activity stays resumed, so onResume never
        // fires; follow the preference directly so the change applies live.
        val prefs = remember(context) { androidx.preference.PreferenceManager.getDefaultSharedPreferences(context) }
        DisposableEffect(prefs) {
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                when (key) {
                    "car_launcher_theme" -> themeId = AppSettings.carLauncherTheme(context)
                    "car_launcher_dark" -> dark = AppSettings.carLauncherDark(context)
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        val picked by produceState(AppSettings.carFavorites(context), resumes.value) {
            while (true) {
                value = AppSettings.carFavorites(context)
                delay(2_000)
            }
        }
        val shownApps = if (picked.isEmpty()) allApps else picked.mapNotNull { c -> allApps.firstOrNull { it.component == c } }
        val quickApps = remember(shownApps, allApps) { (shownApps + allApps).distinctBy { it.component }.take(4) }

        val now by produceState(System.currentTimeMillis()) {
            while (true) {
                value = System.currentTimeMillis()
                delay(1_000)
            }
        }
        var meta by remember { mutableStateOf(AaMetadata.snapshot()) }
        var snapshot by remember { mutableStateOf(ConnectionStateHolder.snapshot) }
        LaunchedEffect(Unit) {
            while (true) {
                meta = AaMetadata.snapshot()
                snapshot = ConnectionStateHolder.snapshot
                delay(1_000)
            }
        }

        val hasFineLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarseLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasLocationPermission = hasFineLocation || hasCoarseLocation
        val location by produceState<Location?>(lastKnownLocation(context, hasFineLocation, hasCoarseLocation), hasLocationPermission) {
            if (!hasLocationPermission) return@produceState
            val lm = context.getSystemService(LocationManager::class.java) ?: return@produceState
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    value = location
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }
            val providers = buildList {
                if (hasFineLocation) add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                if (hasFineLocation && android.os.Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            try {
                providers.forEach { provider ->
                    runCatching { lm.requestLocationUpdates(provider, 1_000L, 0f, listener, Looper.getMainLooper()) }
                }
                awaitCancellation()
            } finally {
                runCatching { lm.removeUpdates(listener) }
            }
        }
        val speedKmh: Float? = location?.let { loc ->
            val mps = if (loc.hasSpeed()) loc.speed else 0f
            mps.coerceAtLeast(0f) * 3.6f
        }

        var weather by remember { mutableStateOf<LauncherWeather.Weather?>(null) }
        var weatherError by remember {
            mutableStateOf<String?>(if (!hasLocationPermission) "NO_PERM" else null)
        }
        val weatherLat = location?.latitude?.let { (it * 100).roundToInt() / 100.0 }
        val weatherLon = location?.longitude?.let { (it * 100).roundToInt() / 100.0 }
        LaunchedEffect(weatherLat, weatherLon, hasLocationPermission) {
            if (!hasLocationPermission) {
                weatherError = "NO_PERM"
                return@LaunchedEffect
            }
            if (weatherLat == null || weatherLon == null) {
                weatherError = "NO_GPS"
                return@LaunchedEffect
            }
            while (true) {
                val result = runCatching {
                    withContext(Dispatchers.IO) { LauncherWeather.fetch(context, weatherLat, weatherLon) }
                }
                result.onSuccess { weather = it; weatherError = null }
                result.onFailure { if (weather == null) weatherError = "OFFLINE" }
                delay(if (result.isSuccess) 10 * 60 * 1000L else 60_000L)
            }
        }

        val addLog: (String) -> Unit = remember {
            { message -> android.util.Log.d("AutoDeckLauncher", message) }
        }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
        val linkLabel = if (snapshot.link == dev.caraalink.connection.CarLink.NONE) "USB" else "AA"

        val onThemeChange: (Int, Boolean) -> Unit = { id, isDark ->
            themeId = id
            dark = isDark
            AppSettings.setCarLauncherTheme(context, id)
            AppSettings.setCarLauncherDark(context, isDark)
        }

        val embeddedApps = remember { mutableStateListOf<LauncherApp>() }
        var connecting by remember { mutableStateOf<Pair<LauncherApp, Int>?>(null) }
        val placeApp: (LauncherApp, Int) -> Unit = { app, slot ->
            if (embeddedApps.none { it.component == app.component }) {
                when {
                    slot in embeddedApps.indices -> embeddedApps[slot] = app
                    else -> embeddedApps.add(app)
                }
                AppSettings.setLastCarApp(context, app.component)
            }
        }
        val openInSlot: (LauncherApp, Int) -> Unit = { app, slot ->
            if (connecting == null) {
                addLog("EXEC INTENT -> ${app.component}")
                val shell = Desktop.shell
                if (shell != null && shell.asBinder().isBinderAlive) {
                    addLog("WINDOW ${slot + 1} -> ${app.label}")
                    placeApp(app, slot)
                } else if (Desktop.status(context) == Desktop.Status.READY) {
                    connecting = app to slot
                    addLog("WINDOW: CONNECTING HELPER")
                    Desktop.connect(context) { connected ->
                        val pending = connecting
                        if (pending != null && pending.first === app) {
                            connecting = null
                            val target = pending.second
                            addLog(if (connected != null) "WINDOW ${target + 1} -> ${app.label}" else "WINDOW: HELPER FAILED")
                            // On failure the slot still shows a localized error and retries as soon
                            // as the helper comes back; apps never fall back to the phone screen.
                            placeApp(app, target)
                        }
                    }
                } else {
                    addLog("WINDOW: HELPER NOT READY")
                    placeApp(app, slot)
                }
            }
        }
        val removeWindow: (Int) -> Unit = { index ->
            val app = embeddedApps.getOrNull(index)
            if (app != null) {
                addLog("WINDOW CLOSED -> ${app.label}")
                embeddedApps.removeAt(index)
            }
        }
        var restorePending by remember { mutableStateOf(AppSettings.restoreLastCarApp(context)) }
        LaunchedEffect(allApps, loading) {
            if (!restorePending || loading) return@LaunchedEffect
            restorePending = false
            AppSettings.setRestoreLastCarApp(context, false)
            if (isOnCarDisplay() && embeddedApps.isEmpty()) {
                val last = AppSettings.lastCarApp(context)
                val app = allApps.firstOrNull { it.component == last }
                if (app != null) openInSlot(app, 0)
            }
        }
        BackHandler {
            when {
                connecting != null -> connecting = null
                embeddedApps.size > 1 -> removeWindow(embeddedApps.lastIndex)
                embeddedApps.isNotEmpty() -> removeWindow(0)
                else -> onBack()
            }
        }

        M3LauncherScreen(
            allApps = allApps,
            quickApps = quickApps,
            loading = loading,
            themeId = themeId,
            dark = dark,
            speedKmh = speedKmh,
            weather = weather,
            weatherError = weatherError,
            meta = meta,
            time = time,
            linkLabel = linkLabel,
            embeddedApps = embeddedApps,
            connectingApp = connecting?.first,
            connectingSlot = connecting?.second ?: 0,
            onOpenSlot = openInSlot,
            onRemoveWindow = removeWindow,
            onPickApps = onPickApps,
            onBack = onBack,
            onThemeChange = onThemeChange,
        )
    }

    private fun lastKnownLocation(context: Context, fine: Boolean, coarse: Boolean): Location? {
        if (!fine && !coarse) return null
        return runCatching {
            val lm = context.getSystemService(LocationManager::class.java) ?: return null
            val providers = buildList {
                if (fine) add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                if (fine && android.os.Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            }
            providers.mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
                .maxByOrNull { it.time }
        }.getOrNull()
    }

}
