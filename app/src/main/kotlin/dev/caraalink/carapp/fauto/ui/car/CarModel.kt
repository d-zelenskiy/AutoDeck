package dev.caraalink.carapp.fauto.ui.car

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.caraalink.carapp.fauto.car.NextEvent
import dev.caraalink.carapp.fauto.car.Weather
import dev.caraalink.carapp.fauto.notify.PhoneGuidance

/**
 * What kind of app an entry in the launcher is, which decides where its UI goes. [EXIT] has no UI:
 * it hands the screen back to the car's own.
 */
enum class CarAppKind { NAVIGATION, MEDIA, TEMPLATED, ASSISTANT, MESSAGING, PHONE_SCREEN, BROWSER, CAR_DATA, STANDALONE, PROJECTED, OFFLINE_MAP, PHONE, SETTINGS, NOTIFICATIONS, EXIT }

/** One launchable app on the car screen. */
@Stable
class CarAppEntry(
    val id: String,
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
    val kind: CarAppKind,
    /**
     * A [CarAppKind.STANDALONE] phone app that is a navigation app (Google Maps, Waze…): it takes
     * the Maps tab and the dashboard's map card like a hosted navigation app, and keeps running
     * while driving, since directions are what it is for.
     */
    val navigation: Boolean = false,
    /** Icon is a monochrome line icon from the built-in Arcticons pack and should be tinted. */
    val monochromeIcon: Boolean = false,
) {
    /** A hosted navigation app, or a navigation phone app launched on the car screen. */
    val isNav: Boolean get() = kind == CarAppKind.NAVIGATION || navigation
}

@Stable
class NowPlaying(
    val appId: String,
    val title: String,
    val subtitle: String,
    val art: Bitmap?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

/** The car UI's navigation: the dashboard, the app grid, or one app full screen. */
sealed interface CarScreen {
    data object Dashboard : CarScreen
    data object Launcher : CarScreen
    data class App(val appId: String) : CarScreen
}

/** A transient card, e.g. an incoming message or a toast from a car app. */
@Stable
class CarNotice(
    val key: String,
    val title: String,
    val text: String,
    val icon: Bitmap?,
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
    val timeMs: Long = System.currentTimeMillis(),
    /** A message from a contact: its text is hidden while driving, like in the messaging screens. */
    val message: Boolean = false,
    /** The app that posted the notification (shown in the notification centre). */
    val sourceLabel: String = "",
    /** The source app's icon (badge on the home card, source bar in the notification centre). */
    val sourceIcon: Bitmap? = null,
)

/** Head-unit geometry: the drawable area inside the video margins, and the rail side. */
data class CarGeometry(
    val widthPx: Int,
    val heightPx: Int,
    val dpi: Int,
    /** Rail on the left (left-hand drive) or right. */
    val railStart: Boolean = true,
)

/**
 * All state the car UI reads. The session and hosts write it from the main thread.
 */
@Stable
class CarUiState {
    var night by mutableStateOf(true)
    var screen by mutableStateOf<CarScreen>(CarScreen.Dashboard)
    val apps = mutableStateListOf<CarAppEntry>()
    /** All launchable apps in the preferred order, including hidden ones (for editing in settings). */
    val availableApps = mutableStateListOf<CarAppEntry>()
    var nowPlaying by mutableStateOf<NowPlaying?>(null)
    /** The navigation app whose map is shown on the dashboard. */
    var activeNavAppId by mutableStateOf<String?>(null)
    /** The navigation app the Maps tab and route pill open: the active one, else the first installed. */
    fun navApp(): CarAppEntry? = app(activeNavAppId) ?: apps.firstOrNull { it.isNav }
    /** The media app the dashboard's media card controls. */
    var activeMediaAppId by mutableStateOf<String?>(null)
    val notices = mutableStateListOf<CarNotice>()
    var drivingRestricted by mutableStateOf(false)
    var headUnitName by mutableStateOf("")
    var listening by mutableStateOf(false)
    /** Recent notifications (messages), newest first, for the notification centre. */
    val history = mutableStateListOf<CarNotice>()
    /** Notifications not seen in the notification centre yet. */
    var unseen by mutableStateOf(0)
    /** The dashboard's wallpaper: a built-in name, or "custom" with [wallpaperImage]. */
    var wallpaper by mutableStateOf("none")
    var wallpaperImage by mutableStateOf<Bitmap?>(null)
    /** The hosted navigation app's trip (next step, distances), for the cluster's turn card. */
    var trip by mutableStateOf<androidx.car.app.navigation.model.Trip?>(null)
    /** The package that sent [trip]: its maneuver icons are opened on that app's behalf. */
    var tripPackage by mutableStateOf<String?>(null)
    /** The weather next to the clock, if known and wanted. */
    var weather by mutableStateOf<Weather?>(null)
    /** The next calendar event, for the dashboard. */
    var nextEvent by mutableStateOf<NextEvent?>(null)
    /** The phone call ringing or on, if any. */
    var call by mutableStateOf<CarCall?>(null)
    /** The apps opened last, newest first (ids): the rail shows the recent ones. */
    val recentAppIds = mutableStateListOf<String>()
    /** The voice assistant showing as a bar over the screen (an app entry id), or null. */
    var assistantAppId by mutableStateOf<String?>(null)
    /** Phone-only assistant: the in-car voice panel is showing over the screen. */
    var assistantVoice by mutableStateOf(false)
    /** Package of the phone-only assistant the voice panel is for, or null. */
    var assistantVoicePackage by mutableStateOf<String?>(null)
    /** Bumped on each assistant button press so the voice panel starts a fresh listening session. */
    var assistantVoiceSession by mutableIntStateOf(0)
    /** Turn-by-turn from a navigation app running on the phone (Google Maps, Waze…). */
    var phoneGuidance by mutableStateOf<PhoneGuidance?>(null)
    /** Right-hand drive: the rail goes to the right, next to the driver. */
    var railOnRight by mutableStateOf(false)
    /** The driver sits on the right (right-hand drive): the voice button goes on that side. */
    var driverOnRight by mutableStateOf(false)
    /** The rail stays dark even with day colors (a setting). */
    var darkBar by mutableStateOf(false)
    /** The car screen's color theme, one of [dev.caraalink.carapp.fauto.Settings]'s `STYLE_*` constants. */
    var shellStyle by mutableStateOf(dev.caraalink.carapp.fauto.Settings.STYLE_MIDNIGHT)
    /** The car screen's layout, one of [dev.caraalink.carapp.fauto.Settings]'s `LAYOUT_*` constants. */
    var shellLayout by mutableStateOf(dev.caraalink.carapp.fauto.Settings.LAYOUT_CLASSIC)
    /** App icon mask shape, one of [dev.caraalink.carapp.fauto.Settings]'s `ICON_SHAPE_*` constants. */
    var iconShape by mutableStateOf(dev.caraalink.carapp.fauto.Settings.ICON_SHAPE_CIRCLE)
    /** The rail runs along the bottom instead of a side. */
    var railBottom by mutableStateOf(false)
    /** Dusk's rail starts collapsed (a setting: "Side bar: Auto-hide" / "Hide side bar"). */
    var railAutoHide by mutableStateOf(false)
    /** Dusk's Home starts in Map + Music focus instead of the Full widget view (a setting). */
    var homeMapMusicDefault by mutableStateOf(false)
    /** How much of Dusk Home's Map + Music row the music card takes, 0..1 (a setting). */
    var musicWidgetSize by mutableStateOf(0.5f)
    /** Spatial Glass frost: 0 = Clear … 1 = matte/frosted. */
    var spatialGlassFrost by mutableStateOf(0f)
    /** Spatial main-screen slot A value: "auto", "none" or an app id. */
    var spatialSlotA by mutableStateOf(dev.caraalink.carapp.fauto.Settings.SPATIAL_SLOT_AUTO)
    /** Spatial main-screen slot B value: "none" or an app id. */
    var spatialSlotB by mutableStateOf(dev.caraalink.carapp.fauto.Settings.SPATIAL_SLOT_NONE)
    /** Spatial split fraction for window A (resting ratio only, never full). */
    var spatialSplit by mutableStateOf(dev.caraalink.carapp.fauto.Settings.SPATIAL_SPLIT_DEFAULT)
    /** UI-only picker target slot (0/1) so Back closes the picker first. */
    var spatialPickerSlot by mutableStateOf<Int?>(null)
    /** App currently open fullscreen from a Spatial window; Back returns to the Dashboard. */
    var spatialFullscreenAppId by mutableStateOf<String?>(null)
    /** Pending fullscreen cover transition from a Spatial window; Back cancels it. */
    var spatialFullscreenPendingAppId by mutableStateOf<String?>(null)

    fun app(id: String?): CarAppEntry? = apps.firstOrNull { it.id == id }
}

/** A phone call, ringing or on, for the car's call card. */
@Stable
data class CarCall(val ringing: Boolean, val name: String, val sinceMs: Long)

/** Actions the car UI asks for; implemented by the session. */
interface CarActions {
    fun openApp(app: CarAppEntry)
    fun goHome()
    fun openLauncher()
    fun assistant()
    fun mediaPlayPause()
    fun mediaNext()
    fun mediaPrevious()
    fun dismissNotice(notice: CarNotice)
    fun answerCall()
    fun endCall()
    /** Navigate to a place (an address or a name) in the car's navigation app. */
    fun navigateTo(place: String)
    /** Set or clear a Spatial main-screen window slot (0/1; null closes). */
    fun setSpatialSlot(slot: Int, appId: String?)
    /** Set the persisted resting Spatial split ratio (sanitized, never full). */
    fun setSpatialSplit(ratio: Float)
    /** Open an app fullscreen from a Spatial window so Back returns to the Dashboard split. */
    fun openSpatialFullscreen(app: CarAppEntry) = openApp(app)
}
