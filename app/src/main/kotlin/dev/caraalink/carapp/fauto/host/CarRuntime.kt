package dev.caraalink.carapp.fauto.host

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.Location
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.Trip
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import dev.caraalink.R
import dev.caraalink.carapp.CarAppScreen
import dev.caraalink.carapp.CarAppUiHost
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.assistant.ContactEntry
import dev.caraalink.carapp.fauto.assistant.MediaCommand
import dev.caraalink.carapp.fauto.assistant.SavedPlace
import dev.caraalink.carapp.fauto.assistant.VoiceAssistantController
import dev.caraalink.carapp.fauto.assistant.VoiceAssistantHost
import dev.caraalink.carapp.fauto.car.Calls
import dev.caraalink.carapp.fauto.car.DashboardInfo
import dev.caraalink.carapp.fauto.media.MediaApp
import dev.caraalink.carapp.fauto.media.MediaHub
import dev.caraalink.carapp.fauto.notify.CarNotificationListener
import dev.caraalink.carapp.fauto.notify.MessagingScreen
import dev.caraalink.carapp.fauto.notify.PhoneGuidance
import dev.caraalink.carapp.fauto.ui.car.CarActions
import dev.caraalink.carapp.fauto.ui.car.CarAppEntry
import dev.caraalink.carapp.fauto.ui.car.CarAppKind
import dev.caraalink.carapp.fauto.ui.car.CarCall
import dev.caraalink.carapp.fauto.ui.car.CarNotice
import dev.caraalink.carapp.fauto.ui.car.CarScreen
import dev.caraalink.carapp.fauto.ui.car.CarSettingsScreen
import dev.caraalink.carapp.fauto.ui.car.CarShell
import dev.caraalink.carapp.fauto.ui.car.CarUiState
import dev.caraalink.carapp.fauto.ui.car.NotificationsScreen
import dev.caraalink.carapp.fauto.ui.car.NowPlaying
import dev.caraalink.carapp.fauto.ui.car.PhoneScreen
import dev.caraalink.carapp.fauto.ui.car.spatialResolveSlot
import dev.caraalink.carapp.fauto.ui.car.spatialResolvedWindows
import dev.caraalink.carapp.fauto.ui.theme.CarTheme
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.carapp.fauto.ui.theme.LocalCarIconShape
import dev.caraalink.carapp.fauto.ui.theme.carIconShape
import dev.caraalink.carapp.templates.ClickableItem
import dev.caraalink.carapp.templates.NavPlaceMatcher
import dev.caraalink.carapp.templates.TemplateClickables
import dev.caraalink.carapp.templates.isSet
import dev.caraalink.carapp.templates.maneuverVector
import dev.caraalink.carapp.templates.rememberLoadedCarIcon
import dev.caraalink.carapp.templates.resolve
import dev.caraalink.carapp.templates.standardIcon
import java.util.Locale

/**
 * Everything on the car screen that doesn't depend on how it reaches the car: the app list,
 * hosted car apps, media, notices and the root composable. A projection session (real head unit)
 * and the on-phone preview both drive one of these.
 *
 * Main thread only, except the properties documented as thread-safe for [HostEnvironment].
 */
class CarRuntime(
    override val context: Context,
    private val scope: CoroutineScope,
    val settings: Settings,
    val media: MediaHub,
    /** Release [media] in [stop]: true when this runtime created it (the preview), false when shared. */
    private val ownsMedia: Boolean = true,
    /** The car session's runtime (false for the on-phone preview): it takes [active] over a preview. */
    private val primary: Boolean = true,
    /** Offer the "Phone screen" entry at all (off for sessions from the developer TCP server unless opted in). */
    private val phoneScreenAllowed: Boolean = true,
) : HostEnvironment, CarAppUiHost {

    val ui = CarUiState()
    override val icons = IconLoader(context, this)
    private val main = Handler(Looper.getMainLooper())

    init {
        ui.recentAppIds.addAll(settings.recentApps.distinct().take(MAX_RECENT_APPS))
    }

    /** Hosted car app connections by entry id. */
    private val connections = mutableStateMapOf<String, CarAppConnection>()
    /** Apps that finished themselves: only an explicit open ([connection]) starts them again, not the composition. */
    private val finished = HashSet<String>()
    private val carApps = HashMap<String, CarAppInfo>()
    private var lastFound: List<CarAppInfo> = emptyList()
    private var lastMessaging: List<PhoneApp> = emptyList()
    private var iconPackOverrides: Map<String, Bitmap> = emptyMap()
    private var builtinArcticons: Map<String, Bitmap> = emptyMap()
    private var monotonePack: Boolean = true
    private val visibleCount = HashMap<CarAppConnection, Int>()
    private var seededHistory = false
    private var seedingHistory = false
    /** True once the app scan has been applied; async media discovery may still follow. */
    private var appsLoaded = false

    /** Hooks the projection session sets: navigation status to the cluster, microphone, etc. */
    var onTrip: ((CarAppConnection, Trip?) -> Unit)? = null
    @Volatile var microphone: ((sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit) -> MicHandle?)? = null
    var onAssistant: (() -> Unit)? = null
    /** Guidance from a navigation app on the phone (Google Maps, Waze…) changed, or ended (null). */
    var onPhoneGuidance: ((PhoneGuidance?) -> Unit)? = null
    /** Hands the screen back to the car's own UI; null (no "Exit to car" entry) without a head unit. Set before [start]. */
    var exitToCar: (() -> Unit)? = null

    // ------------------------------------------------------------------ HostEnvironment

    override val driving: Boolean get() = ui.drivingRestricted
    override val night: Boolean get() = ui.night
    override var screenWidthDp by mutableIntStateOf(1280)
    override var screenHeightDp by mutableIntStateOf(720)
    override var densityDpi by mutableIntStateOf(160)

    /** Updates the display metrics hosted apps and the UI see, notifying running apps only on change. */
    fun updateDisplayConfig(widthDp: Int, heightDp: Int, densityDpi: Int) {
        if (screenWidthDp == widthDp && screenHeightDp == heightDp && this.densityDpi == densityDpi) return
        screenWidthDp = widthDp
        screenHeightDp = heightDp
        this.densityDpi = densityDpi
        configurationChanged()
    }
    /**
     * Render a projected app's live map on the dashboard's map card (not just a button). Only the
     * real car screen sets this; the phone's small preview thumbnails leave it off so they don't each
     * spin up a Maps projection session.
     */
    var showsLiveProjection = false

    @Volatile override var carLocation: Location? = null
    @Volatile override var carHeading: Float? = null
    @Volatile override var carSpeedMps: Float? = null
    @Volatile override var carAccelerometer: List<Float>? = null
    @Volatile override var carGyroscope: List<Float>? = null

    override fun contentLimit(type: Int): Int = when (type) {
        // Android Auto's usual limits: generous when parked, shorter lists while driving.
        ConstraintManager.CONTENT_LIMIT_TYPE_LIST -> if (ui.drivingRestricted) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_GRID -> if (ui.drivingRestricted) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST -> 6
        ConstraintManager.CONTENT_LIMIT_TYPE_ROUTE_LIST -> 3
        ConstraintManager.CONTENT_LIMIT_TYPE_PANE -> 4
        else -> 6
    }

    override fun toast(app: CarAppConnection, text: CharSequence, long: Boolean) {
        notice(app.info.label, text.toString(), app.info.icon, if (long) 6_000 else 3_500)
    }

    override fun startCarApp(from: CarAppConnection, intent: Intent) {
        val action = intent.action
        if ((action == Intent.ACTION_DIAL || action == Intent.ACTION_CALL) && intent.data?.scheme == "tel") {
            val data = intent.data!!
            val number = data.schemeSpecificPart.orEmpty().filter { it in '0'..'9' || it == '+' }.take(20)
            if (number.isBlank()) return
            main.post {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            return
        }
        val isNavigate = action == CarContext.ACTION_NAVIGATE || intent.data?.scheme == "geo" || intent.data?.scheme == "google.navigation"
        val own = intent.component?.takeIf { it.packageName == from.info.packageName }
        val target = when {
            own != null -> connections.values.firstOrNull { it.info.service == own }
                ?: carApps.entries.firstOrNull { it.value.service == own && it.value.packageName !in settings.hiddenApps }?.let { connection(it.key) }
            isNavigate -> navConnection()
            else -> null
        }
        if (target == null) {
            notice(from.info.label, if (isNavigate) context.getString(R.string.notif_no_nav_app) else context.getString(R.string.notif_cant_open))
            return
        }
        val navIntent = if (isNavigate && intent.action != CarContext.ACTION_NAVIGATE) Intent(CarContext.ACTION_NAVIGATE, intent.data) else intent
        target.connect(navIntent)
        show(target)
    }

    override fun finish(app: CarAppConnection) {
        val id = idOf(app) ?: return
        if ((ui.screen as? CarScreen.App)?.appId == id) {
            ui.screen = CarScreen.Dashboard
            ui.spatialFullscreenAppId = null
        }
        if (ui.assistantAppId == id) ui.assistantAppId = null
        // The dashboard's map card would start it again at once. Don't start another one in its
        // place either: two apps that both finish on start would take turns forever.
        if (ui.activeNavAppId == id) ui.activeNavAppId = null
        if (navigatingApp === app) navigationEnded(app)
        visibleCount.remove(app)
        app.release()
        // Before the removal: the screen fading out recomposes on it and would otherwise bind the app again.
        finished += id
        connections.remove(id)
        if (explicitNavOverrideId == id) explicitNavOverrideId = null
        if (explicitMediaOverrideId == id) explicitMediaOverrideId = null
        if (settings.lastNavApp == app.info.packageName) settings.lastNavApp = null
        if (settings.lastMediaApp == app.info.packageName) settings.lastMediaApp = null
        // Close Spatial windows showing the finished app (explicit slots); auto slots re-resolve
        // to another app now that the finished app is excluded from activeNav/app lists.
        if (ui.spatialSlotA == id) {
            ui.spatialSlotA = Settings.SPATIAL_SLOT_NONE
            settings.spatialSlotA = Settings.SPATIAL_SLOT_NONE
        }
        if (ui.spatialSlotB == id) {
            ui.spatialSlotB = Settings.SPATIAL_SLOT_NONE
            settings.spatialSlotB = Settings.SPATIAL_SLOT_NONE
        }
        syncSpatialActiveApps()
    }

    /** The app whose trip the dashboard and the cluster show. */
    private var navigatingApp: CarAppConnection? = null

    override fun navigationStarted(app: CarAppConnection) {
        if (app.cluster) return
        // One navigation at a time, as in Android Auto: the other app is told to stop.
        connections.values.filter { it !== app && it.navigating }.forEach { it.stopNavigation() }
        navigatingApp = app
        idOf(app)?.let {
            explicitNavOverrideId = it
            ui.activeNavAppId = it
            settings.lastNavApp = app.info.packageName
        }
    }

    override fun navigationEnded(app: CarAppConnection) {
        // An app we stopped may end after the new one started: keep the new one's trip.
        if (app.cluster || navigatingApp !== app) return
        navigatingApp = null
        ui.trip = null
        ui.tripPackage = null
        onTrip?.invoke(app, null)
    }

    override fun tripUpdated(app: CarAppConnection, trip: Trip) {
        if (app.cluster) return // the main session reports the same trip
        if (navigatingApp != null && navigatingApp !== app) return
        ui.trip = trip
        ui.tripPackage = app.info.packageName
        onTrip?.invoke(app, trip)
    }

    /** The instrument cluster's session of [nav], if the app has one (FEATURE_CLUSTER). */
    private val clusterConnections = HashMap<String, CarAppConnection>()

    fun clusterConnection(nav: CarAppEntry): CarAppConnection? {
        clusterConnections[nav.id]?.let { return it }
        val info = carApps[nav.id]?.takeIf { CarAppInfo.CATEGORY_CLUSTER in it.categories } ?: return null
        return CarAppConnection(context, info, this, cluster = true).also { clusterConnections[nav.id] = it }
    }

    override fun openMicrophone(app: CarAppConnection, sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit): MicHandle? {
        // Binder thread. Car apps stay bound in the background: only one the driver sees (on screen, on the
        // dashboard's map card, in the assistant bar) or the assistant just asked to listen may open the mic.
        if (!app.shown && ui.assistantAppId?.let { connections[it] } !== app) {
            Log.w(TAG, "${app.info.packageName}: microphone refused, not on screen")
            return null
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "${app.info.packageName}: microphone refused, host RECORD_AUDIO not granted")
            permissionMissing(app, Manifest.permission.RECORD_AUDIO, host = true)
            return null
        }
        // The rail's mic and the assistant bar show when an app listens.
        val handle = microphone?.invoke(sink) { main.post { ui.listening = false }; onStopped() } ?: return null
        main.post { ui.listening = true }
        return MicHandle { handle.close(); main.post { ui.listening = false } }
    }

    /**
     * A hosted app asked for microphone/location it lacks (or AutoDeck itself lacks it): show a
     * car-screen notice with an action to open the relevant app's settings on the phone instead
     * of failing silently. Throttled per app+permission so repeated subscription retries don't spam.
     */
    override fun permissionMissing(app: CarAppConnection, permission: String, host: Boolean) {
        main.post {
            val pkg = if (host) context.packageName else app.info.packageName
            val key = "$pkg:$permission"
            val now = SystemClock.elapsedRealtime()
            val last = permissionNoticeAt[key]
            if (last != null && now - last < PERMISSION_NOTICE_THROTTLE_MS) return@post
            permissionNoticeAt[key] = now
            val mic = permission == Manifest.permission.RECORD_AUDIO
            val titleRes = when {
                mic && host -> R.string.carapp_permission_host_mic_title
                mic -> R.string.carapp_permission_mic_title
                host -> R.string.carapp_permission_host_location_title
                else -> R.string.carapp_permission_location_title
            }
            val title = if (host) context.getString(titleRes) else context.getString(titleRes, app.info.label)
            val what = context.getString(if (mic) R.string.carapp_permission_mic else R.string.carapp_permission_location)
            val body = if (host) context.getString(R.string.carapp_permission_host_body, what)
            else context.getString(R.string.carapp_permission_app_body, app.info.label, what)
            notice(
                title = title,
                text = body,
                icon = app.info.icon.takeIf { !host },
                durationMs = 8_000,
                actions = listOf(
                    context.getString(R.string.carapp_permission_open_settings) to {
                        dev.caraalink.ui.AppPermissions.openAppDetails(context, pkg)
                    },
                ),
            )
        }
    }

    // ------------------------------------------------------------------ car screen settings

    /** The car's own day/night signal, if it sent one. */
    private var carNight: Boolean? = null
    /** The head unit's driver position. */
    var rightHandDrive = false
        set(v) { field = v; applyScreenSettings() }

    /** The car's driving signal (parked or not), before the passenger-mode setting. */
    private var carDriving = false

    /** The car says it's moving (true) or parked. */
    fun carDriving(driving: Boolean) {
        carDriving = driving
        applyScreenSettings()
    }

    private val permissionNoticeAt = HashMap<String, Long>()
    private var attachResumed = false
    private var resumeJob: Job? = null

    /** The car's day/night signal changed. */
    fun carNightMode(night: Boolean) {
        carNight = night
        applyScreenSettings()
    }

    /** Applies the theme and bar position settings (also when they change during a drive). */
    private fun applyScreenSettings() {
        val prevSlotA = ui.spatialSlotA
        val prevSlotB = ui.spatialSlotB
        val prevStyle = ui.shellStyle
        val night = when (settings.carTheme) {
            Settings.THEME_DARK -> true
            Settings.THEME_LIGHT -> false
            else -> carNight ?: true
        }
        if (ui.night != night) {
            ui.night = night
            configurationChanged()
        }
        val position = settings.railPosition
        // Passenger mode lifts the driving restrictions (keyboard, list lengths, phone screen).
        ui.drivingRestricted = carDriving && !settings.ignoreDriving
        if (settings.carStyle == Settings.STYLE_MATERIAL_YOU) dev.caraalink.carapp.fauto.ui.car.loadMaterialYouPalette(context)
        ui.shellStyle = settings.carStyle
        ui.shellLayout = settings.carLayout
        ui.iconShape = settings.iconShape
        ui.darkBar = settings.darkBar
        ui.spatialGlassFrost = settings.spatialGlassFrost
        val slotA = settings.spatialSlotA
        var slotB = settings.spatialSlotB
        // Explicit duplicates are impossible: keep slot A's explicit choice and clear B.
        if (slotA != Settings.SPATIAL_SLOT_NONE && slotA != Settings.SPATIAL_SLOT_AUTO && slotB == slotA) {
            slotB = Settings.SPATIAL_SLOT_NONE
            settings.spatialSlotB = Settings.SPATIAL_SLOT_NONE
        }
        ui.spatialSlotA = slotA
        ui.spatialSlotB = slotB
        ui.spatialSplit = settings.spatialSplit
        val spatialStyle = settings.carStyle == Settings.STYLE_SPATIAL
        val onSpatialDashboard = spatialStyle && ui.screen == CarScreen.Dashboard
        if (ui.spatialPickerSlot != null && !onSpatialDashboard) ui.spatialPickerSlot = null
        if (ui.spatialFullscreenPendingAppId != null && !onSpatialDashboard) ui.spatialFullscreenPendingAppId = null
        if (!spatialStyle) ui.spatialFullscreenAppId = null
        val wallpaper = settings.wallpaper
        if (wallpaper != ui.wallpaper || (wallpaper == Settings.WALLPAPER_CUSTOM && ui.wallpaperImage == null)) {
            ui.wallpaper = wallpaper
            ui.wallpaperImage = null
            if (wallpaper == Settings.WALLPAPER_CUSTOM) scope.launch {
                ui.wallpaperImage = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { android.graphics.BitmapFactory.decodeFile(java.io.File(context.filesDir, Settings.WALLPAPER_FILE).path) }.getOrNull()
                }
            }
        }
        ui.driverOnRight = rightHandDrive
        ui.railOnRight = when (position) {
            Settings.RAIL_LEFT -> false
            Settings.RAIL_RIGHT -> true
            else -> rightHandDrive
        }
        ui.railAutoHide = settings.railAutoHide
        ui.homeMapMusicDefault = settings.homeMapMusicDefault
        ui.musicWidgetSize = settings.musicWidgetSize
        if (ui.spatialSlotA != prevSlotA || ui.spatialSlotB != prevSlotB || ui.shellStyle != prevStyle) {
            // Window slots/style changed: the window selection becomes the source of truth again.
            explicitNavOverrideId = null
            explicitMediaOverrideId = null
        }
        syncSpatialActiveApps()
    }

    // Explicit app selections (opening a rail/launcher/fullscreen app, choose-home-nav, an app
    // starting navigation) win over the Spatial window sync until the windows themselves change.
    private var explicitNavOverrideId: String? = null
    private var explicitMediaOverrideId: String? = null

    /**
     * Spatial window apps are the source of truth for the active media/navigation selection:
     * the rail tabs, voice/transport references and last-used settings follow the first resolved
     * Spatial window of each kind (slot 0 then slot 1 display order). No-op on other styles and
     * loop-safe: lastMediaApp/lastNavApp are not listened to by settingsListener. Finished apps
     * and their windows are never selected, and an explicit selection for a kind is not
     * overwritten by a background sync.
     */
    private fun syncSpatialActiveApps(skipNav: Boolean = false, skipMedia: Boolean = false) {
        if (ui.shellStyle != Settings.STYLE_SPATIAL) {
            media.setTargetPackage(null)
            return
        }
        val windows = spatialResolvedWindows(ui).filter { it.app.id !in finished }
        if (!skipNav) {
            fun isNavEntry(e: CarAppEntry?): Boolean =
                e != null && (e.isNav || e.kind == CarAppKind.PROJECTED || e.kind == CarAppKind.OFFLINE_MAP)
            val override = explicitNavOverrideId?.takeIf { isNavEntry(ui.app(it)) && it !in finished }
            if (explicitNavOverrideId != null && override == null) explicitNavOverrideId = null
            if (override != null) {
                if (ui.activeNavAppId != override) ui.activeNavAppId = override
            } else {
                val navWindow = windows.firstOrNull { it.app.isNav }?.app
                if (navWindow != null) {
                    if (ui.activeNavAppId != navWindow.id) ui.activeNavAppId = navWindow.id
                    if (settings.lastNavApp != navWindow.packageName) settings.lastNavApp = navWindow.packageName
                } else {
                    val validActive = ui.app(ui.activeNavAppId)?.takeIf { isNavEntry(it) && it.id !in finished }
                    if (validActive == null) {
                        val fallback = ui.apps.firstOrNull { isNavEntry(it) && it.id !in finished }
                        ui.activeNavAppId = fallback?.id
                        if (fallback != null) {
                            if (settings.lastNavApp != fallback.packageName) settings.lastNavApp = fallback.packageName
                        } else if (appsLoaded && settings.lastNavApp != null &&
                            ui.apps.none { it.packageName == settings.lastNavApp && it.id !in finished }
                        ) {
                            settings.lastNavApp = null
                        }
                    }
                }
            }
        }
        if (!skipMedia) {
            val override = explicitMediaOverrideId?.takeIf { ui.app(it)?.kind == CarAppKind.MEDIA && it !in finished }
            if (explicitMediaOverrideId != null && override == null) explicitMediaOverrideId = null
            if (override != null) {
                if (ui.activeMediaAppId != override) ui.activeMediaAppId = override
            } else {
                val mediaWindow = windows.firstOrNull { it.app.kind == CarAppKind.MEDIA }?.app
                if (mediaWindow != null) {
                    if (ui.activeMediaAppId != mediaWindow.id) ui.activeMediaAppId = mediaWindow.id
                    if (settings.lastMediaApp != mediaWindow.packageName) settings.lastMediaApp = mediaWindow.packageName
                } else {
                    val validActive = ui.app(ui.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA && it.id !in finished }
                    if (validActive == null) {
                        val fallback = ui.apps.firstOrNull { it.kind == CarAppKind.MEDIA && it.id !in finished }
                        ui.activeMediaAppId = fallback?.id
                        if (fallback != null) {
                            if (settings.lastMediaApp != fallback.packageName) settings.lastMediaApp = fallback.packageName
                        } else if (appsLoaded && media.carApps.value.isNotEmpty() && settings.lastMediaApp != null &&
                            ui.apps.none { it.kind == CarAppKind.MEDIA && it.packageName == settings.lastMediaApp && it.id !in finished }
                        ) {
                            settings.lastMediaApp = null
                        }
                    }
                }
            }
        }
        media.setTargetPackage(spatialActiveMediaPackage())
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "car_theme", "rail_position", "rail_auto_hide", "car_style", "car_layout", "dark_bar", "ignore_driving", "home_map_music_default", "music_widget_size", "icon_shape", "spatial_glass_frost", "spatial_slot_a", "spatial_slot_b", "spatial_split" -> main.post { applyScreenSettings() }
            "wallpaper" -> main.post { ui.wallpaper = ""; applyScreenSettings() }
            // Apps shown or hidden, reordered or preferred on the map card: apply from the cached
            // scan at once instead of querying the package manager again.
            "hidden_apps", "phone_screen", "assistant_pkg", "app_order", "home_nav" -> main.post { applyApps(lastFound, lastMessaging) }
            "icon_pack" -> main.post { refreshApps() }
        }
    }

    // ------------------------------------------------------------------ apps

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshApps()
    }

    /** Routes notification-listener messages to this runtime's notice/history state. */
    private fun installNotificationSink() {
        CarNotificationListener.sink = { m ->
            if (!m.group || settings.groupMessages) {
                remember(m.title, m.text, m.icon, m.actions, sourceLabel = m.appLabel, sourceIcon = m.appIcon)
                if (settings.messageBanners) notice(m.title, m.text, m.icon, 10_000, m.actions, message = true, sourceLabel = m.appLabel, sourceIcon = m.appIcon)
                if (settings.readMessagesAloud) m.announce()
            }
        }
    }

    fun start() {
        val first = running.isEmpty()
        running += this
        // Messages, directions and now playing all need the listener bound: enable its component
        // only while a runtime is alive, so the system doesn't keep our process bound afterwards.
        if (first) CarNotificationListener.enable(context)
        installNotificationSink()
        seedNotificationHistory()
        scope.launch { CarNotificationListener.changes.collect { seedNotificationHistory() } }
        applyScreenSettings()
        settings.registerListener(settingsListener)
        refreshApps()
        ContextCompat.registerReceiver(
            context,
            packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch { media.carApps.collectLatest { refreshApps() } }
        scope.launch { watchCalls() }
        scope.launch { watchDashboardInfo() }
        scope.launch {
            CarNotificationListener.guidance.collect { g ->
                // A navigation app hosted on the car screen shows its own guidance.
                // Suppress the "navigating on the phone" card for an app we host on the car screen
                // (a car navigation app, or a projected app): its guidance shows in its own car UI.
                val shown = g?.takeUnless { p -> ui.apps.any { (it.kind == CarAppKind.NAVIGATION || it.kind == CarAppKind.PROJECTED) && it.packageName == p.packageName } }
                ui.phoneGuidance = shown
                onPhoneGuidance?.invoke(shown)
            }
        }
        scope.launch {
            media.playback.collectLatest { p ->
                ui.nowPlaying = p?.let {
                    NowPlaying(mediaId(it.packageName), it.title, listOf(it.artist, it.album).filter { s -> s.isNotBlank() }.joinToString(" · "),
                        it.art, it.playing, it.positionMs, it.durationMs, it.sampledAtMs)
                }
                if (p != null && ui.activeMediaAppId == null) {
                    ui.activeMediaAppId = mediaId(p.packageName)
                    syncSpatialActiveApps()
                }
            }
        }
    }

    /** Fills the notification centre from conversations already present when access is granted. */
    private fun seedNotificationHistory() {
        if (seededHistory || seedingHistory || !CarNotificationListener.accessGranted(context)) return
        val listener = CarNotificationListener.instance ?: return
        seedingHistory = true
        scope.launch {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { listener.conversations() }.getOrNull()
            }
            main.post {
                seedingHistory = false
                if (loaded == null) return@post
                seededHistory = true
                // conversations() is newest first; add oldest first so history[0] ends up newest.
                loaded.take(10).reversed().forEach { c ->
                    val last = c.messages.lastOrNull() ?: return@forEach
                    if (last.fromUser) return@forEach
                    listener.markSeen(c)
                    val actions = buildList<Pair<String, () -> Unit>> {
                        add(context.getString(R.string.msg_action_read_aloud) to { listener.readAloud(c) })
                        c.markRead?.let { pi ->
                            add(context.getString(R.string.msg_action_mark_read) to {
                                runCatching { pi.send() }
                                Unit
                            })
                        }
                    }
                    val title = if (last.sender.isNotEmpty() && last.sender != c.title) "${c.title} · ${last.sender}" else c.title.ifEmpty { c.appLabel }
                    remember(title, last.text, c.icon, actions, unseen = false, sourceLabel = c.appLabel, sourceIcon = c.appIcon)
                }
            }
        }
    }

    fun stop() {
        navPlaceGeneration++
        navPlaceJob?.cancel()
        navPlaceJob = null
        running.remove(this)
        runCatching { context.unregisterReceiver(packageReceiver) }
        runCatching { settings.unregisterListener(settingsListener) }
        // Every teardown step is isolated: one failing release must not skip the others.
        runCatching { connections.values.toList().forEach { runCatching { it.release() } } }
        runCatching { connections.clear() }
        runCatching { finished.clear() }
        explicitNavOverrideId = null
        explicitMediaOverrideId = null
        runCatching { clusterConnections.values.toList().forEach { runCatching { it.release() } } }
        runCatching { clusterConnections.clear() }
        runCatching { voiceAssistant?.release() }
        voiceAssistant = null
        resumeJob?.cancel()
        resumeJob = null
        permissionNoticeAt.clear()
        carSpeedMps = null
        carAccelerometer = null
        carGyroscope = null
        runCatching { ui.assistantVoice = false }
        // Ending the car screen must silence media too, not just drop the controllers.
        runCatching { if (ownsMedia) media.release() else media.pauseAll() }
        val remaining = running.lastOrNull()
        if (remaining != null) {
            // Another runtime is still active: hand the notification sink (and speech) back to it.
            runCatching { remaining.installNotificationSink() }
        } else {
            // Last runtime gone: clear the sink, free the listener's speech engine, then ask the
            // live service to unbind (keeps notification access granted; next runtime rebinds
            // without disabling the component, which revokes access on some OEM ROMs).
            runCatching { CarNotificationListener.sink = null }
            runCatching { CarNotificationListener.instance?.stopSpeaking() }
            runCatching { CarNotificationListener.instance?.shutdown() }
            runCatching { CarNotificationListener.disable() }
            runCatching { dev.caraalink.carapp.templates.clearTemplateIconCache() }
        }
    }

    /** Rescans car apps (package manager work and icons on a background thread). */
    fun refreshApps() {
        val pack = settings.iconPack
        val mediaPackages = media.carApps.value.map { it.packageName }
        scope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val found = dev.caraalink.carapp.CarAppCatalog.query(context)
                val messaging = AndroidAutoApps.messagingApps(context)
                val packages = found.map { it.packageName } + mediaPackages + messaging.map { it.packageName }
                var monotone = true
                val overrides = when (pack) {
                    Settings.ICON_PACK_AYAN -> {
                        // Ayan for app icons; apps missing from Ayan fall back to Arcticons line icons,
                        // then to the system adaptive <monochrome> layer so the grid stays monochrome.
                        val ayan = dev.caraalink.carapp.AyanIcons.loadIcons(context, packages)
                        val rest = packages.filter { it !in ayan }
                        val arctic = dev.caraalink.carapp.ArcticonsIcons.loadIcons(context, rest)
                        val remaining = rest.filter { it !in arctic }
                        ayan + arctic + dev.caraalink.carapp.AyanIcons.loadSystemMonochrome(context, remaining)
                    }
                    Settings.ICON_PACK_ARCTICONS -> {
                        val arctic = dev.caraalink.carapp.ArcticonsIcons.loadIcons(context, packages)
                        val remaining = packages.filter { it !in arctic }
                        arctic + dev.caraalink.carapp.AyanIcons.loadSystemMonochrome(context, remaining)
                    }
                    Settings.ICON_PACK_SYSTEM -> {
                        monotone = false
                        // "Telegram AA" is a companion app for Telegram notifications; use Telegram's
                        // installed icon for it in standard mode too, not its generic bubble icon.
                        val telegram = runCatching {
                            dev.caraalink.carapp.AppIcons.load(context, "org.telegram.messenger", 192)
                        }.getOrNull()
                        if (telegram != null) mapOf("dev.matthew.aamessagebridge" to telegram) else emptyMap()
                    }
                    else -> { monotone = false; dev.caraalink.carapp.IconPackCatalog.loadIcons(context, pack, packages) }
                }
                val builtins = dev.caraalink.carapp.ArcticonsIcons.builtinIcons(context)
                ScanResult(found, messaging, overrides, builtins, monotone)
            }
            lastFound = result.found
            lastMessaging = result.messaging
            if (settings.iconPack == pack) {
                iconPackOverrides = result.overrides
                builtinArcticons = result.builtins
                monotonePack = result.monotone
            }
            applyApps(lastFound, lastMessaging)
        }
    }

    private data class ScanResult(
        val found: List<CarAppInfo>,
        val messaging: List<PhoneApp>,
        val overrides: Map<String, Bitmap>,
        val builtins: Map<String, Bitmap>,
        val monotone: Boolean,
    )

    /** Chooses a launcher icon pack: built-in Arcticons, system icons or an installed pack. */
    fun chooseIconPack(packId: String) {
        if (packId != Settings.ICON_PACK_SYSTEM) settings.lastCustomIconPack = packId
        if (settings.iconPack != packId) settings.iconPack = packId
    }

    /** The key [Settings.appOrder] / [Settings.hiddenApps] use for an entry. */
    fun appKey(entry: CarAppEntry): String = if (entry.packageName == context.packageName) entry.id else entry.packageName

    /** Shows or hides an app on the car launcher (the built-in apps work by their id). */
    fun setAppHidden(entry: CarAppEntry, hidden: Boolean) {
        val key = appKey(entry)
        val next = settings.hiddenApps.toMutableSet()
        if (hidden) next += key else next -= key
        settings.hiddenApps = next
        applyApps(lastFound, lastMessaging)
    }

    /** Moves an app [delta] positions in the launcher order (-1 up, +1 down). */
    fun moveApp(entry: CarAppEntry, delta: Int) {
        val keys = ui.availableApps.map { appKey(it) }.toMutableList()
        val from = keys.indexOf(appKey(entry))
        val to = from + delta
        if (from < 0 || to !in keys.indices) return
        keys[from] = keys[to].also { keys[to] = keys[from] }
        settings.appOrder = keys
        applyApps(lastFound, lastMessaging)
    }

    /** Chooses the navigation app on the dashboard's map card. */
    fun chooseHomeNav(entry: CarAppEntry) {
        settings.homeNavApp = entry.packageName
        settings.lastNavApp = entry.packageName
        ui.activeNavAppId = entry.id
        explicitNavOverrideId = entry.id
    }

    private fun applyApps(found: List<CarAppInfo>, messaging: List<PhoneApp>) {
        val assistantPkg = assistantPackage()
        carApps.clear()
        val all = ArrayList<CarAppEntry>()
        val useArctic = monotonePack
        for (app in found) {
            val id = carId(app)
            carApps[id] = app
            val kind = when {
                app.isNavigation -> CarAppKind.NAVIGATION
                app.packageName == assistantPkg -> CarAppKind.ASSISTANT
                else -> CarAppKind.TEMPLATED
            }
            val override = iconPackOverrides[app.packageName]
            all += CarAppEntry(id, app.packageName, app.label, override ?: app.icon, kind, monochromeIcon = useArctic && override != null)
        }
        for (m in media.carApps.value) {
            // An app that has a car UI of its own is shown once, as that.
            if (all.any { it.packageName == m.packageName }) continue
            val override = iconPackOverrides[m.packageName]
            all += CarAppEntry(mediaId(m.packageName), m.packageName, m.label, override ?: m.icon, CarAppKind.MEDIA, monochromeIcon = useArctic && override != null)
        }
        // Built in, like Android Auto's: calls and the car-side settings. With the standard icon
        // option they keep their original car glyphs; custom packs use the bundled Arcticons set.
        val standardIcons = settings.iconPack == Settings.ICON_PACK_SYSTEM
        fun builtin(key: String, fallback: Int): Pair<Bitmap?, Boolean> {
            val arctic = if (standardIcons) null else builtinArcticons[key]
            return if (arctic != null) arctic to true else builtinIcon(fallback) to false
        }
        builtin("phone", R.drawable.ic_car_phone).let { (icon, arctic) ->
            all += CarAppEntry(PHONE_ID, context.packageName, context.getString(R.string.setup_app_entry_phone), icon, CarAppKind.PHONE, monochromeIcon = arctic)
        }
        builtin("settings", R.drawable.ic_car_settings).let { (icon, arctic) ->
            all += CarAppEntry(SETTINGS_ID, context.packageName, context.getString(R.string.setup_app_entry_settings), icon, CarAppKind.SETTINGS, monochromeIcon = arctic)
        }
        builtin("notifications", R.drawable.ic_car_notifications).let { (icon, arctic) ->
            all += CarAppEntry(NOTIFICATIONS_ID, context.packageName, context.getString(R.string.setup_app_entry_notifications), icon, CarAppKind.NOTIFICATIONS, monochromeIcon = arctic)
        }
        for (m in messaging) {
            if (all.any { it.packageName == m.packageName }) continue
            val override = iconPackOverrides[m.packageName]
            all += CarAppEntry(messagingId(m.packageName), m.packageName, m.label, override ?: m.icon, CarAppKind.MESSAGING, monochromeIcon = useArctic && override != null)
        }
        // The order chosen in settings first, then alphabetical.
        val order = settings.appOrder.withIndex().associate { (i, k) -> k to i }
        all.sortWith(compareBy<CarAppEntry>({ order[appKey(it)] ?: Int.MAX_VALUE }, { it.label.lowercase() }))
        ui.availableApps.clear()
        ui.availableApps.addAll(all)
        val hidden = settings.hiddenApps
        val entries = all.filterNot { appKey(it) in hidden }.toMutableList()
        // Not an app, so outside the user's order: always last, like Android Auto's "Exit".
        if (exitToCar != null) {
            val exitArctic = if (standardIcons) null else builtinArcticons["exit"]
            entries += CarAppEntry(EXIT_ID, context.packageName, context.getString(R.string.dash_menu_exit_to_car),
                exitArctic ?: builtinIcon(R.drawable.ic_car_exit), CarAppKind.EXIT, monochromeIcon = exitArctic != null)
        }
        ui.apps.clear()
        ui.apps.addAll(entries)
        val recentBefore = ui.recentAppIds.toList()
        ui.recentAppIds.removeAll { id -> ui.apps.none { it.id == id && it.kind != CarAppKind.EXIT } }
        if (ui.recentAppIds.toList() != recentBefore) settings.recentApps = ui.recentAppIds.toList()
        // Restore the preferred map and media app, so the dashboard isn't empty. While the current one
        // is still visible keep it (e.g. navigation is in progress).
        val nav = entries.filter { it.isNav && it.id !in finished }
        if (ui.activeNavAppId == null || nav.none { it.id == ui.activeNavAppId }) {
            val preferred = settings.lastNavApp ?: settings.homeNavApp
            ui.activeNavAppId = (
                nav.firstOrNull { it.packageName == preferred }
                    ?: nav.firstOrNull()
                )?.id
        }
        if (ui.activeMediaAppId == null || ui.activeMediaAppId in finished || entries.none { it.id == ui.activeMediaAppId }) {
            ui.activeMediaAppId = entries.firstOrNull {
                it.kind == CarAppKind.MEDIA && it.id !in finished && it.packageName == settings.lastMediaApp
            }?.id
        }
        val currentScreen = ui.screen
        if (ui.shellStyle == Settings.STYLE_SPATIAL && currentScreen is CarScreen.App && ui.app(currentScreen.appId) == null) {
            ui.screen = CarScreen.Dashboard
            ui.spatialFullscreenAppId = null
        }
        appsLoaded = true
        syncSpatialActiveApps()
    }

    /** The weather (every 30 minutes) and the next calendar event (every 5), for the rail and the dashboard. */
    private suspend fun watchDashboardInfo() {
        var lastWeather = 0L
        while (true) {
            val now = System.currentTimeMillis()
            if (!settings.showWeather) ui.weather = null
            else if (now - lastWeather > 30 * 60_000) {
                val where = carLocation ?: DashboardInfo.phoneLocation(context)
                if (where != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DashboardInfo.weather(where) }?.let { ui.weather = it; lastWeather = now }
                }
            }
            ui.nextEvent = if (settings.showCalendar)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DashboardInfo.nextEvent(context) } else null
            kotlinx.coroutines.delay(5 * 60_000)
        }
    }

    /** Navigates to [place] in the car's navigation app (geo: query), or false without one. */
    fun navigateTo(place: String): Boolean {
        val nav = ui.navApp() ?: return false
        val conn = connection(nav.id) ?: return false
        val homeLabel = context.getString(R.string.nav_place_home)
        val workLabel = context.getString(R.string.nav_place_work)
        // A newer navigate request (or stop) makes any pending place watcher stale.
        navPlaceJob?.cancel()
        navPlaceJob = null
        val generation = ++navPlaceGeneration

        val existingTemplate = conn.template
        val readyTemplate = if (conn.status == dev.caraalink.carapp.CarAppConnection.Status.READY) existingTemplate else null
        val readyClicks = readyTemplate?.let { TemplateClickables.extract(it) }.orEmpty()
        val currentMatch = if (conn.info.isNavigation && readyTemplate != null) {
            readyClicks.firstOrNull { NavPlaceMatcher.matches(it.label, place, homeLabel, workLabel) }
        } else null

        navDebugReset(
            "navigateTo place='$place' navId=${nav.id} status=${conn.status} isNav=${conn.info.isNavigation} " +
                "template=${existingTemplate?.javaClass?.simpleName} templateId=${conn.templateId} " +
                "labels=${navLabelsWithMatch(existingTemplate, place, homeLabel, workLabel)}"
        )

        if (conn.info.isNavigation && currentMatch != null && readyTemplate != null) {
            // The app already shows the matching saved place (e.g. "My places" open on the
            // dashboard map card). Do NOT send ACTION_NAVIGATE: onNewIntent races the old
            // template and can navigate to the wrong screen. Just show the app fullscreen and
            // let the watcher click the settled current template's row.
            Log.d(TAG, "nav place: current template already matches '${currentMatch.label}' for '$place'")
            navDebug("navigateTo branch: current template matches '${currentMatch.label}' -> skip ACTION_NAVIGATE")
            ui.activeNavAppId = nav.id
            showApp(nav.id)
            navPlaceJob = scope.launch {
                try {
                    watchNavPlace(conn, place, homeLabel, workLabel, generation, staleTemplate = null, initialMatch = currentMatch)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "nav place watcher failed: $e")
                }
            }
            return true
        }

        val staleTemplate = existingTemplate
        navDebug("navigateTo branch: no current match -> send ACTION_NAVIGATE stale=${staleTemplate?.javaClass?.simpleName}")
        val uri = "geo:0,0?q=" + android.net.Uri.encode(place)
        conn.connect(Intent(CarContext.ACTION_NAVIGATE).setData(android.net.Uri.parse(uri)))
        ui.activeNavAppId = nav.id
        showApp(nav.id)
        if (conn.info.isNavigation) {
            navPlaceJob = scope.launch {
                try {
                    watchNavPlace(conn, place, homeLabel, workLabel, generation, staleTemplate, initialMatch = null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "nav place watcher failed: $e")
                }
            }
        }
        return true
    }

    private var navPlaceJob: Job? = null
    private var navPlaceGeneration = 0

    private fun navDebug(msg: String) {
        runCatching { java.io.File(context.filesDir, NAV_DEBUG_FILE).appendText("${System.currentTimeMillis()} $msg\n") }
    }

    private fun navDebugReset(msg: String) {
        runCatching { java.io.File(context.filesDir, NAV_DEBUG_FILE).writeText("${System.currentTimeMillis()} $msg\n") }
    }

    private fun navLabels(template: Template?): String =
        if (template == null) "[]" else runCatching {
            TemplateClickables.extract(template).joinToString(prefix = "[", postfix = "]") { it.label }
        }.getOrElse { "[extract-error:$it]" }

    private fun navLabelsWithMatch(template: Template?, place: String, homeLabel: String, workLabel: String): String =
        if (template == null) "[]" else runCatching {
            TemplateClickables.extract(template).joinToString(prefix = "[", postfix = "]") { item ->
                "${item.label}->${NavPlaceMatcher.matches(item.label, place, homeLabel, workLabel)}"
            }
        }.getOrElse { "[extract-error:$it]" }

    private suspend fun watchNavPlace(
        conn: CarAppConnection,
        place: String,
        homeLabel: String,
        workLabel: String,
        generation: Int,
        staleTemplate: Template?,
        initialMatch: ClickableItem?,
    ) {
        val navId = idOf(conn) ?: return
        fun alive() = generation == navPlaceGeneration && !conn.isReleased &&
            conn.status == dev.caraalink.carapp.CarAppConnection.Status.READY && connections[navId] === conn
        navDebug(
            "watch start place='$place' currentPath=${initialMatch != null} initialMatch=${initialMatch?.label} " +
                "stale=${staleTemplate?.javaClass?.simpleName} status=${conn.status} template=${conn.template?.javaClass?.simpleName} " +
                "id=${conn.templateId} labels=${navLabels(conn.template)}"
        )

        if (initialMatch == null) {
            // Wait for the app's reply to the geo intent; skip the stale template that was on
            // screen before the intent so old rows/actions aren't clicked.
            val found = withTimeoutOrNull(NAV_PLACE_WAIT_MS) {
                snapshotFlow { conn.template }
                    .filterNotNull()
                    .onEach { navDebug("place-wait template=${it.javaClass.simpleName} id=${conn.templateId} labels=${navLabels(it)}") }
                    .let { flow -> if (staleTemplate != null) flow.dropWhile { it === staleTemplate } else flow }
                    .mapNotNull { template ->
                        val match = TemplateClickables.extract(template)
                            .firstOrNull { NavPlaceMatcher.matches(it.label, place, homeLabel, workLabel) }
                        if (match != null) template else null
                    }
                    .first()
            }
            if (found == null) {
                navDebug("place-wait timeout: no saved place matched '$place' within ${NAV_PLACE_WAIT_MS} ms")
                Log.d(TAG, "nav place: no saved place matched '$place' within ${NAV_PLACE_WAIT_MS} ms")
                return
            }
            navDebug("place-wait result template=${found.javaClass.simpleName} id=${conn.templateId}")
        }

        // Let the fullscreen switch/new screen settle, then re-resolve the matching clickable
        // from the template present right before the click: a refresh or transition during the
        // delay must not leave us clicking a stale delegate.
        delay(NAV_PLACE_SETTLE_MS)
        navDebug(
            "place-settle done: alive=${alive()} status=${conn.status} template=${conn.template?.javaClass?.simpleName} " +
                "id=${conn.templateId} labels=${navLabels(conn.template)}"
        )
        if (!alive()) return
        val template = conn.template ?: return
        val item = TemplateClickables.extract(template)
            .firstOrNull { NavPlaceMatcher.matches(it.label, place, homeLabel, workLabel) }
        navDebug(
            "place-re-resolve: found=${item?.label} delegate=${item?.delegate != null} " +
                "template=${template.javaClass.simpleName} id=${conn.templateId} labels=${navLabels(template)}"
        )
        if (item == null) {
            navDebug("place-re-resolve: matching place disappeared before click")
            Log.d(TAG, "nav place: matching place disappeared before click")
            return
        }
        if (item.delegate.isParkedOnly && driving) {
            navDebug("place skip parked-only '${item.label}' while driving")
            Log.d(TAG, "nav place: '${item.label}' is parked-only while driving")
            notice(context.getString(R.string.notif_parked_only_title), context.getString(R.string.notif_parked_only_text))
            return
        }
        if (!alive()) return
        val clickedTemplate = template
        val clickedId = conn.templateId
        navDebug("place click attempt label='${item.label}' template=${template.javaClass.simpleName} id=$clickedId delegate=${item.delegate}")
        conn.click(item.delegate)
        Log.d(TAG, "nav place: clicked '${item.label}' for '$place'")

        // Wait for a screen after the one the place was clicked on: a refresh of the old screen
        // (same templateId) must not immediately trigger a stale route-start action.
        val startFound = withTimeoutOrNull(NAV_ROUTE_START_WAIT_MS) {
            snapshotFlow { conn.template to conn.templateId }
                .filter { it.first != null }
                .onEach { (t, id) ->
                    navDebug("route-wait template=${t?.javaClass?.simpleName} id=$id labels=${navLabels(t)}")
                }
                .dropWhile { (t, id) -> t === clickedTemplate && id == clickedId }
                .filter { (_, id) -> clickedId == null || id != clickedId }
                .mapNotNull { (t, id) ->
                    val current = t ?: return@mapNotNull null
                    val hasStart = TemplateClickables.extract(current)
                        .any { NavPlaceMatcher.isRouteStart(it.label) }
                    if (hasStart) current to id else null
                }
                .first()
        }
        if (startFound == null) {
            navDebug("route-wait timeout after ${NAV_ROUTE_START_WAIT_MS} ms")
            Log.d(TAG, "nav place: no route-start action within ${NAV_ROUTE_START_WAIT_MS} ms")
            return
        }
        val (startTemplate, startId) = startFound
        navDebug("route-wait startFound template=${startTemplate.javaClass.simpleName} id=$startId labels=${navLabels(startTemplate)}")

        // The route-preview template can arrive before the app has finished switching to it:
        // wait for it to settle, then re-resolve the route-start clickable from the current
        // template and make sure it is still the route preview (not the old matched screen).
        delay(NAV_ROUTE_SETTLE_MS)
        navDebug(
            "route-settle done: alive=${alive()} status=${conn.status} template=${conn.template?.javaClass?.simpleName} " +
                "id=${conn.templateId} labels=${navLabels(conn.template)}"
        )
        if (!alive()) return
        val currentTemplate = conn.template ?: return
        val currentId = conn.templateId
        if (currentTemplate === clickedTemplate || (clickedId != null && currentId == clickedId)) {
            navDebug("route-settle: reverted to old screen template=${currentTemplate.javaClass.simpleName} id=$currentId")
            Log.d(TAG, "nav place: route-start screen reverted before click")
            return
        }
        if (currentTemplate !== startTemplate && (startId == null || currentId != startId)) {
            navDebug("route-settle: screen changed template=${currentTemplate.javaClass.simpleName} id=$currentId startId=$startId")
            Log.d(TAG, "nav place: route-start screen changed before click")
            return
        }
        val start = TemplateClickables.extract(currentTemplate)
            .firstOrNull { NavPlaceMatcher.isRouteStart(it.label) }
        navDebug(
            "route-re-resolve: found=${start?.label} delegate=${start?.delegate != null} " +
                "template=${currentTemplate.javaClass.simpleName} id=$currentId labels=${navLabels(currentTemplate)}"
        )
        if (start == null) {
            navDebug("route-re-resolve: route-start action disappeared before click")
            Log.d(TAG, "nav place: route-start action disappeared before click")
            return
        }
        if (start.delegate.isParkedOnly && driving) {
            navDebug("route skip parked-only '${start.label}' while driving")
            Log.d(TAG, "nav place: route-start action '${start.label}' is parked-only while driving")
            return
        }
        if (!alive()) return
        navDebug("route click attempt label='${start.label}' template=${currentTemplate.javaClass.simpleName} id=$currentId delegate=${start.delegate}")
        conn.click(start.delegate)
        Log.d(TAG, "nav place: clicked route start '${start.label}'")

        // Temporary: watch what the app sends for a few seconds after the programmatic
        // route-start click (does navigation start, does it bounce back to places, ...).
        navDebug("post-route-click watch start template=${conn.template?.javaClass?.simpleName} id=${conn.templateId}")
        withTimeoutOrNull(NAV_POST_CLICK_WATCH_MS) {
            snapshotFlow { conn.template to conn.templateId }
                .distinctUntilChanged()
                .onEach { (t, id) ->
                    navDebug("post-route-click template=${t?.javaClass?.simpleName} id=$id labels=${navLabels(t)}")
                }
                .collect { }
        }
        navDebug("post-route-click watch end template=${conn.template?.javaClass?.simpleName} id=${conn.templateId} labels=${navLabels(conn.template)}")
    }

    /** A geo: link for the standalone navigation app to open as soon as it is on the car screen. */
    @Volatile var pendingNavigateUri: String? = null

    /** Phone calls for the car's call card: polled, as no telephony listener needs fewer permissions. */
    private suspend fun watchCalls() {
        var since = 0L
        var last = TelephonyManager.CALL_STATE_IDLE
        while (true) {
            val state = Calls.state(context)
            if (state != last) {
                since = System.currentTimeMillis()
                // Just connected: switch off whatever route Android picked (see Calls.useSpeaker).
                if (state == TelephonyManager.CALL_STATE_OFFHOOK && settings.autoSpeakerOnCall) Calls.useSpeaker(context)
                // Call over: hand the route back, or the next call (and this app's own voice audio) stays on the loudspeaker.
                if (state == TelephonyManager.CALL_STATE_IDLE) Calls.releaseSpeaker(context)
                last = state
            }
            val name = CarNotificationListener.caller.value
            val call = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> CarCall(ringing = true, name = name ?: context.getString(R.string.phone_incoming_call), sinceMs = since)
                TelephonyManager.CALL_STATE_OFFHOOK -> CarCall(ringing = false, name = name ?: context.getString(R.string.phone_call_fallback_name), sinceMs = since)
                else -> null
            }
            if (call != ui.call) ui.call = call
            kotlinx.coroutines.delay(if (state == TelephonyManager.CALL_STATE_IDLE) 1_500 else 500)
        }
    }

    /**
     * The real car presentation attached. Resumes the last media app when the setting is on
     * (once per runtime attach).
     */
    fun onCarAttached() {
        if (attachResumed) return
        attachResumed = true
        if (settings.resumeMedia) resumeMedia()
    }

    /**
     * Starts the last media app playing again (the "resume music" setting). Leaves whatever is
     * currently playing alone; never picks an app the user did not last use in the car.
     */
    fun resumeMedia() {
        if (!settings.resumeMedia) return
        resumeJob?.cancel()
        resumeJob = scope.launch {
            // The app list and the media apps come in asynchronously: give them a moment.
            delay(1_500)
            // Spatial window sync or the user may have changed the setting/selection while we waited,
            // so read and validate lastMediaApp only after the delay, polling until media discovery
            // has listed it (or the window expires).
            val deadline = SystemClock.elapsedRealtime() + 5_000L
            var target: MediaApp? = null
            while (true) {
                if (!settings.resumeMedia) return@launch
                // Something is already playing (possibly another app): don't switch it.
                if (media.playback.value?.playing == true) return@launch
                val pkg = settings.lastMediaApp ?: return@launch
                val activePkg = media.activeApp?.packageName
                // The user already selected a different media app: respect the current selection.
                if (activePkg != null && activePkg != pkg) return@launch
                val found = media.carApps.value.firstOrNull { it.packageName == pkg }
                if (found != null) {
                    target = found
                    break
                }
                if (SystemClock.elapsedRealtime() >= deadline) return@launch
                delay(250)
            }
            val app = target ?: return@launch
            if (settings.lastMediaApp != app.packageName) return@launch
            media.select(app)
            // A play before the app is connected is dropped (playPause then only connects).
            val waitMs = 10_000L
            if (!media.awaitConnection(waitMs)) {
                val line = "resume music: ${app.label} wasn't ready, not playing (waited up to ${waitMs / 1_000} s)"
                Log.w(TAG, line)
                return@launch
            }
            if (!media.isTransportPlaying()) media.playPause()
        }
    }

    /** How [Settings.appOrder] names an entry: its package, or its id for AARE's own apps. */
    private fun orderKey(e: CarAppEntry) = if (e.packageName == context.packageName) e.id else e.packageName

    private fun builtinIcon(res: Int) = ContextCompat.getDrawable(context, res)?.toBitmap(192, 192)

    /** Packages of the navigation apps hosted on the car screen. */
    fun navigationPackages(): Set<String> = carApps.values.filter { it.isNavigation }.mapTo(HashSet()) { it.packageName }

    /** The connection for a car app entry, created on first use. */
    fun connection(id: String): CarAppConnection? {
        finished.remove(id)
        connections[id]?.let { return it }
        val info = carApps[id] ?: return null
        return CarAppConnection(context, info, this).also { connections[id] = it }
    }

    /** The connection the car screen draws: like [connection], but doesn't start an app that finished itself again. */
    private fun shownConnection(id: String): CarAppConnection? = if (id in finished) connections[id] else connection(id)

    private fun navConnection(): CarAppConnection? {
        val id = ui.activeNavAppId ?: ui.apps.firstOrNull { it.kind == CarAppKind.NAVIGATION }?.id ?: return null
        ui.activeNavAppId = id
        return connection(id)
    }

    private fun idOf(conn: CarAppConnection): String? = connections.entries.firstOrNull { it.value === conn }?.key

    private fun show(conn: CarAppConnection) {
        idOf(conn)?.let(::showApp)
    }

    /** Shows an app screen and records it as the most recently used app. */
    private fun showApp(id: String, fromSpatialFullscreen: Boolean = false) {
        if (id == EXIT_ID) return
        ui.spatialPickerSlot = null
        ui.spatialFullscreenPendingAppId = null
        if (!fromSpatialFullscreen) ui.spatialFullscreenAppId = null
        val visibleIds = ui.apps.filter { it.kind != CarAppKind.EXIT }.mapTo(HashSet()) { it.id }
        val recentBefore = ui.recentAppIds.toList()
        ui.recentAppIds.removeAll { it !in visibleIds }
        ui.screen = CarScreen.App(id)
        if (id in visibleIds) {
            ui.recentAppIds.remove(id)
            ui.recentAppIds.add(0, id)
            while (ui.recentAppIds.size > MAX_RECENT_APPS) ui.recentAppIds.removeAt(ui.recentAppIds.lastIndex)
        }
        val recentAfter = ui.recentAppIds.toList()
        if (recentAfter != recentBefore) settings.recentApps = recentAfter
    }

    override fun acquireVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 0) + 1
        visibleCount[conn] = n
        if (n == 1) conn.setVisible(true)
    }

    override fun releaseVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 1) - 1
        if (n <= 0) {
            visibleCount.remove(conn)
            // Let the other copy (dashboard card ↔ full screen) take over before stopping the app.
            main.postDelayed({ if ((visibleCount[conn] ?: 0) == 0) conn.setVisible(false) }, 500)
        } else visibleCount[conn] = n
    }

    /** Pushes car GPS/compass to subscribed apps. Any thread. */
    fun carSensorsChanged() = main.post { connections.values.forEach { it.carSensorsChanged() } }

    /** Night mode or screen size changed: tell running apps. */
    fun configurationChanged() {
        connections.values.forEach { it.configurationChanged() }
        clusterConnections.values.forEach { it.configurationChanged() }
    }

    // ------------------------------------------------------------------ notices

    /** Notice keys (LazyColumn keys): two notices in the same millisecond must not collide. */
    private var noticeSeq = 0L

    /** Keeps a notification (a message) for the notification centre. */
    fun remember(
        title: String, text: String, icon: Bitmap?, actions: List<Pair<String, () -> Unit>>, unseen: Boolean = true,
        sourceLabel: String = "", sourceIcon: Bitmap? = null,
    ) {
        ui.history.add(0, CarNotice("h${++noticeSeq}", title, text, icon, actions, sourceLabel = sourceLabel, sourceIcon = sourceIcon))
        while (ui.history.size > 30) ui.history.removeAt(ui.history.lastIndex)
        if (unseen && (ui.screen as? CarScreen.App)?.appId != NOTIFICATIONS_ID) ui.unseen++
    }

    override fun notice(title: String, text: String) { notice(title, text, null) }

    fun notice(
        title: String, text: String, icon: Bitmap? = null, durationMs: Long = 4_000, actions: List<Pair<String, () -> Unit>> = emptyList(),
        message: Boolean = false, sourceLabel: String = "", sourceIcon: Bitmap? = null,
    ) {
        val n = CarNotice("n${++noticeSeq}", title, text, icon, actions, message = message, sourceLabel = sourceLabel, sourceIcon = sourceIcon)
        ui.notices.add(n)
        main.postDelayed({ ui.notices.remove(n) }, durationMs)
    }

    // ------------------------------------------------------------------ actions from the car UI

    private fun openAppCore(app: CarAppEntry, spatialFullscreen: Boolean) {
        // No screen of its own and not a recent app: the projection stays as it is until the car takes focus.
        if (app.kind == CarAppKind.EXIT) { exitToCar?.invoke(); return }
        ui.spatialPickerSlot = null
        ui.spatialFullscreenPendingAppId = null
        ui.spatialFullscreenAppId = if (spatialFullscreen) app.id else null
        when (app.kind) {
            CarAppKind.MEDIA -> {
                explicitMediaOverrideId = app.id
                ui.activeMediaAppId = app.id
                settings.lastMediaApp = app.packageName
                media.carApps.value.firstOrNull { it.packageName == app.packageName }?.let { media.select(it) }
            }
            CarAppKind.NAVIGATION -> {
                explicitNavOverrideId = app.id
                ui.activeNavAppId = app.id
                settings.lastNavApp = app.packageName
                connection(app.id)?.connect()
            }
            CarAppKind.STANDALONE -> if (app.navigation) {
                explicitNavOverrideId = app.id
                ui.activeNavAppId = app.id
                settings.lastNavApp = app.packageName
            }
            CarAppKind.PROJECTED -> {
                explicitNavOverrideId = app.id
                ui.activeNavAppId = app.id
                settings.lastNavApp = app.packageName
            }
            CarAppKind.OFFLINE_MAP -> {
                explicitNavOverrideId = app.id
                ui.activeNavAppId = app.id
                settings.lastNavApp = app.packageName
            }
            else -> connection(app.id)?.connect()
        }
        showApp(app.id, fromSpatialFullscreen = spatialFullscreen)
        updateMediaTargetPackage()
    }

    val actions = object : CarActions {
        override fun openApp(app: CarAppEntry) = openAppCore(app, spatialFullscreen = false)
        override fun openSpatialFullscreen(app: CarAppEntry) = openAppCore(app, spatialFullscreen = true)
        override fun goHome() {
            ui.spatialPickerSlot = null
            ui.spatialFullscreenPendingAppId = null
            ui.spatialFullscreenAppId = null
            ui.screen = CarScreen.Dashboard
        }
        override fun openLauncher() {
            ui.spatialPickerSlot = null
            ui.spatialFullscreenPendingAppId = null
            ui.spatialFullscreenAppId = null
            ui.screen = CarScreen.Launcher
        }
        override fun setSpatialSlot(slot: Int, appId: String?) {
            val value = appId ?: Settings.SPATIAL_SLOT_NONE
            if (value == Settings.SPATIAL_SLOT_NONE) {
                // Close only this slot; never promote the other slot into it (its keyed pane fills).
                if (slot == 0) {
                    ui.spatialSlotA = Settings.SPATIAL_SLOT_NONE
                    settings.spatialSlotA = Settings.SPATIAL_SLOT_NONE
                } else {
                    ui.spatialSlotB = Settings.SPATIAL_SLOT_NONE
                    settings.spatialSlotB = Settings.SPATIAL_SLOT_NONE
                }
            } else {
                val beforeCount = spatialResolvedWindows(ui).size
                val other = 1 - slot
                val otherResolved = spatialResolveSlot(ui, other)
                val currentResolved = spatialResolveSlot(ui, slot)
                val otherRaw = if (other == 0) ui.spatialSlotA else ui.spatialSlotB
                if (otherResolved?.id == value && otherRaw != Settings.SPATIAL_SLOT_AUTO) {
                    // Selected app is already in the other explicit slot: swap when this slot had
                    // another app, otherwise move it (clear the other slot).
                    if (currentResolved != null && currentResolved.id != value) {
                        val moved = currentResolved.id
                        if (other == 0) {
                            ui.spatialSlotA = moved
                            settings.spatialSlotA = moved
                        } else {
                            ui.spatialSlotB = moved
                            settings.spatialSlotB = moved
                        }
                    } else {
                        if (other == 0) {
                            ui.spatialSlotA = Settings.SPATIAL_SLOT_NONE
                            settings.spatialSlotA = Settings.SPATIAL_SLOT_NONE
                        } else {
                            ui.spatialSlotB = Settings.SPATIAL_SLOT_NONE
                            settings.spatialSlotB = Settings.SPATIAL_SLOT_NONE
                        }
                    }
                }
                if (slot == 0) {
                    ui.spatialSlotA = value
                    settings.spatialSlotA = value
                } else {
                    ui.spatialSlotB = value
                    settings.spatialSlotB = value
                }
                if (beforeCount < 2 && spatialResolvedWindows(ui).size == 2) {
                    ui.spatialSplit = Settings.SPATIAL_SPLIT_DEFAULT
                    settings.spatialSplit = Settings.SPATIAL_SPLIT_DEFAULT
                }
            }
            ui.spatialPickerSlot = null
            explicitNavOverrideId = null
            explicitMediaOverrideId = null
            syncSpatialActiveApps()
        }
        override fun setSpatialSplit(ratio: Float) {
            val value = Settings.snapSpatialSplit(ratio)
            ui.spatialSplit = value
            settings.spatialSplit = value
        }
        override fun assistant() { this@CarRuntime.assistant() }
        override fun mediaPlayPause() = mediaTransport { media.playPause() }
        override fun mediaNext() = mediaTransport { media.next() }
        override fun mediaPrevious() = mediaTransport { media.previous() }
        override fun dismissNotice(notice: CarNotice) { ui.notices.remove(notice) }
        override fun answerCall() = Calls.answer(context)
        override fun endCall() = Calls.end(context)
        override fun navigateTo(place: String) {
            if (!this@CarRuntime.navigateTo(place)) notice(context.getString(R.string.notif_navigation_title), context.getString(R.string.notif_navigation_no_app_text))
        }
    }

    /**
     * Runs a media transport action. A fresh runtime has no target yet, so the first Play/Next/
     * Previous lazily selects the preferred media app (making it the active connection) before
     * delegating to the hub; existing playback/connection is left alone.
     */
    private fun mediaTransport(action: () -> Unit) {
        when (selectSpatialActiveMedia()) {
            true -> { action(); return }
            false -> return
            null -> {
                if (media.activeApp == null && ui.nowPlaying == null) selectPreferredMediaApp()
                action()
            }
        }
    }

    /**
     * Makes the hub's transport target match the Spatial active media app. Returns true when a
     * Spatial target was selected, false when the active Spatial app is not discovered yet
     * (do not fall through to another app), null outside Spatial or without an active media app.
     */
    private fun selectSpatialActiveMedia(): Boolean? {
        val entry = if (ui.shellStyle == Settings.STYLE_SPATIAL) {
            ui.app(ui.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA }
        } else {
            null
        } ?: return null
        val app = media.carApps.value.firstOrNull { it.packageName == entry.packageName }
            ?: media.apps.value.firstOrNull { it.packageName == entry.packageName }
            ?: return false
        media.setTargetPackage(entry.packageName)
        if (media.activeApp?.packageName != entry.packageName) media.select(app)
        return true
    }

    /** Lazily selects the active/last/first media app when there is no transport target yet. */
    private fun selectPreferredMediaApp(): MediaApp? {
        val preferred = listOfNotNull(
            ui.app(ui.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA },
            ui.apps.firstOrNull { it.kind == CarAppKind.MEDIA && it.packageName == settings.lastMediaApp },
        ) + ui.apps.filter { it.kind == CarAppKind.MEDIA }
        for (entry in preferred.distinctBy { it.id }) {
            val app = media.carApps.value.firstOrNull { it.packageName == entry.packageName }
                ?: media.apps.value.firstOrNull { it.packageName == entry.packageName }
                ?: continue
            ui.activeMediaAppId = entry.id
            settings.lastMediaApp = entry.packageName
            media.select(app)
            updateMediaTargetPackage()
            return app
        }
        return null
    }

    /** The chosen assistant's package, or the phone's default assistant. */
    private fun assistantPackage(): String? = settings.assistantPackage ?: Assistants.phoneDefault(context)

    // ------------------------------------------------------------------ built-in voice assistant

    private var voiceAssistant: VoiceAssistantController? = null

    private fun voiceAssistantController(): VoiceAssistantController =
        voiceAssistant ?: VoiceAssistantController(context.applicationContext ?: context, scope, voiceHost).also {
            voiceAssistant = it
        }

    private fun closeAssistantPanel() {
        ui.assistantVoice = false
    }

    private fun activeMediaController(): MediaController? {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val sessions = runCatching {
            manager.getActiveSessions(ComponentName(context, CarNotificationListener::class.java))
        }.getOrNull() ?: return null
        val candidates = sessions.filter { it.packageName != context.packageName }
        val activePkg = spatialActiveMediaPackage()
        if (activePkg != null) {
            // Spatial: the chosen window/media app is the only transport target; never fall
            // back to a different app's session that happens to be playing.
            return candidates.firstOrNull { it.packageName == activePkg }
        }
        return candidates.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: candidates.firstOrNull()
    }

    private fun spatialActiveMediaPackage(): String? =
        if (ui.shellStyle == Settings.STYLE_SPATIAL) {
            ui.app(ui.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA && it.id !in finished }?.packageName
        } else {
            null
        }

    private fun updateMediaTargetPackage() {
        media.setTargetPackage(spatialActiveMediaPackage())
    }

    private fun mediaIsPlaying(controller: MediaController? = null): Boolean =
        controller?.playbackState?.state == PlaybackState.STATE_PLAYING ||
            ui.nowPlaying?.playing == true ||
            media.playback.value?.playing == true

    private fun normalizeAppQuery(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    /** Maps common accusative/genitive forms to a canonical query used for synonym lookup. */
    private fun canonicalAppQuery(q: String): String = q.split(' ').joinToString(" ") { word ->
        when (word) {
            "музыку", "музыки", "музыкой", "музыке" -> "музыка"
            "карту", "карты", "картой", "карте" -> "карты"
            "навигацию", "навигации", "навигацией" -> "навигация"
            "настройки", "настроек", "настройками", "настройках" -> "настройки"
            "уведомления", "уведомлений", "уведомлению" -> "уведомления"
            "телефона", "телефону", "телефоном" -> "телефон"
            "телеграма", "телеграме", "телеграмму" -> "телеграм"
            "ютуба", "ютубе", "ютубом" -> "ютуб"
            "плеера", "плееру", "плеером" -> "плеер"
            else -> word
        }
    }

    /** Word match for spoken inflections: same stem allowing trailing vowel endings. */
    private fun appWordMatches(queryWord: String, labelWord: String): Boolean {
        if (queryWord == labelWord) return true
        if (queryWord.length < 4 || labelWord.length < 4) return false
        val endings = "аяуюыеиоьй"
        fun stem(w: String): String {
            var s = w
            while (s.length > 3 && s.last() in endings) s = s.dropLast(1)
            return s
        }
        val qs = stem(queryWord)
        val ls = stem(labelWord)
        if (qs.length >= 3 && qs == ls) return true
        return (queryWord.dropLast(1) == labelWord || labelWord.dropLast(1) == queryWord) &&
            (queryWord.last() in endings || labelWord.last() in endings)
    }

    private val voiceHost = object : VoiceAssistantHost {
        override fun navigate(destination: String, savedPlace: SavedPlace?): Boolean {
            val dest = when {
                destination.isNotBlank() -> destination.trim()
                savedPlace == SavedPlace.HOME -> context.getString(R.string.nav_place_home)
                savedPlace == SavedPlace.WORK -> context.getString(R.string.nav_place_work)
                else -> return false
            }
            return this@CarRuntime.navigateTo(dest)
        }

        override fun media(command: MediaCommand, query: String?): Boolean {
            if (command == MediaCommand.VOLUME_UP || command == MediaCommand.VOLUME_DOWN) {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
                return runCatching {
                    audio.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        if (command == MediaCommand.VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                        0,
                    )
                    true
                }.getOrDefault(false)
            }
            val activePkg = spatialActiveMediaPackage()
            val controller = activeMediaController()
            if (controller != null) {
                val controls = controller.transportControls ?: return false
                // In Spatial the controller is the active window media app: judge playing only
                // from its own session, not from another app that happens to be playing.
                val spatialTarget = activePkg != null && controller.packageName == activePkg
                val playing = if (spatialTarget) {
                    controller.playbackState?.state == PlaybackState.STATE_PLAYING
                } else {
                    mediaIsPlaying(controller)
                }
                return runCatching {
                    when (command) {
                        MediaCommand.PLAY -> {
                            if (!playing) controls.play()
                            true
                        }
                        MediaCommand.PAUSE -> {
                            controls.pause()
                            true
                        }
                        MediaCommand.PLAY_PAUSE -> {
                            if (playing) controls.pause() else controls.play()
                            true
                        }
                        MediaCommand.NEXT -> {
                            controls.skipToNext()
                            true
                        }
                        MediaCommand.PREVIOUS -> {
                            controls.skipToPrevious()
                            true
                        }
                        MediaCommand.PLAY_QUERY -> {
                            val q = query?.trim().orEmpty()
                            if (q.isEmpty()) return@runCatching false
                            controls.playFromSearch(q, null)
                            true
                        }
                        MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> false
                    }
                }.getOrDefault(false)
            }
            return when (command) {
                MediaCommand.PLAY -> {
                    if (activePkg != null) {
                        when (selectSpatialActiveMedia()) {
                            true -> {
                                if (this@CarRuntime.media.isTransportPlaying()) return true
                                runCatching { this@CarRuntime.media.playPause(); true }.getOrDefault(false)
                            }
                            false -> true
                            null -> false
                        }
                    } else {
                        if (mediaIsPlaying()) return true
                        runCatching { mediaTransport { this@CarRuntime.media.playPause() }; true }.getOrDefault(false)
                    }
                }
                MediaCommand.PAUSE -> {
                    if (activePkg != null) {
                        when (selectSpatialActiveMedia()) {
                            true -> runCatching { this@CarRuntime.media.pause(); true }.getOrDefault(false)
                            false -> true
                            null -> false
                        }
                    } else {
                        runCatching { mediaTransport { this@CarRuntime.media.pause() }; true }.getOrDefault(false)
                    }
                }
                MediaCommand.PLAY_PAUSE -> {
                    if (activePkg != null) {
                        when (selectSpatialActiveMedia()) {
                            true -> runCatching {
                                if (this@CarRuntime.media.isTransportPlaying()) this@CarRuntime.media.pause()
                                else this@CarRuntime.media.playPause()
                                true
                            }.getOrDefault(false)
                            false -> true
                            null -> false
                        }
                    } else {
                        runCatching { mediaTransport { this@CarRuntime.media.playPause() }; true }.getOrDefault(false)
                    }
                }
                MediaCommand.NEXT -> runCatching { mediaTransport { this@CarRuntime.media.next() }; true }.getOrDefault(false)
                MediaCommand.PREVIOUS -> runCatching { mediaTransport { this@CarRuntime.media.previous() }; true }.getOrDefault(false)
                MediaCommand.PLAY_QUERY, MediaCommand.VOLUME_UP, MediaCommand.VOLUME_DOWN -> false
            }
        }

        override fun openApp(query: String): String? {
            val q = normalizeAppQuery(query)
            if (q.isEmpty()) return null
            val canonical = canonicalAppQuery(q)
            val all = (ui.apps + ui.availableApps).distinctBy { it.id }
                .filter { it.kind != CarAppKind.EXIT && it.id != EXIT_ID }
            fun findByText(vararg needles: String): CarAppEntry? {
                for (needle in needles) {
                    all.firstOrNull {
                        normalizeAppQuery(it.label).contains(needle) ||
                            it.packageName.lowercase(Locale.ROOT).contains(needle)
                    }?.let { return it }
                }
                return null
            }
            fun synonymFor(key: String): CarAppEntry? = when (key) {
                "настройки", "настройки авто", "настроек", "settings" -> ui.app(SETTINGS_ID)
                "уведомления", "уведомлений", "notifications" -> ui.app(NOTIFICATIONS_ID)
                "телефон", "телефона", "звонки", "phone", "calls" -> ui.app(PHONE_ID)
                "карты", "карта", "карту", "навигация", "навигацию", "навигатор",
                "яндекс карты", "яндекс карта", "яндекс карту",
                "maps", "navigation", "navigator", "yandex maps" -> ui.navApp()
                "музыка", "музыку", "музыки", "плеер", "яндекс музыка", "яндекс музыку",
                "music", "player", "yandex music" ->
                    ui.app(ui.activeMediaAppId)?.takeIf { it.kind == CarAppKind.MEDIA }
                        ?: all.firstOrNull { it.kind == CarAppKind.MEDIA }
                "телеграм", "телеграмм", "телеграма", "телеграме", "telegram", "тг", "tg" ->
                    findByText("telegram", "телеграм", "org.telegram")
                "вк", "vk", "вконтакте" -> findByText("вконтакте", "vk", "vkontakte")
                "ютуб", "ютуба", "youtube" -> findByText("youtube", "ютуб")
                "2гис", "2 гис", "2gis" -> findByText("2гис", "2gis")
                else -> null
            }
            if (q == "приложения" || q == "все приложения" || q == "apps" || q == "all apps") {
                actions.openLauncher()
                return context.getString(R.string.car_desktop)
            }
            fun labelMatch(key: String): CarAppEntry? =
                all.firstOrNull { normalizeAppQuery(it.label) == key }
                    ?: all.firstOrNull { key.length >= 2 && normalizeAppQuery(it.label).startsWith(key) }
                    ?: all.firstOrNull { key.length >= 3 && normalizeAppQuery(it.label).contains(key) }
                    ?: all.firstOrNull { key.length >= 3 && it.packageName.lowercase(Locale.ROOT).contains(key) }
                    ?: run {
                        val queryWords = key.split(' ').filter { it.isNotBlank() }
                        if (queryWords.isEmpty()) null else all.firstOrNull { entry ->
                            val labelWords = normalizeAppQuery(entry.label).split(' ').filter { it.isNotBlank() }
                            labelWords.isNotEmpty() && queryWords.all { qw ->
                                labelWords.any { lw -> appWordMatches(qw, lw) }
                            }
                        }
                    }
            val entry = synonymFor(q)
                ?: (if (canonical != q) synonymFor(canonical) else null)
                ?: labelMatch(q)
                ?: (if (canonical != q) labelMatch(canonical) else null)
            if (entry == null) return null
            actions.openApp(entry)
            return entry.label
        }

        override fun reply(text: String): Boolean {
            val listener = CarNotificationListener.instance ?: return false
            val conversation = runCatching { listener.conversations().firstOrNull { it.canReply } }.getOrNull() ?: return false
            return runCatching { listener.reply(conversation, text) }.getOrDefault(false)
        }

        override fun placeCall(contact: ContactEntry): Boolean {
            if (contact.number.isBlank()) return false
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) !=
                PackageManager.PERMISSION_GRANTED
            ) return false
            return runCatching {
                val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(contact.number)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }

        override fun speakReply(text: String, onComplete: () -> Unit): Boolean {
            val listener = CarNotificationListener.instance ?: return false
            return runCatching {
                listener.speakAssistantReply(text) { onComplete() }
                true
            }.getOrDefault(false)
        }

        override fun stopSpeech() {
            runCatching { CarNotificationListener.instance?.stopAssistantSpeech() }
        }

        override fun closeAssistantPanel() {
            this@CarRuntime.closeAssistantPanel()
        }

        override fun openAssistantOnPhone() {
            this@CarRuntime.openAssistantVoiceOnPhone()
        }
    }

    /**
     * Steering-wheel voice button or the rail's mic. Always opens the built-in voice panel on the
     * car screen; "Open on phone" can still start an external assistant on the phone.
     */
    fun assistant() {
        onAssistant?.invoke()
        val pkg = assistantPackage()
        ui.assistantAppId = null
        ui.assistantVoicePackage = pkg
        ui.assistantVoiceSession += 1
        ui.assistantVoice = true
        voiceAssistantController().startSession()
    }

    /** The voice panel's "Open on phone": explicitly starts the phone assistant, or says it can't. */
    fun openAssistantVoiceOnPhone() {
        ui.assistantVoice = false
        val pkg = ui.assistantVoicePackage
        if (pkg == null) {
            notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_choose_text))
            return
        }
        val label = Assistants.label(context, pkg) ?: pkg
        if (Assistants.startOnPhone(context, pkg)) {
            notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_no_car_screen, label))
        } else {
            notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_cant_open, label))
        }
    }

    /** Set by a screen with its own back stack (a conversation in a messaging app): true if it handled back. */
    var screenBack: (() -> Boolean)? = null

    /** Back key from the car. */
    fun back() {
        val spatialDashboard = ui.shellStyle == Settings.STYLE_SPATIAL && ui.screen == CarScreen.Dashboard
        // Back during the fullscreen cover transition cancels it instead of opening the app.
        if (spatialDashboard && ui.spatialFullscreenPendingAppId != null) {
            ui.spatialFullscreenPendingAppId = null
            return
        }
        // Only consume Back for the Spatial picker while it can actually be on screen.
        if (spatialDashboard && ui.spatialPickerSlot != null) {
            ui.spatialPickerSlot = null
            return
        }
        if (ui.spatialPickerSlot != null) ui.spatialPickerSlot = null
        if (ui.spatialFullscreenPendingAppId != null) ui.spatialFullscreenPendingAppId = null
        if (ui.screen !is CarScreen.App) ui.spatialFullscreenAppId = null
        if (ui.assistantVoice) {
            voiceAssistant?.dismiss()
            ui.assistantVoice = false
            return
        }
        if (ui.assistantAppId != null) { ui.assistantAppId = null; return }
        if (screenBack?.invoke() == true) return
        when (val s = ui.screen) {
            is CarScreen.App -> {
                val fromSpatialFullscreen = ui.spatialFullscreenAppId == s.appId
                ui.spatialFullscreenAppId = null
                if (fromSpatialFullscreen) {
                    // Opened from a Spatial window: return to the Dashboard with its split intact.
                    ui.screen = CarScreen.Dashboard
                } else {
                    val conn = connections[s.appId]
                    // An app still connecting or that failed has no screen to go back in: leave it.
                    if (conn != null && conn.status == dev.caraalink.carapp.CarAppConnection.Status.READY) conn.back() else ui.screen = CarScreen.Dashboard
                }
            }
            CarScreen.Launcher -> ui.screen = CarScreen.Dashboard
            CarScreen.Dashboard -> {
                // Empty Spatial picker has no windows: Back exits to the app launcher.
                if (spatialDashboard && spatialResolvedWindows(ui).isEmpty()) ui.screen = CarScreen.Launcher
            }
        }
    }

    // ------------------------------------------------------------------ UI

    /** The whole car screen. */
    @Composable
    fun Root(modifier: Modifier = Modifier) {
        val mediaApps by media.carApps.collectAsState()
        CarTheme(night = ui.night) {
            CompositionLocalProvider(
                LocalCarDimens provides LocalCarDimens.current,
                LocalCarIconShape provides carIconShape(ui.iconShape),
            ) {
                CarShell(
                    state = ui,
                    actions = actions,
                    appContent = { app, mod ->
                        when (app.kind) {
                            CarAppKind.MEDIA -> {
                                val m = mediaApps.firstOrNull { it.packageName == app.packageName }
                                if (m != null) media.Screen(m, ui.drivingRestricted, mod) { actions.goHome() }
                            }
                            CarAppKind.MESSAGING -> MessagingScreen(app, ui.drivingRestricted, this, mod, onExit = { actions.goHome() })
                            CarAppKind.PHONE -> PhoneScreen(this, mod)
                            CarAppKind.SETTINGS -> CarSettingsScreen(settings, this, mod)
                            CarAppKind.NOTIFICATIONS -> NotificationsScreen(ui, mod, onBack = { actions.goHome() })
                            CarAppKind.PHONE_SCREEN, CarAppKind.STANDALONE, CarAppKind.PROJECTED,
                            CarAppKind.OFFLINE_MAP, CarAppKind.BROWSER, CarAppKind.CAR_DATA, CarAppKind.EXIT ->
                                Box(mod)
                            else -> shownConnection(app.id)?.let { CarAppScreen(it, this, mod) }
                        }
                    },
                    navMap = { app, mod ->
                        when (app.kind) {
                            CarAppKind.PHONE_SCREEN, CarAppKind.STANDALONE, CarAppKind.PROJECTED,
                            CarAppKind.OFFLINE_MAP, CarAppKind.BROWSER, CarAppKind.CAR_DATA, CarAppKind.EXIT ->
                                Box(mod)
                            else -> shownConnection(app.id)?.let { CarAppScreen(it, this, mod, compact = true) }
                        }
                    },
                    overlay = { mod ->
                        val entry = ui.app(ui.assistantAppId)
                        val conn = entry?.let { shownConnection(it.id) }
                        if (entry != null && conn != null) {
                            AssistantBar(entry, conn, this, mod,
                                onClose = { ui.assistantAppId = null },
                                onExpand = { ui.assistantAppId = null; showApp(entry.id) })
                        } else if (ui.assistantVoice) {
                            AssistantVoiceBar(voiceAssistantController(), mod, onClose = { closeAssistantPanel() })
                        }
                    },
                    modifier = modifier,
                    tripIcon = { icon, monochromeTint, pkg, maneuverType ->
                        val night = ui.night
                        val loaded = rememberLoadedCarIcon(icon, 96, night, pkg) { i, sizePx -> icons.load(i, sizePx, pkg) }
                        if (loaded != null) {
                            val scheme = MaterialTheme.colorScheme
                            val ownTint = if (icon.tint.isSet()) icon.tint.resolve(scheme, LocalContentColor.current) else null
                            val isVectorResource = icon.icon?.type == IconCompat.TYPE_RESOURCE
                            val filter = (ownTint ?: if (isVectorResource) monochromeTint else null)?.let { ColorFilter.tint(it) }
                            Image(
                                loaded,
                                null,
                                Modifier.size(28.dp),
                                contentScale = ContentScale.Fit,
                                colorFilter = filter,
                            )
                        } else {
                            val vector = standardIcon(icon.type) ?: maneuverVector(maneuverType)
                            Icon(vector, null, tint = monochromeTint, modifier = Modifier.size(28.dp))
                        }
                    },
                )
            }
        }
    }

    companion object {
        private const val TAG = "AareRuntime"
        private const val NAV_PLACE_WAIT_MS = 8_000L
        private const val NAV_ROUTE_START_WAIT_MS = 6_000L
        private const val NAV_PLACE_SETTLE_MS = 250L
        private const val NAV_ROUTE_SETTLE_MS = 1_000L
        private const val NAV_POST_CLICK_WATCH_MS = 4_000L
        private const val PERMISSION_NOTICE_THROTTLE_MS = 20_000L
        private const val NAV_DEBUG_FILE = "nav_debug.txt"
        private const val MAX_RECENT_APPS = 6
        fun carId(app: CarAppInfo) = "car:${app.service.flattenToShortString()}"
        fun mediaId(pkg: String) = "media:$pkg"
        fun messagingId(pkg: String) = "messages:$pkg"
        fun standaloneId(pkg: String) = "standalone:$pkg"
        fun projectedId(pkg: String) = "projected:$pkg"
        const val PHONE_SCREEN_ID = "phone-screen"
        const val BROWSER_ID = "browser"
        const val CAR_DATA_ID = "car-data"
        const val OFFLINE_MAP_ID = "offline-map"
        const val PHONE_ID = "phone"
        const val SETTINGS_ID = "car-settings"
        const val NOTIFICATIONS_ID = "notifications"
        const val EXIT_ID = "exit-to-car"

        /** Started runtimes, oldest first. Main thread. */
        private val running = ArrayList<CarRuntime>()

        /**
         * The car screen being driven now, for the voice assistant's car tools: the car session's
         * runtime, or the preview's when no car is connected (opening or closing the preview
         * during a drive doesn't take the car away). Main thread.
         */
        val active: CarRuntime? get() = running.lastOrNull { it.primary } ?: running.lastOrNull()
    }
}
