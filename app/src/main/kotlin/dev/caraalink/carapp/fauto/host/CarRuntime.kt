package dev.caraalink.carapp.fauto.host

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.navigation.model.Trip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import dev.caraalink.R
import dev.caraalink.carapp.CarAppScreen
import dev.caraalink.carapp.CarAppUiHost
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.car.Calls
import dev.caraalink.carapp.fauto.car.DashboardInfo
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
import dev.caraalink.carapp.fauto.ui.theme.CarTheme
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.carapp.fauto.ui.theme.LocalCarIconShape
import dev.caraalink.carapp.fauto.ui.theme.carIconShape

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

    /** Hooks the projection session sets: navigation status to the cluster, microphone, etc. */
    var onTrip: ((CarAppConnection, Trip?) -> Unit)? = null
    var microphone: ((sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit) -> MicHandle?)? = null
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
    /**
     * Render a projected app's live map on the dashboard's map card (not just a button). Only the
     * real car screen sets this; the phone's small preview thumbnails leave it off so they don't each
     * spin up a Maps projection session.
     */
    var showsLiveProjection = false

    @Volatile override var carLocation: Location? = null
    @Volatile override var carHeading: Float? = null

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
        if ((ui.screen as? CarScreen.App)?.appId == id) ui.screen = CarScreen.Dashboard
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
    }

    /** The app whose trip the dashboard and the cluster show. */
    private var navigatingApp: CarAppConnection? = null

    override fun navigationStarted(app: CarAppConnection) {
        if (app.cluster) return
        // One navigation at a time, as in Android Auto: the other app is told to stop.
        connections.values.filter { it !== app && it.navigating }.forEach { it.stopNavigation() }
        navigatingApp = app
        idOf(app)?.let { ui.activeNavAppId = it; settings.lastNavApp = app.info.packageName }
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
        // The rail's mic and the assistant bar show when an app listens.
        val handle = microphone?.invoke(sink) { main.post { ui.listening = false }; onStopped() } ?: return null
        main.post { ui.listening = true }
        return MicHandle { handle.close(); main.post { ui.listening = false } }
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

    /** The car's day/night signal changed. */
    fun carNightMode(night: Boolean) {
        carNight = night
        applyScreenSettings()
    }

    /** Applies the theme and bar position settings (also when they change during a drive). */
    private fun applyScreenSettings() {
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
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "car_theme", "rail_position", "rail_auto_hide", "car_style", "car_layout", "dark_bar", "ignore_driving", "home_map_music_default", "music_widget_size", "icon_shape" -> main.post { applyScreenSettings() }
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

    fun start() {
        running += this
        // Messages, directions and now playing all need the listener bound: make sure it is.
        CarNotificationListener.rebind(context)
        CarNotificationListener.sink = { m ->
            if (!m.group || settings.groupMessages) {
                remember(m.title, m.text, m.icon, m.actions)
                if (settings.messageBanners) notice(m.title, m.text, m.icon, 10_000, m.actions, message = true)
                if (settings.readMessagesAloud) m.readAloud()
            }
        }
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
                if (p != null && ui.activeMediaAppId == null) ui.activeMediaAppId = mediaId(p.packageName)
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
                    val title = if (last.sender.isNotEmpty() && last.sender != c.title) "${c.title} · ${last.sender}" else c.title
                    remember(title, last.text, c.icon, actions, unseen = false)
                }
            }
        }
    }

    fun stop() {
        running.remove(this)
        CarNotificationListener.sink = null
        runCatching { context.unregisterReceiver(packageReceiver) }
        settings.unregisterListener(settingsListener)
        connections.values.forEach { it.release() }
        connections.clear()
        finished.clear()
        clusterConnections.values.forEach { it.release() }
        clusterConnections.clear()
        // Ending the car screen must silence media too, not just drop the controllers.
        if (ownsMedia) media.release() else media.pauseAll()
        CarNotificationListener.instance?.stopSpeaking()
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
        // Restore the preferred map and media app, so the dashboard isn't empty. While the current one
        // is still visible keep it (e.g. navigation is in progress).
        val nav = entries.filter { it.isNav && it.id !in finished }
        if (ui.activeNavAppId == null || nav.none { it.id == ui.activeNavAppId }) {
            val preferred = settings.lastNavApp ?: settings.homeNavApp
            ui.activeNavAppId = (
                nav.firstOrNull { it.packageName == preferred }
                    ?: nav.firstOrNull { it.packageName == HOME_NAV_PACKAGE }
                    ?: nav.firstOrNull()
                )?.id
        }
        if (ui.activeMediaAppId == null || entries.none { it.id == ui.activeMediaAppId }) {
            ui.activeMediaAppId = entries.firstOrNull { it.kind == CarAppKind.MEDIA && it.packageName == settings.lastMediaApp }?.id
        }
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
        val uri = "geo:0,0?q=" + android.net.Uri.encode(place)
        val conn = connection(nav.id) ?: return false
        conn.connect(Intent(CarContext.ACTION_NAVIGATE).setData(android.net.Uri.parse(uri)))
        ui.activeNavAppId = nav.id
        ui.screen = CarScreen.App(nav.id)
        return true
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

    /** Starts the last media app playing again (the "resume music" setting). */
    fun resumeMedia() {
        scope.launch {
            // The app list and the media apps come in asynchronously: give them a moment.
            kotlinx.coroutines.delay(1_500)
            val app = media.carApps.value.firstOrNull { it.packageName == settings.lastMediaApp } ?: return@launch
            media.select(app)
            // A play before the app is connected is dropped (playPause then only connects).
            val waitMs = 10_000L
            if (!media.awaitConnection(waitMs)) {
                val line = "resume music: ${app.label} wasn't ready, not playing (waited up to ${waitMs / 1_000} s)"
                Log.w(TAG, line)
                return@launch
            }
            if (media.playback.value?.playing != true) media.playPause()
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
        idOf(conn)?.let { ui.screen = CarScreen.App(it) }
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
    fun remember(title: String, text: String, icon: Bitmap?, actions: List<Pair<String, () -> Unit>>, unseen: Boolean = true) {
        ui.history.add(0, CarNotice("h${++noticeSeq}", title, text, icon, actions))
        while (ui.history.size > 30) ui.history.removeAt(ui.history.lastIndex)
        if (unseen && (ui.screen as? CarScreen.App)?.appId != NOTIFICATIONS_ID) ui.unseen++
    }

    override fun notice(title: String, text: String) { notice(title, text, null) }

    fun notice(title: String, text: String, icon: Bitmap? = null, durationMs: Long = 4_000, actions: List<Pair<String, () -> Unit>> = emptyList(), message: Boolean = false) {
        val n = CarNotice("n${++noticeSeq}", title, text, icon, actions, message = message)
        ui.notices.add(n)
        main.postDelayed({ ui.notices.remove(n) }, durationMs)
    }

    // ------------------------------------------------------------------ actions from the car UI

    val actions = object : CarActions {
        override fun openApp(app: CarAppEntry) {
            // No screen of its own and not a recent app: the projection stays as it is until the car takes focus.
            if (app.kind == CarAppKind.EXIT) { exitToCar?.invoke(); return }
            when (app.kind) {
                CarAppKind.MEDIA -> {
                    ui.activeMediaAppId = app.id
                    settings.lastMediaApp = app.packageName
                    media.carApps.value.firstOrNull { it.packageName == app.packageName }?.let { media.select(it) }
                }
                CarAppKind.NAVIGATION -> {
                    ui.activeNavAppId = app.id
                    settings.lastNavApp = app.packageName
                    connection(app.id)?.connect()
                }
                CarAppKind.STANDALONE -> if (app.navigation) {
                    ui.activeNavAppId = app.id
                    settings.lastNavApp = app.packageName
                }
                CarAppKind.PROJECTED -> {
                    ui.activeNavAppId = app.id
                    settings.lastNavApp = app.packageName
                }
                CarAppKind.OFFLINE_MAP -> {
                    ui.activeNavAppId = app.id
                    settings.lastNavApp = app.packageName
                }
                else -> connection(app.id)?.connect()
            }
            ui.screen = CarScreen.App(app.id)
            ui.recentAppIds.remove(app.id)
            ui.recentAppIds.add(0, app.id)
            while (ui.recentAppIds.size > 6) ui.recentAppIds.removeAt(ui.recentAppIds.lastIndex)
        }

        override fun goHome() { ui.screen = CarScreen.Dashboard }
        override fun openLauncher() { ui.screen = CarScreen.Launcher }
        override fun assistant() { this@CarRuntime.assistant() }
        override fun mediaPlayPause() = media.playPause()
        override fun mediaNext() = media.next()
        override fun mediaPrevious() = media.previous()
        override fun dismissNotice(notice: CarNotice) { ui.notices.remove(notice) }
        override fun answerCall() = Calls.answer(context)
        override fun endCall() = Calls.end(context)
        override fun navigateTo(place: String) {
            if (!this@CarRuntime.navigateTo(place)) notice(context.getString(R.string.notif_navigation_title), context.getString(R.string.notif_navigation_no_app_text))
        }
    }

    /** The chosen assistant's package, or the phone's default assistant. */
    private fun assistantPackage(): String? = settings.assistantPackage ?: Assistants.phoneDefault(context)

    /**
     * Steering-wheel voice button or the rail's mic. An assistant with a car app (Lapin, for example)
     * opens on the car screen and is asked to listen with ACTION_VOICE_COMMAND; any other assistant
     * opens on the phone.
     */
    fun assistant() {
        onAssistant?.invoke()
        val pkg = assistantPackage()
        if (pkg == null) {
            notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_choose_text))
            return
        }
        val entry = ui.apps.firstOrNull { it.packageName == pkg && it.kind != CarAppKind.MEDIA && it.kind != CarAppKind.NAVIGATION }
        val conn = entry?.let { connection(it.id) }
        if (entry != null && conn != null) {
            // Like Android Auto's assistant: a bar over whatever is on screen, not the app full screen. Set before
            // the intent goes out: the app may open the microphone before the bar is drawn (see openMicrophone).
            if ((ui.screen as? CarScreen.App)?.appId != entry.id) ui.assistantAppId = entry.id
            conn.connect(Intent(Intent.ACTION_VOICE_COMMAND).setComponent(conn.info.service))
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
        if (ui.assistantAppId != null) { ui.assistantAppId = null; return }
        if (screenBack?.invoke() == true) return
        when (val s = ui.screen) {
            is CarScreen.App -> {
                val conn = connections[s.appId]
                // An app still connecting or that failed has no screen to go back in: leave it.
                if (conn != null && conn.status == dev.caraalink.carapp.CarAppConnection.Status.READY) conn.back() else ui.screen = CarScreen.Dashboard
            }
            CarScreen.Launcher -> ui.screen = CarScreen.Dashboard
            CarScreen.Dashboard -> Unit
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
                                if (m != null) media.Screen(m, ui.drivingRestricted, mod)
                            }
                            CarAppKind.MESSAGING -> MessagingScreen(app, ui.drivingRestricted, this, mod)
                            CarAppKind.PHONE -> PhoneScreen(this, ui.shellLayout == Settings.LAYOUT_DUSK, mod)
                            CarAppKind.SETTINGS -> CarSettingsScreen(settings, this, mod)
                            CarAppKind.NOTIFICATIONS -> NotificationsScreen(ui, mod)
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
                                onExpand = { ui.assistantAppId = null; ui.screen = CarScreen.App(entry.id) })
                        }
                    },
                    modifier = modifier,
                )
            }
        }
    }

    companion object {
        private const val TAG = "AareRuntime"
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
        private const val HOME_NAV_PACKAGE = "com.google.android.apps.maps"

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
