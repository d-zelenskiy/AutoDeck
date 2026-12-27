package dev.caraalink.desktop

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.Manifest
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import dev.caraalink.BuildConfig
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

private val RectShape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp)

/**
 * The car's home screen in full-screen apps mode: cyberpunk HUD with four switchable
 * themes, real app tiles, clock/date, speed/gyro telemetry simulation and live logs.
 */
class CarLauncherActivity : ComponentActivity() {

    private class App(val label: String, val component: String, val icon: ImageBitmap)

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
        dev.caraalink.ui.applyImmersiveFullscreen(window)
        setContent {
            var apps by remember { mutableStateOf<List<App>?>(null) }
            if (apps == null) loadApps { apps = it }
            Launcher(
                allApps = apps.orEmpty(),
                loading = apps == null,
                onOpen = { open(it) },
                onPickApps = { pickApps() },
                onBack = { backToAndroidAuto() },
                onThemeChanged = {},
            )
        }
    }

    private fun loadApps(onLoaded: (List<App>) -> Unit) {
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
                            App(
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

    private fun open(app: App) {
        if (isOnCarDisplay()) {
            AppSettings.setLastCarApp(this, app.component)
            Desktop.launch(app.component) {
                Toast.makeText(this, getString(R.string.desktop_open_failed, app.label), Toast.LENGTH_SHORT).show()
            }
            return
        }
        // The HUD opened from the phone's start screen shows that phone's own apps.
        val component = ComponentName.unflattenFromString(app.component)
        runCatching {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component))
        }.onFailure {
            Toast.makeText(this, getString(R.string.desktop_open_failed_local, app.label), Toast.LENGTH_SHORT).show()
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
        allApps: List<App>,
        loading: Boolean,
        onOpen: (App) -> Unit,
        onPickApps: () -> Unit,
        onBack: () -> Unit,
        onThemeChanged: () -> Unit,
    ) {
        val context = LocalContext.current
        var themeId by remember(resumes.value) { mutableStateOf(AppSettings.carLauncherTheme(context)) }
        val theme = LauncherTheme.all[themeId.coerceIn(0, 3)]
        val mono = FontFamily.Monospace
        // Only the apps picked in Settings are shown in the HUD; refresh while the HUD is up.
        val picked by produceState(AppSettings.carFavorites(context), resumes.value) {
            while (true) {
                value = AppSettings.carFavorites(context)
                delay(2_000)
            }
        }
        // AutoDeck: if no favourites are picked, show every launchable app so the car
        // launcher works out of the box; picked apps still control order/filtering.
        val shownApps = if (picked.isEmpty()) allApps else picked.mapNotNull { c -> allApps.firstOrNull { it.component == c } }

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
        val gyro by produceState(0f to 0f, context) {
            val sm = context.getSystemService(SensorManager::class.java) ?: return@produceState
            val gravity = runCatching { sm.getDefaultSensor(Sensor.TYPE_GRAVITY) }.getOrNull()
            val accelerometer = if (gravity == null) {
                runCatching { sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }.getOrNull()
            } else null
            val sensor = gravity ?: accelerometer ?: return@produceState
            val filtered = floatArrayOf(0f, 0f, 9.8f)
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val v = event.values
                    // Low-pass into a stable gravity vector (also smooths TYPE_GRAVITY jitter).
                    val alpha = if (gravity == null) 0.12f else 0.22f
                    filtered[0] += (v[0] - filtered[0]) * alpha
                    filtered[1] += (v[1] - filtered[1]) * alpha
                    filtered[2] += (v[2] - filtered[2]) * alpha
                    // Remap the phone's axes to the current screen orientation: the car screen is
                    // landscape even though the phone's natural orientation is portrait.
                    val rotation = runCatching {
                        if (android.os.Build.VERSION.SDK_INT >= 30) {
                            context.display?.rotation ?: android.view.Surface.ROTATION_0
                        } else {
                            @Suppress("DEPRECATION")
                            (context.getSystemService(android.view.WindowManager::class.java)?.defaultDisplay?.rotation)
                                ?: android.view.Surface.ROTATION_0
                        }
                    }.getOrDefault(android.view.Surface.ROTATION_0)
                    val ax = filtered[0].toDouble()
                    val ay = filtered[1].toDouble()
                    val az = filtered[2].toDouble()
                    val sx: Double
                    val sy: Double
                    when (rotation) {
                        android.view.Surface.ROTATION_90 -> { sx = ay; sy = -ax }
                        android.view.Surface.ROTATION_180 -> { sx = -ax; sy = -ay }
                        android.view.Surface.ROTATION_270 -> { sx = -ay; sy = ax }
                        else -> { sx = ax; sy = ay }
                    }
                    val rawRoll = Math.toDegrees(Math.atan2(sx, az)).toFloat()
                    val rawPitch = Math.toDegrees(Math.atan2(-sy, Math.hypot(sx, az))).toFloat()
                    // A phone lying flat still has a couple of degrees of sensor noise; show 0.
                    val roll = if (kotlin.math.abs(rawRoll) < 2.5f) 0f else rawRoll
                    val pitch = if (kotlin.math.abs(rawPitch) < 2.5f) 0f else rawPitch
                    value = roll to pitch
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            try {
                sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                awaitCancellation()
            } finally {
                runCatching { sm.unregisterListener(listener) }
            }
        }
        var zeroRoll by remember { mutableStateOf(0f) }
        var zeroPitch by remember { mutableStateOf(0f) }
        val speedKmh: Float? = location?.let { loc ->
            val mps = if (loc.hasSpeed()) loc.speed else 0f
            mps.coerceAtLeast(0f) * 3.6f
        }
        var maxSpeed by remember { mutableStateOf(0f) }
        var avgSpeed by remember { mutableStateOf(0f) }
        var speedSum by remember { mutableStateOf(0f) }
        var speedCount by remember { mutableStateOf(0) }
        LaunchedEffect(location?.time) {
            val kmh = speedKmh ?: return@LaunchedEffect
            if (kmh > maxSpeed) maxSpeed = kmh
            speedSum += kmh
            speedCount += 1
            avgSpeed = speedSum / speedCount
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

        val logs = remember { mutableStateListOf<String>() }
        val addLog: (String) -> Unit = remember {
            { message ->
                val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                logs.add("[$ts] $message")
                while (logs.size > 5) logs.removeAt(0)
            }
        }
        LaunchedEffect(Unit) {
            if (logs.isEmpty()) {
                val dm = context.resources.displayMetrics
                addLog("AUTOBRIDGE_CORE v${BuildConfig.VERSION_NAME} INITIALIZED")
                addLog("AOA/TCP SOCKET BOUND ON PORT 5277")
                addLog("HEAD UNIT RESOLUTION: ${dm.widthPixels}x${dm.heightPixels}")
                addLog("TELEMETRY: GPS ${if (hasLocationPermission) "LIVE" else "NO_PERM"} // GYRO GRAVITY")
                addLog("CAR LAUNCHER // HUD READY")
                addLog("THEME: ${context.getString(theme.nameRes)}")
            }
        }

        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(now))
        val date = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(now))
        val media = meta.media
        val nav = meta.nav
        val tag = when {
            media != null && (media.song != null || media.artist != null) ->
                "♪ " + listOfNotNull(media.song, media.artist).joinToString(" — ")
            nav != null && (nav.road != null || nav.distanceMeters != null) ->
                "↱ " + listOfNotNull(distanceLabel(nav.distanceMeters), nav.road).joinToString(" · ")
            else -> when {
                location != null -> "GPS: 3D_FIX"
                hasLocationPermission -> "GPS: NO_FIX"
                else -> "GPS: NO_PERM"
            }
        }.uppercase(Locale.getDefault())

        val cycleTheme = {
            val next = (themeId + 1) % LauncherTheme.all.size
            themeId = next
            AppSettings.setCarLauncherTheme(context, next)
            addLog("HUD THEME -> ${context.getString(LauncherTheme.all[next].nameRes).uppercase(Locale.getDefault())}")
            onThemeChanged()
        }
        val calibrate = {
            zeroRoll = gyro.first
            zeroPitch = gyro.second
            addLog("GYRO CALIBRATED TO 0.0 DEG")
        }
        var embeddedApp by remember { mutableStateOf<App?>(null) }
        var connectingApp by remember { mutableStateOf<App?>(null) }
        val closeWindow: () -> Unit = {
            if (embeddedApp != null) addLog("NEURAL_DECK WINDOW CLOSED")
            embeddedApp = null
        }
        BackHandler(enabled = embeddedApp != null || connectingApp != null) {
            connectingApp = null
            closeWindow()
        }
        val openApp: (App) -> Unit = { app ->
            addLog("EXEC INTENT -> PACKAGE [${app.component.substringBefore('/').uppercase(Locale.getDefault())}]")
            val shell = Desktop.shell
            if (shell != null && shell.asBinder().isBinderAlive) {
                addLog("NEURAL_DECK WINDOW -> ${app.label.uppercase(Locale.getDefault())}")
                embeddedApp = app
            } else if (Desktop.status(context) == Desktop.Status.READY) {
                // Local HUD on the phone: the same Wi-Fi ADB helper can own the nested window display.
                connectingApp = app
                addLog("WINDOW: CONNECTING HELPER")
                Desktop.connect(context) { connected ->
                    if (connectingApp === app) {
                        connectingApp = null
                        if (connected != null) {
                            addLog("NEURAL_DECK WINDOW -> ${app.label.uppercase(Locale.getDefault())}")
                            embeddedApp = app
                        } else {
                            addLog("WINDOW: HELPER FAILED")
                            onOpen(app)
                        }
                    }
                }
            } else {
                onOpen(app)
            }
        }
        val back = {
            addLog("SWITCHING SURFACE -> ANDROID AUTO HEAD UNIT")
            onBack()
        }

        Box(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(theme.bgTop, theme.bgBottom)))
                .border(theme.outerBorderWidth, theme.outerBorder),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val landscape = maxWidth > maxHeight && maxWidth >= 560.dp
                val compactTop = maxWidth < 760.dp
                val baseDensity = LocalDensity.current
                // Car panels vary from ~400dp to ~550dp tall. In landscape, scale the HUD as one
                // unit to a 1000x560 logical canvas so every panel fits without clipping.
                val uiScale = if (landscape) {
                    minOf(1f, maxWidth.value / 1000f, maxHeight.value / 560f).coerceIn(0.45f, 1f)
                } else 1f
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density * uiScale, baseDensity.fontScale)) {
                    if (landscape) {
                        Column(
                            Modifier.fillMaxSize().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TopBar(
                                theme = theme, time = time, date = date, tag = tag,
                                onTheme = cycleTheme, onBack = back,
                                compact = compactTop, mono = mono,
                            )
                            Row(
                                Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(
                                    Modifier.weight(0.37f).fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    SpeedPanel(theme, speedKmh, maxSpeed, avgSpeed, mono, Modifier.weight(1.15f).fillMaxWidth())
                                    GyroPanel(theme, gyro.first - zeroRoll, gyro.second - zeroPitch, onCal = calibrate, mono = mono, modifier = Modifier.weight(1f).fillMaxWidth())
                                    EnvPanel(theme, weather, weatherError, mono, Modifier.weight(0.9f).fillMaxWidth())
                                }
                                Column(
                                    Modifier.weight(1f).fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    AppsPanel(
                                        theme = theme, apps = shownApps, loading = loading,
                                        embedded = embeddedApp, connecting = connectingApp != null,
                                        onOpen = openApp, onPickApps = onPickApps,
                                        onCloseWindow = closeWindow, mono = mono,
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                    )
                                    ConsolePanel(theme, logs, mono, Modifier.height(118.dp).fillMaxWidth())
                                }
                            }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TopBar(
                                theme = theme, time = time, date = date, tag = tag,
                                onTheme = cycleTheme, onBack = back,
                                compact = true, mono = mono,
                            )
                            SpeedPanel(theme, speedKmh, maxSpeed, avgSpeed, mono, Modifier.fillMaxWidth().height(150.dp))
                            GyroPanel(theme, gyro.first - zeroRoll, gyro.second - zeroPitch, onCal = calibrate, mono = mono, modifier = Modifier.fillMaxWidth().height(150.dp))
                            EnvPanel(theme, weather, weatherError, mono, Modifier.fillMaxWidth().height(150.dp))
                            AppsPanel(
                                theme = theme, apps = shownApps, loading = loading,
                                embedded = embeddedApp, connecting = connectingApp != null,
                                onOpen = openApp, onPickApps = onPickApps,
                                onCloseWindow = closeWindow, mono = mono,
                                modifier = Modifier.fillMaxWidth().height(380.dp),
                            )
                            ConsolePanel(theme, logs, mono, Modifier.fillMaxWidth().height(140.dp))
                        }
                    }
                }
            }
            if (theme.scanlines) Scanlines(theme)
        }
    }

    // --- top bar ---

    @Composable
    private fun TopBar(
        theme: LauncherTheme,
        time: String,
        date: String,
        tag: String,
        onTheme: () -> Unit,
        onBack: () -> Unit,
        compact: Boolean,
        mono: FontFamily,
    ) {
        val shape = if (theme.topbarCut) CutCornerShape(bottomEnd = 12.dp) else RectShape
        Box(
            Modifier.fillMaxWidth().clip(shape).background(theme.topbarBg).border(theme.topbarBorderWidth, theme.topbarBorder, shape)
                .then(Modifier),
        ) {
            if (theme.topbarLeftAccent != null) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(color = theme.topbarLeftAccent, size = Size(4.dp.toPx(), size.height))
                }
            }
            if (compact) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Badge(theme, mono)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            time, color = theme.clock, fontFamily = mono, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold,
                            style = glowStyle(theme.clockShadow, 7f), maxLines = 1,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(date, color = theme.muted, fontFamily = mono, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        MiniButton("[ HUD: 0${theme.id + 1} ]", theme, mono, onTheme)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(tag, color = theme.muted, fontFamily = mono, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(6.dp))
                        AaButton(theme, mono, onBack)
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Badge(theme, mono)
                    Text(
                        time, color = theme.clock, fontFamily = mono, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold,
                        style = glowStyle(theme.clockShadow, 7f), maxLines = 1,
                    )
                    Text(date, color = theme.muted, fontFamily = mono, fontSize = 12.sp, maxLines = 1)
                    Text(
                        tag, color = theme.muted, fontFamily = mono, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    MiniButton("[ HUD: 0${theme.id + 1} ]", theme, mono, onTheme)
                    AaButton(theme, mono, onBack)
                }
            }
        }
    }

    @Composable
    private fun Badge(theme: LauncherTheme, mono: FontFamily) {
        val shape = RectShape
        Box(
            Modifier.then(
                when {
                    theme.badgeBg != null -> Modifier.background(theme.badgeBg, shape)
                    theme.badgeBorder != null -> Modifier.border(1.dp, theme.badgeBorder, shape)
                    else -> Modifier
                },
            ).padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                "AUTOBRIDGE // HUD_OS", color = theme.badgeText, fontFamily = mono, fontSize = 10.sp,
                fontWeight = FontWeight.Black, letterSpacing = 1.sp, maxLines = 1,
            )
        }
    }

    @Composable
    private fun MiniButton(text: String, theme: LauncherTheme, mono: FontFamily, onClick: () -> Unit) {
        Box(
            Modifier.background(theme.miniBg, RectShape).border(1.dp, theme.miniBorder, RectShape)
                .clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 7.dp),
        ) {
            Text(text, color = theme.miniText, fontFamily = mono, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }

    @Composable
    private fun AaButton(theme: LauncherTheme, mono: FontFamily, onClick: () -> Unit) {
        val shape = if (theme.aaCut) CutCornerShape(bottomEnd = 10.dp) else RectShape
        val label = ("◄ " + stringResource(R.string.mirror_back_to_aa)).uppercase(Locale.getDefault())
        Box(
            Modifier.clip(shape).background(theme.aaBg, shape)
                .then(if (theme.aaBorder != null) Modifier.border(2.dp, theme.aaBorder, shape) else Modifier)
                .then(if (theme.aaRightAccent != null) Modifier.border(0.dp, Color.Transparent) else Modifier)
                .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (theme.aaRightAccent != null) {
                Canvas(Modifier.matchParentSize()) {
                    drawRect(color = theme.aaRightAccent, topLeft = Offset(size.width - 4.dp.toPx(), 0f), size = Size(4.dp.toPx(), size.height))
                }
            }
            Text(label, color = theme.aaText, fontFamily = mono, fontSize = 12.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
    }

    // --- panels ---

    @Composable
    private fun HudPanel(
        theme: LauncherTheme,
        modifier: Modifier,
        headerLeft: String,
        mono: FontFamily,
        headerRight: String? = null,
        headerRightClick: (() -> Unit)? = null,
        headerPill: String? = null,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val shape = if (theme.panelCut) CutCornerShape(topEnd = 14.dp, bottomStart = 14.dp) else RectShape
        Box(modifier.clip(shape).background(theme.panelBg, shape).border(theme.panelBorderWidth, theme.panelBorder, shape)) {
            Column(Modifier.fillMaxSize()) {
                if (theme.headStyle == PanelHeadStyle.FILLED_BAR) {
                    Row(
                        Modifier.fillMaxWidth().background(theme.headBg).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(headerLeft, color = theme.headFilledText, fontFamily = mono, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, maxLines = 1)
                        Spacer(Modifier.weight(1f))
                        HeaderRight(theme, mono, headerRight, headerRightClick, headerPill, onFilled = true)
                    }
                    Column(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        content = content,
                    )
                } else {
                    Column(Modifier.fillMaxSize().padding(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth()
                                .then(
                                    if (theme.headStyle == PanelHeadStyle.UNDERLINE) Modifier
                                    else Modifier,
                                ).padding(bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(headerLeft, color = theme.headText, fontFamily = mono, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            HeaderRight(theme, mono, headerRight, headerRightClick, headerPill, onFilled = false)
                        }
                        if (theme.headStyle == PanelHeadStyle.UNDERLINE) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(theme.headLine))
                        }
                        Column(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp), content = content)
                    }
                }
            }
            if (theme.panelPlus) {
                Text("+", color = theme.headText, fontFamily = mono, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 6.dp))
            }
        }
    }

    @Composable
    private fun HeaderRight(
        theme: LauncherTheme,
        mono: FontFamily,
        text: String?,
        onClick: (() -> Unit)?,
        pill: String?,
        onFilled: Boolean,
    ) {
        if (pill != null) {
            val mod = if (theme.warnBorder != null) Modifier.border(1.dp, theme.warnBorder).padding(horizontal = 6.dp, vertical = 2.dp)
            else Modifier.background(theme.warnBg).padding(horizontal = 6.dp, vertical = 2.dp)
            Text(pill, color = theme.warnText, fontFamily = mono, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = mod, maxLines = 1)
            return
        }
        if (text == null) return
        val color = if (onFilled) theme.headFilledText else theme.headText
        val mod = Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp) else Modifier)
        Text(text, color = color, fontFamily = mono, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = mod)
    }

    @Composable
    private fun SpeedPanel(theme: LauncherTheme, speed: Float?, maxSpeed: Float, avgSpeed: Float, mono: FontFamily, modifier: Modifier) {
        HudPanel(
            theme, modifier, "> VEL_TELEMETRY", mono,
            headerRight = if (theme.codeTagVisible) "0x01" else null,
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.Bottom) {
                    val valueColor = if ((speed ?: 0f) > 80f) theme.speedDanger else theme.speedNum
                    Text(
                        speed?.let { String.format(Locale.US, "%03d", it.roundToInt()) } ?: "---",
                        color = valueColor,
                        fontFamily = mono, fontSize = 50.sp, fontWeight = FontWeight.Black,
                        style = glowStyle(theme.speedGlow, 10f), lineHeight = 50.sp, maxLines = 1,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "KM/H", color = theme.speedUnit, fontFamily = mono, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Row(Modifier.fillMaxWidth().height(10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val filled = (((speed ?: 0f) / 140f) * 16f).roundToInt().coerceIn(0, 16)
                    for (i in 0 until 16) {
                        val color = when {
                            i >= filled -> theme.segEmpty
                            i > 10 -> theme.segHot
                            else -> theme.segActive
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().background(color))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val metaColor = theme.text.copy(alpha = 0.85f)
                    Text(String.format(Locale.US, "MAX: %03d KM/H", maxSpeed.roundToInt()), color = metaColor, fontFamily = mono, fontSize = 10.sp, maxLines = 1)
                    Text(String.format(Locale.US, "AVG: %03d KM/H", avgSpeed.roundToInt()), color = metaColor, fontFamily = mono, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }

    @Composable
    private fun GyroPanel(theme: LauncherTheme, dispRoll: Float, dispPitch: Float, onCal: () -> Unit, mono: FontFamily, modifier: Modifier) {
        HudPanel(
            theme, modifier, "> GYRO // КРЕНОМЕТР", mono,
            headerRight = "[ CAL: 0° ]", headerRightClick = onCal,
        ) {
            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val density = LocalDensity.current
                val shiftPx = with(density) { (dispPitch.coerceIn(-22f, 22f) * 1.2f).dp.toPx() }
                val horizonShape = if (theme.horizonRound) CircleShape else RectShape
                Box(
                    Modifier
                        .size(if (theme.horizonRound) 86.dp else 138.dp, if (theme.horizonRound) 86.dp else 64.dp)
                        .clip(horizonShape).background(theme.horizonBg, horizonShape)
                        .then(if (theme.horizonRound) Modifier else Modifier.border(1.dp, theme.horizonBorder, horizonShape)),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        if (theme.horizonGrid) {
                            val step = 14.dp.toPx()
                            val gridColor = theme.horizonBorder.copy(alpha = 0.25f)
                            var x = 0f
                            while (x < size.width) {
                                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                                x += step
                            }
                            var y = 0f
                            while (y < size.height) {
                                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                                y += step
                            }
                        }
                        if (theme.horizonRound) {
                            drawCircle(
                                color = theme.horizonBorder,
                                radius = size.minDimension / 2f - 1.dp.toPx(),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = 1.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                                ),
                            )
                        }
                        val crossColor = theme.cross.copy(alpha = 0.35f)
                        drawLine(crossColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), 1.dp.toPx())
                        drawLine(crossColor, Offset(size.width / 2f, 0f), Offset(size.width / 2f, size.height), 1.dp.toPx())
                    }
                    Box(
                        Modifier.width(if (theme.horizonRound) 74.dp else 108.dp).height(3.dp)
                            .graphicsLayer {
                                rotationZ = -dispRoll
                                translationY = shiftPx
                            }
                            .background(theme.horizonLine),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(22.dp, 10.dp).border(2.dp, theme.carCore))
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("ROLL : ${signed(dispRoll)}", color = theme.text, fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp)
                    Text("PITCH: ${signed(dispPitch)}", color = theme.text, fontFamily = mono, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
    }

    @Composable
    private fun EnvPanel(theme: LauncherTheme, weather: LauncherWeather.Weather?, error: String?, mono: FontFamily, modifier: Modifier) {
        val where = weather?.city?.uppercase(Locale.getDefault()) ?: when (error) {
            "NO_PERM" -> "НЕТ ДОСТУПА"
            "NO_GPS" -> "НЕТ GPS"
            "OFFLINE" -> "НЕТ СЕТИ"
            else -> "ПОГОДА"
        }
        val pill = weather?.condition ?: when (error) {
            "NO_PERM" -> "NO_PERM"
            "NO_GPS" -> "NO_GPS"
            "OFFLINE" -> "OFFLINE"
            else -> "SYNC"
        }
        HudPanel(theme, modifier, "> ENV_SCAN // $where", mono, headerPill = pill) {
            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    weather?.let { "${it.tempC.roundToInt()}°C" } ?: "--°C",
                    color = theme.tempColor, fontFamily = mono,
                    fontSize = 34.sp, fontWeight = FontWeight.Black,
                    style = glowStyle(theme.speedGlow?.copy(alpha = 0.6f), 8f), maxLines = 1,
                )
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    DetailLine("ОЩУЩАЕТСЯ:", weather?.let { "${it.feelsLikeC.roundToInt()}°C" } ?: "--", theme, mono)
                    DetailLine("ВЕТЕР:", weather?.let { String.format(Locale.US, "%.1f М/С %s", it.windMs, it.windDir) } ?: "--", theme, mono)
                    DetailLine("ДАВЛЕНИЕ:", weather?.let { "${it.pressureMm} ММ" } ?: "--", theme, mono)
                }
            }
        }
    }

    @Composable
    private fun DetailLine(label: String, value: String, theme: LauncherTheme, mono: FontFamily) {
        Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Text(label + " ", color = theme.text.copy(alpha = 0.75f), fontFamily = mono, fontSize = 9.sp, maxLines = 1)
            Text(value, color = theme.text, fontFamily = mono, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }

    @Composable
    private fun AppsPanel(
        theme: LauncherTheme,
        apps: List<App>,
        loading: Boolean,
        embedded: App?,
        connecting: Boolean,
        onOpen: (App) -> Unit,
        onPickApps: () -> Unit,
        onCloseWindow: () -> Unit,
        mono: FontFamily,
        modifier: Modifier,
    ) {
        val closeLabel = "[ " + stringResource(R.string.hud_window_close).uppercase(Locale.getDefault()) + " ]"
        HudPanel(
            theme, modifier,
            if (embedded != null) "> NEURAL_DECK // ${embedded.label.uppercase(Locale.getDefault())}" else "> NEURAL_DECK // ПРИЛОЖЕНИЯ",
            mono,
            headerRight = if (embedded != null) closeLabel else if (theme.codeTagVisible) "TOUCH_76DP_OK" else null,
            headerRightClick = if (embedded != null) onCloseWindow else null,
        ) {
            if (embedded != null) {
                key(embedded.component) {
                    EmbeddedAppView(theme, embedded, mono, Modifier.fillMaxSize())
                }
            } else if (connecting) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = theme.headText, modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.hud_window_connecting), color = theme.appSub,
                            fontFamily = mono, fontSize = 10.sp, textAlign = TextAlign.Center,
                        )
                    }
                }
            } else if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = theme.headText, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
                }
            } else if (apps.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.hud_apps_empty),
                        color = theme.appSub, fontFamily = mono, fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(10.dp))
                    MiniButton(stringResource(R.string.hud_apps_pick), theme, mono, onPickApps)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(apps.size, key = { index -> apps[index].component }) { index ->
                        val app = apps[index]
                        AppTile(theme, app, index, mono, onClick = { onOpen(app) })
                    }
                }
            }
        }
    }

    /** The selected app renders into a nested virtual display shown in the NEURAL_DECK panel. */
    @Composable
    private fun EmbeddedAppView(theme: LauncherTheme, app: App, mono: FontFamily, modifier: Modifier) {
        var error by remember(app.component) { mutableStateOf<String?>(null) }
        Box(modifier) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val view = SurfaceView(ctx)
                    view.setBackgroundColor(android.graphics.Color.BLACK)
                    var displayId = -1
                    var pendingStart = false
                    val dpi = ctx.resources.displayMetrics.densityDpi
                    val uiThread = { action: () -> Unit ->
                        (ctx as? android.app.Activity)?.runOnUiThread(action) ?: action()
                    }
                    fun startOn(id: Int) {
                        if (pendingStart) return
                        pendingStart = true
                        Thread({
                            val err = runCatching { Desktop.shell?.startWindow(id, app.component) }.getOrNull()
                            if (err != null) {
                                runCatching { Desktop.shell?.releaseWindow(id) }
                                displayId = -1
                                uiThread { error = err }
                            }
                        }, "EmbeddedStart").start()
                    }
                    view.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            if (width <= 0 || height <= 0) return
                            val shell = Desktop.shell
                            if (shell == null) {
                                error = "helper not connected"
                                return
                            }
                            if (displayId >= 0) {
                                runCatching { shell.resizeWindow(displayId, width, height, dpi) }
                                return
                            }
                            val id = runCatching { shell.createWindow(holder.surface, width, height, dpi) }.getOrDefault(-1)
                            if (id < 0) {
                                error = "no window display"
                                return
                            }
                            displayId = id
                            startOn(id)
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            val id = displayId
                            if (id >= 0) runCatching { Desktop.shell?.releaseWindow(id) }
                            displayId = -1
                        }
                    })
                    view.setOnTouchListener { _, event ->
                        val id = displayId
                        if (id >= 0) {
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                                    runCatching { Desktop.shell?.touchWindow(id, event.actionMasked, event.x, event.y) }
                            }
                        }
                        true
                    }
                    view
                },
            )
            error?.let { message ->
                Box(
                    Modifier.fillMaxSize().background(theme.panelBg.copy(alpha = 0.9f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        message, color = theme.warnText, fontFamily = mono, fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    @Composable
    private fun AppTile(theme: LauncherTheme, app: App, index: Int, mono: FontFamily, onClick: () -> Unit) {
        val shape = if (theme.appCut) CutCornerShape(topEnd = 12.dp) else RectShape
        Box(
            Modifier.fillMaxWidth().height(92.dp).clip(shape).background(theme.appBg, shape)
                .border(theme.appBorderWidth, theme.appBorder, shape)
                .then(
                    if (theme.appLeftAccent != null) Modifier.background(Color.Transparent)
                    else Modifier,
                )
                .clickable(onClick = onClick),
        ) {
            if (theme.appLeftAccent != null) {
                Canvas(Modifier.matchParentSize()) {
                    drawRect(color = theme.appLeftAccent, size = Size(3.dp.toPx(), size.height))
                }
            }
            Column(
                Modifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(app.icon, contentDescription = null, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        String.format(Locale.US, "SLOT_%02d", index + 1) + theme.slotSuffix,
                        color = theme.slotText, fontFamily = mono, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    app.label.uppercase(Locale.getDefault()), color = theme.appText, fontFamily = mono,
                    fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    app.component.substringBefore('/').substringAfterLast('.').uppercase(Locale.getDefault()),
                    color = theme.appSub, fontFamily = mono, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    @Composable
    private fun ConsolePanel(theme: LauncherTheme, logs: List<String>, mono: FontFamily, modifier: Modifier) {
        HudPanel(
            theme, modifier, "> BRIDGE_CONSOLE // LIVE_LOG", mono,
            headerRight = if (theme.codeTagVisible) "60 FPS // USB-AOA" else null,
        ) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                logs.takeLast(5).forEach { line ->
                    Text(
                        "> $line", color = theme.logColor, fontFamily = mono, fontSize = 10.sp,
                        lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    @Composable
    private fun Scanlines(theme: LauncherTheme) {
        Canvas(Modifier.fillMaxSize()) {
            val step = 4.dp.toPx()
            var y = 2.dp.toPx()
            while (y < size.height) {
                drawLine(theme.scanLine, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                y += step
            }
        }
    }

    private fun glowStyle(color: Color?, blur: Float): TextStyle =
        if (color == null) TextStyle.Default else TextStyle(shadow = Shadow(color, Offset.Zero, blur))

    private fun signed(value: Float): String {
        val rounded = value.roundToInt()
        return (if (rounded >= 0) "+" else "") + rounded + "°"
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

    private fun distanceLabel(meters: Int?): String? = when {
        meters == null -> null
        meters >= 1000 -> String.format(Locale.getDefault(), "%.1f km", meters / 1000f)
        else -> "$meters m"
    }
}
