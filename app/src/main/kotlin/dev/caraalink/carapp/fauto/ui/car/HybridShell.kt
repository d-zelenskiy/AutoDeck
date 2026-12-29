package dev.caraalink.carapp.fauto.ui.car

import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.Maneuver
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import dev.caraalink.R
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.SpatialDrive
import dev.caraalink.ui.theme.spatial.SpatialGlassTokens
import dev.caraalink.ui.theme.spatial.SpatialMapBackdrop
import dev.caraalink.ui.theme.spatial.SpatialMapState
import dev.caraalink.ui.theme.spatial.SpatialRoute
import dev.caraalink.ui.theme.spatial.SpatialTurn
import dev.caraalink.ui.theme.spatial.liquidGlass
import dev.caraalink.ui.theme.spatial.rememberSpatialMapState

/**
 * "Hybrid": AARE's one shell — a fixed left icon rail and a persistent bottom media/status bar
 * (both always on screen) around a dashboard that itself toggles between a map+widgets view and
 * a map+music view — matching the reference mockups in `CarUI/` (`hybrid.html` plus the
 * Midnight/Aurora/Forest/Light/Sport screenshots). It comes in 5 color themes, picked by
 * `state.shellStyle` (one of [Settings]'s `STYLE_*` constants); [HybridPalette] holds each
 * theme's colors.
 *
 * Maps/media/phone/messages *app* screens still come from [appContent]/[navMap] like every other
 * shell — this shell's own look lives in the rail, the bottom bar and the dashboard.
 */
internal data class HybridPalette(
    val bg: Brush,
    val card: Color,
    val card2: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val accent2: Color,
    val warn: Color,
    val bad: Color,
    val onAccent: Color,
    /** Aurora only: a distinct rail-pill color per tab, in rail order (home/nav/media/phone/chat/apps). */
    val railTints: List<Color>? = null,
)

private fun solid(c: Color) = SolidColor(c) as Brush

private val MidnightPalette = HybridPalette(
    bg = solid(Color(0xFF07090F)), card = Color(0xFF141925), card2 = Color(0xFF1B2232), line = Color(0xFF262E42),
    text = Color(0xFFF2F5FB), muted = Color(0xFF8A94AB), accent = Color(0xFF46E0C8), accent2 = Color(0xFF5B8CFF),
    warn = Color(0xFFFFB547), bad = Color(0xFFFF5D6C), onAccent = Color(0xFF07090F),
)

private val ForestPalette = HybridPalette(
    bg = solid(Color(0xFF0A1410)), card = Color(0xFF14241C), card2 = Color(0xFF1C3226), line = Color(0xFF2A4536),
    text = Color(0xFFEFF7F0), muted = Color(0xFF8FAE9B), accent = Color(0xFF5FD66C), accent2 = Color(0xFFA8E05A),
    warn = Color(0xFFFFB547), bad = Color(0xFFFF5D6C), onAccent = Color(0xFF0A1410),
)

private val LightPalette = HybridPalette(
    bg = solid(Color(0xFFF4F6F9)), card = Color(0xFFFFFFFF), card2 = Color(0xFFE9EDF3), line = Color(0xFFD7DEE8),
    text = Color(0xFF141A24), muted = Color(0xFF5B6678), accent = Color(0xFF1FB6A8), accent2 = Color(0xFF3D7CFF),
    warn = Color(0xFFCC7A00), bad = Color(0xFFD5323F), onAccent = Color(0xFFFFFFFF),
)

private val SportPalette = HybridPalette(
    bg = solid(Color(0xFF14151A)), card = Color(0xFF1E2027), card2 = Color(0xFF282A32), line = Color(0xFF3A3D47),
    text = Color(0xFFF4F4F6), muted = Color(0xFF96989F), accent = Color(0xFFFF4D3D), accent2 = Color(0xFFFF9A3D),
    warn = Color(0xFFFFB547), bad = Color(0xFFFF4D3D), onAccent = Color(0xFFFFFFFF),
)

private val AuroraRailTints = listOf(
    Color(0xFFFF5E9E), // home: pink
    Color(0xFF5B8CFF), // nav: blue
    Color(0xFFFF6B5E), // media: coral/red
    Color(0xFF4CD67A), // phone: green
    Color(0xFFB06BFF), // chat: purple
    Color(0xFFF2C94C), // apps: yellow
)

private val AuroraPalette = HybridPalette(
    bg = Brush.linearGradient(listOf(Color(0xFF241233), Color(0xFF3A1740), Color(0xFF461C33))),
    card = Color(0xFF2A1736), card2 = Color(0xFF3A2048), line = Color(0xFF4A2C5C),
    text = Color(0xFFF7F0FA), muted = Color(0xFFC3A9D6), accent = Color(0xFFFF5E9E), accent2 = Color(0xFFB06BFF),
    warn = Color(0xFFF2C94C), bad = Color(0xFFFF6B5E), onAccent = Color(0xFF241233), railTints = AuroraRailTints,
)

// Dusk: indigo-night background (a maroon glow top-left, a blue glow bottom-right, per
// `CarUI/dusk.html`'s radial gradients, approximated here as one diagonal sweep since Compose has
// no cheap multi-radial-gradient brush), coral/periwinkle accent duo, one consistent gradient on
// whichever rail tab is selected rather than Aurora's per-tab hues.
private val DuskPalette = HybridPalette(
    bg = Brush.linearGradient(listOf(Color(0xFF2A0F1C), Color(0xFF0B0E1F), Color(0xFF122048))),
    card = Color(0xFF171A2E), card2 = Color(0xFF1F2340), line = Color(0x24FFFFFF),
    text = Color(0xFFFFFFFF), muted = Color(0xFFBCC0D6), accent = Color(0xFFFF4D63), accent2 = Color(0xFF8B97FF),
    warn = Color(0xFFFFB547), bad = Color(0xFFFF7A8A), onAccent = Color(0xFFFFFFFF),
)

// Spatial Glass: the design brief's Tinted dark + Light glass palettes.
internal val SpatialTintedPalette = HybridPalette(
    bg = solid(Color(0xFF070A10)), card = Color(0xFF12161E), card2 = Color(0xFF1B2230), line = Color(0x24FFFFFF),
    text = Color(0xFFFFFFFF), muted = Color(0xFFC7D2E0), accent = Color(0xFF38BDF8), accent2 = Color(0xFF6366F1),
    warn = Color(0xFFFFB547), bad = Color(0xFFFF8A80), onAccent = Color(0xFF04121D),
)

internal val SpatialLightPalette = HybridPalette(
    bg = solid(Color(0xFFDCE9F5)), card = Color(0xFFF2F8FD), card2 = Color(0xFFDCEBF7), line = Color(0xFFB6C6D6),
    text = Color(0xFF0B1220), muted = Color(0xFF334155), accent = Color(0xFF0A6EA8), accent2 = Color(0xFF4F46E5),
    warn = Color(0xFFA15C00), bad = Color(0xFFB3261E), onAccent = Color(0xFFFFFFFF),
)

/**
 * The palette for the chosen theme, by day or night: the "Colors" setting (the car's day/night
 * signal, or always dark, or always light) picks [night]. For the dark themes night is the chosen
 * theme, while by day the surfaces stay the shared Light palette and the accent hues still follow
 * the selected style — each one as a deep light-safe shade (see [lightPaletteFor]). The Light theme
 * is the Light palette itself both day and night, with the same deep accents (>=4.5:1 on white).
 * Spatial Glass picks its own Tinted dark or Light glass palette directly.
 */
internal fun paletteFor(style: String, night: Boolean): HybridPalette = when {
    style == Settings.STYLE_SPATIAL -> if (night) SpatialTintedPalette else SpatialLightPalette
    night && style != Settings.STYLE_LIGHT -> paletteFor(style)
    else -> lightPaletteFor(style)
}

/**
 * The always-dark palette for the bars when "Dark bar" is on: the chosen theme, or Midnight when
 * the chosen theme is Light itself. Spatial Glass bars are dark tinted glass.
 */
internal fun barPaletteFor(style: String): HybridPalette = when (style) {
    Settings.STYLE_LIGHT -> MidnightPalette
    Settings.STYLE_SPATIAL -> SpatialTintedPalette
    else -> paletteFor(style)
}

internal fun paletteFor(style: String): HybridPalette = when (style) {
    Settings.STYLE_AURORA -> AuroraPalette
    Settings.STYLE_FOREST -> ForestPalette
    Settings.STYLE_LIGHT -> LightPalette
    Settings.STYLE_SPORT -> SportPalette
    Settings.STYLE_DUSK -> DuskPalette
    Settings.STYLE_SPATIAL -> SpatialTintedPalette
    else -> portedPaletteFor(style) ?: MidnightPalette
}

// Built on the light base scheme for a light palette: the roles not set here (inverse surfaces,
// scrims, disabled states) would otherwise stay the dark scheme's, on a light page.
internal fun colorSchemeFor(p: HybridPalette) = (if (p.text.luminance() < 0.5f) lightColorScheme() else darkColorScheme()).copy(
    background = p.card, // overridden per-pixel by the gradient-capable Box background below
    onBackground = p.text,
    surface = p.card,
    surfaceVariant = p.card2,
    surfaceContainerLowest = p.card,
    surfaceContainerLow = p.card,
    surfaceContainer = p.card,
    surfaceContainerHigh = p.card2,
    surfaceContainerHighest = p.card2,
    primary = p.accent,
    onPrimary = p.onAccent,
    primaryContainer = p.accent.copy(alpha = 0.22f),
    onPrimaryContainer = p.accent,
    secondaryContainer = p.card2,
    onSecondaryContainer = p.text,
    tertiary = p.accent2,
    onTertiary = p.onAccent,
    onSurface = p.text,
    onSurfaceVariant = p.muted,
    outline = p.line,
    outlineVariant = p.line,
    error = p.bad,
)

// ---------------------------------------------------------------- Classic's own contrast

/** WCAG contrast ratio between two opaque colors. */
private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return if (la > lb) la / lb else lb / la
}

/** [fill] nudged away from [on], a little at a time so its hue stays, until text in [on] reads on it (about 4:1). */
private fun readableFill(fill: Color, on: Color): Color {
    val toward = if (on.luminance() > 0.5f) Color.Black else Color.White
    var c = fill
    repeat(8) {
        if (contrast(c, on) >= 4f) return c
        c = lerp(c, toward, 0.07f)
    }
    return c
}

/** Minimum contrast of a day accent with white: white text on it reads and it reads as text on white cards. */
private const val LightAccentContrast = 4.5f

/** Smallest step toward black (Oklab: hue kept, chroma scales with lightness) reaching [ratio] against white; returns [c] if already enough. */
private fun accentOnLight(c: Color, ratio: Float = LightAccentContrast): Color {
    if (contrast(c, Color.White) >= ratio) return c
    var lo = 0f
    var hi = 1f
    repeat(14) {
        val mid = (lo + hi) / 2f
        if (contrast(lerp(c, Color.Black, mid), Color.White) >= ratio) hi = mid else lo = mid
    }
    return lerp(c, Color.Black, hi)
}

/** Day palette: LightPalette surfaces + the chosen style's own accent hues as deep light-safe shades; white onAccent + >=4.5:1 vs white. */
internal fun lightPaletteFor(style: String): HybridPalette {
    if (style == Settings.STYLE_SPATIAL) return SpatialLightPalette
    val source = paletteFor(style)
    return LightPalette.copy(
        accent = accentOnLight(source.accent),
        accent2 = accentOnLight(source.accent2),
        onAccent = Color.White,
        railTints = null,
    )
}

/**
 * The palette as the Classic layout uses it. The themes' own colors are tuned for the Dusk
 * layout's large glass panels; Classic packs more small text and thin edges on screen, read at a
 * glance from the driver's seat, so here:
 *  - secondary text sits closer to the primary text (the muted greys were faint on dark cards);
 *  - card edges and dividers are strong enough to see, so cards separate from the page;
 *  - raised surfaces (chips, tiles, the mic) are a clear step above the card they sit on;
 *  - the accent is adjusted until the text drawn on it reads (white on the Light theme's teal and
 *    on Sport's and Dusk's red did not).
 */
internal fun HybridPalette.forClassic(): HybridPalette {
    val light = text.luminance() < 0.5f
    return copy(
        muted = lerp(muted, text, 0.42f),
        line = lerp(line, text, if (light) 0.24f else 0.2f),
        card2 = lerp(card2, text, if (light) 0.06f else 0.08f),
        accent = readableFill(accent, onAccent),
        accent2 = readableFill(accent2, onAccent),
    )
}

/** The smallest text Classic draws: the rail's tab labels. (The theme's own labelSmall is 11 sp: unreadable in a car.) */
private val RailLabel = TextStyle(fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)

private val DotEnter = scaleIn(
    initialScale = 0.3f,
    animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
) + fadeIn(tween(90))
private val DotExit = scaleOut(targetScale = 0.6f, animationSpec = tween(110, easing = FastOutLinearInEasing)) + fadeOut(tween(90))

@Composable
private fun HybridPalette.UnseenDot(halo: Color) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(warn).border(2.dp, halo, CircleShape))
}

@Composable
private fun DotVisibility(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible = visible, modifier = modifier, enter = DotEnter, exit = DotExit) { content() }
}

// ---------------------------------------------------------------- bottom bar bell motion

/** Start-to-start period of the gentle idle sway (620 ms of movement + 3380 ms still). */
private const val BellSwayPeriodMs = 4_000L
/** Delay before the first sway when the bottom bar appears with unread messages already waiting. */
private const val BellInitialDelayMs = 1_500L
/** Pause after a strong arrival ring before the gentle idle loop resumes. */
private const val BellArrivalGraceMs = 3_000L

/** Change of [CarUiState.unseen] that the bell motion reacts to. Decreases that stay > 0 are ignored. */
private enum class BellEvent { Cleared, ExistingUnread, Arrival }

/** Today's date in the phone's language and order, from a skeleton such as "EEEEdMMMM". */
@Composable
private fun today(skeleton: String): String {
    val hour = System.currentTimeMillis() / 3_600_000
    return remember(skeleton, hour) {
        val pattern = android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), skeleton)
        android.text.format.DateFormat.format(pattern, java.util.Date()).toString()
    }
}

private class SpatialHost(val map: SpatialMapState)

/**
 * Spatial Glass backdrop host: real trip/phone guidance drives the route, real GPS drives motion
 * and the ego marker. When a hosted nav map is on screen the backdrop draws neither route nor ego,
 * so it never competes with the live map. Only composed while `STYLE_SPATIAL` is active.
 */
@Composable
private fun rememberSpatialHost(state: CarUiState): SpatialHost {
    val screen = state.screen
    val nav = state.app(state.activeNavAppId)
    val hosted = nav != null && (
        nav.kind == CarAppKind.NAVIGATION || nav.kind == CarAppKind.PROJECTED || nav.kind == CarAppKind.OFFLINE_MAP
        )
    val guidance = state.phoneGuidance
    // Spatial main-screen windows may host a navigation app in either slot: suppress the
    // backdrop's own route/ego/motion while that real nav map is on screen.
    val spatialWindows = if (state.shellStyle == Settings.STYLE_SPATIAL) spatialResolvedWindows(state) else emptyList()
    val onDashboardOrFallback = screen == CarScreen.Dashboard ||
        (screen is CarScreen.App && state.app(screen.appId) == null)
    val hostedMapVisible = if (state.shellStyle == Settings.STYLE_SPATIAL) {
        onDashboardOrFallback && spatialWindows.any { it.app.kind == CarAppKind.NAVIGATION }
    } else {
        screen == CarScreen.Dashboard && nav != null && (hosted || guidance == null)
    }
    val trip = state.trip
    val gps = rememberGpsDrive(enabled = !hostedMapVisible)
    val tripActive = trip != null
    val maneuverType = trip?.steps.orEmpty().firstOrNull()?.maneuver?.type ?: Maneuver.TYPE_UNKNOWN
    val route = remember(tripActive, maneuverType, guidance != null, hostedMapVisible) {
        when {
            hostedMapVisible -> SpatialRoute(active = false)
            tripActive -> SpatialRoute(active = true, turn = spatialTurnFor(maneuverType))
            guidance != null -> SpatialRoute(active = true, turn = SpatialTurn.STRAIGHT)
            else -> SpatialRoute(active = false)
        }
    }
    val drive = if (hostedMapVisible) {
        SpatialDrive()
    } else {
        SpatialDrive(speedKmh = gps.speedKmh, bearingDeg = gps.bearingDeg, hasFix = gps.hasFix)
    }
    val map = rememberSpatialMapState(
        route = route,
        drive = drive,
        dark = state.night,
        frost = state.spatialGlassFrost,
    )
    return remember(map) { SpatialHost(map) }
}

@Composable
internal fun HybridShell(
    state: CarUiState,
    actions: CarActions,
    appContent: @Composable (CarAppEntry, Modifier) -> Unit,
    navMap: @Composable (CarAppEntry, Modifier) -> Unit,
    overlay: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    tripIcon: @Composable (CarIcon, Color, String?, Int) -> Unit = { _, _, _, _ -> },
) {
    val spatial = state.shellStyle == Settings.STYLE_SPATIAL
    val spatialTokens = remember(state.night, state.spatialGlassFrost) {
        SpatialGlassTokens.forMode(state.night, state.spatialGlassFrost)
    }
    val palette = remember(state.shellStyle, state.night) {
        val p = paletteFor(state.shellStyle, state.night)
        // Spatial Glass uses its own palettes verbatim; other themes keep Classic contrast tuning.
        if (spatial) p else p.forClassic()
    }
    val missingAppScreen = (state.screen as? CarScreen.App)?.let { state.app(it.appId) == null } == true
    LaunchedEffect(state.screen, state.apps.size) {
        val current = state.screen
        if (spatial && current is CarScreen.App && state.app(current.appId) == null) {
            state.screen = CarScreen.Dashboard
        }
    }
    val spatialDashboardVisible = state.screen == CarScreen.Dashboard || (spatial && missingAppScreen)
    val spatialHost = if (spatial) rememberSpatialHost(state) else null
    val settingsChrome = remember(palette, spatialTokens, spatial) {
        if (spatial) spatialChrome(palette, spatialTokens, 26.dp, 14.dp)
        else classicChrome(palette, 26.dp, 14.dp)
    }
    // "Dark bar": the rail and the bottom bar keep the dark theme while the page has day colors.
    val darkBars = remember(state.shellStyle) {
        val p = barPaletteFor(state.shellStyle)
        if (spatial) p else p.forClassic()
    }
    val barPalette = if (state.darkBar) darkBars else palette
    val barTokens = remember(state.darkBar, spatialTokens, state.spatialGlassFrost) {
        if (state.darkBar) SpatialGlassTokens.forMode(true, state.spatialGlassFrost) else spatialTokens
    }
    val spatialSkin = remember(spatialHost, spatialTokens) {
        spatialHost?.let { SpatialSkin(spatialTokens, it.map) }
    }
    val barSpatialSkin = remember(spatialHost, barTokens) {
        spatialHost?.let { SpatialSkin(barTokens, it.map) }
    }
    val bars: @Composable (@Composable () -> Unit) -> Unit = { content ->
        if (barPalette === palette) {
            content()
        } else {
            MaterialTheme(colorScheme = colorSchemeFor(barPalette)) {
                if (barSpatialSkin != null) {
                    CompositionLocalProvider(
                        LocalSpatialSkin provides barSpatialSkin,
                        content = content,
                    )
                } else {
                    content()
                }
            }
        }
    }
    MaterialTheme(colorScheme = colorSchemeFor(palette)) {
        CompositionLocalProvider(
            LocalCarDimens provides LocalCarDimens.current.copy(cardRadius = 26.dp, gutter = 14.dp),
            LocalCarSettingsChrome provides settingsChrome,
            LocalCarSettingsCaps provides ClassicCaps,
            LocalContentColor provides palette.text,
            LocalSpatialSkin provides spatialSkin,
        ) {
            Box(
                Modifier.fillMaxSize().background(palette.bg)
                    .onPreviewKeyEvent {
                        CarFocusVisibility.keyInput = true
                        false
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press) CarFocusVisibility.keyInput = false
                            }
                        }
                    },
            ) {
                if (spatialHost != null) {
                    SpatialMapBackdrop(spatialHost.map, dark = state.night, modifier = Modifier.matchParentSize())
                }
                Row(Modifier.fillMaxSize().then(modifier)) {
                    // The rail follows the "Side bar" setting here too, not just in the Dusk layout.
                    if (!state.railOnRight) bars { HybridRail(state, actions, barPalette, edgeAtEnd = true) }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            val skin = LocalSpatialSkin.current
                            // Glass-capable native app screens keep the map visible through a lighter
                            // scrim; templates/CarPlay/hosted surfaces stay opaque for readability.
                            if (skin != null && state.screen is CarScreen.App && !(spatial && missingAppScreen)) {
                                val kind = state.app((state.screen as CarScreen.App).appId)?.kind
                                val scrim = when (kind) {
                                    CarAppKind.MEDIA, CarAppKind.MESSAGING, CarAppKind.PHONE,
                                    CarAppKind.SETTINGS, CarAppKind.NOTIFICATIONS -> skin.tokens.screenScrim
                                    else -> skin.tokens.appScrim
                                }
                                Box(Modifier.fillMaxSize().background(scrim))
                            }
                            when (val screen = state.screen) {
                                CarScreen.Dashboard -> if (spatial) {
                                    SpatialDashboard(state, actions, appContent, navMap, Modifier.fillMaxSize())
                                } else {
                                    HybridDashboard(state, actions, navMap, palette, Modifier.fillMaxSize().padding(16.dp))
                                }
                                CarScreen.Launcher -> DuskLauncher(state, actions, palette, Modifier.fillMaxSize())
                                is CarScreen.App -> {
                                    val app = state.app(screen.appId)
                                    if (app != null) appContent(app, Modifier.fillMaxSize())
                                    else if (spatial) SpatialDashboard(state, actions, appContent, navMap, Modifier.fillMaxSize())
                                    else HybridDashboard(state, actions, navMap, palette, Modifier.fillMaxSize().padding(16.dp))
                                }
                            }
                            overlay(Modifier.align(Alignment.BottomCenter))
                            NoticeOverlay(state, actions, Modifier.align(Alignment.TopCenter).padding(top = noticeOverlayTopInset(state)))
                            CallOverlay(state, actions, Modifier.align(Alignment.TopCenter))
                        }
                        // Spatial Dashboard's windows take the full content height: no bottom bar there.
                        if (!(spatial && spatialDashboardVisible)) {
                            bars { HybridBottomBar(state, actions, barPalette, tripIcon) }
                        }
                    }
                    if (state.railOnRight) bars { HybridRail(state, actions, barPalette, edgeAtEnd = false) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- rail

/**
 * The rail: the time and date and six tabs sharing the height the screen has. The voice mic
 * button is temporarily hidden (assistant work in progress; see TODO.md); [HybridMic] and
 * `actions.assistant()` remain so it can be restored. A hairline on its inner side
 * ([edgeAtEnd]: the right-hand side, for a rail on the left) parts it from the page, which a
 * same-colored flat panel did not.
 */
@Composable
private fun HybridRail(state: CarUiState, actions: CarActions, palette: HybridPalette, edgeAtEnd: Boolean) {
    val tints = palette.railTints
    val skin = LocalSpatialSkin.current
    if (skin != null) {
        // Floating glass capsule: ~104 dp wide inside the existing 116 dp rail slot, inset 12 dp.
        Box(Modifier.fillMaxHeight().width(116.dp).padding(horizontal = 6.dp, vertical = 12.dp)) {
            Column(
                Modifier.fillMaxSize()
                    .liquidGlass(skin.tokens, RoundedCornerShape(38.dp), skin.map, fill = skin.tokens.orbiterFill)
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HybridRailTabs(state, actions, palette, tints)
            }
        }
        return
    }
    val edge: @Composable () -> Unit = { Box(Modifier.fillMaxHeight().width(1.dp).background(palette.line)) }
    Row(Modifier.fillMaxHeight().background(palette.card)) {
        if (!edgeAtEnd) edge()
        Column(
            Modifier.fillMaxHeight().width(116.dp).padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HybridRailTabs(state, actions, palette, tints)
        }
        if (edgeAtEnd) edge()
    }
}

@Composable
private fun ColumnScope.HybridRailTabs(state: CarUiState, actions: CarActions, palette: HybridPalette, tints: List<Color>?) {
    val nav = state.navApp()
    val media = state.app(state.activeMediaAppId) ?: state.apps.firstOrNull { it.kind == CarAppKind.MEDIA }
    val phone = state.apps.firstOrNull { it.kind == CarAppKind.PHONE }
    val notif = state.apps.firstOrNull { it.kind == CarAppKind.NOTIFICATIONS }
    fun on(app: CarAppEntry?) = app != null && state.screen == CarScreen.App(app.id)
    Clock()
    Text(today("EEEd"), style = RailLabel, color = palette.muted, maxLines = 1)
    Spacer(Modifier.height(8.dp))
    // The tabs share the height there is: up to 88 dp each, and on a short screen they
    // shrink (dropping their labels first) instead of running off the rail.
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val tab = (maxHeight / 6).coerceIn(48.dp, 88.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            HybridTab("home", stringResource(R.string.dash_menu_home), state.screen == CarScreen.Dashboard, palette, tints?.getOrNull(0), tab) { actions.goHome() }
            HybridTab("nav", nav?.label ?: stringResource(R.string.dash_maps), on(nav), palette, tints?.getOrNull(1), tab) { nav?.let(actions::openApp) ?: actions.openLauncher() }
            HybridTab("media", media?.label ?: stringResource(R.string.media_fallback_label), on(media), palette, tints?.getOrNull(2), tab) { media?.let(actions::openApp) ?: actions.openLauncher() }
            HybridTab("phone", phone?.label ?: stringResource(R.string.setup_app_entry_phone), on(phone), palette, tints?.getOrNull(3), tab) { phone?.let(actions::openApp) ?: actions.openLauncher() }
            HybridTab("chat", stringResource(R.string.dash_messages), on(notif), palette, tints?.getOrNull(4), tab, badge = state.unseen > 0) { notif?.let(actions::openApp) ?: actions.openLauncher() }
            HybridTab("apps", stringResource(R.string.dash_menu_apps), state.screen == CarScreen.Launcher, palette, tints?.getOrNull(5), tab) { actions.openLauncher() }
        }
    }
}

/**
 * One rail tab. Selected, it is a solid accent fill with the icon and label in the accent's own
 * text color: the old 28 % tint with accent-colored text on top was the faintest thing on screen,
 * for the one item that says where you are.
 */
@Composable
private fun HybridTab(kind: String, label: String, selected: Boolean, palette: HybridPalette, tint: Color?, height: Dp, badge: Boolean = false, onClick: () -> Unit) {
    val fill = when {
        !selected -> null
        tint != null -> Brush.linearGradient(listOf(tint, lerp(tint, palette.accent2, 0.35f)))
        else -> Brush.linearGradient(listOf(palette.accent, palette.accent2))
    }
    val fg = if (selected) palette.onAccent else palette.muted
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.size(width = 98.dp, height = height).padding(vertical = 3.dp).clip(shape)
            .then(if (fill != null) Modifier.background(fill) else Modifier)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                HybridIcon(kind, fg, 30.dp)
                DotVisibility(
                    visible = badge,
                    modifier = Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp),
                ) {
                    palette.UnseenDot(palette.card)
                }
            }
            if (height >= 68.dp) {
                Spacer(Modifier.height(3.dp))
                Text(label, style = RailLabel, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
            }
        }
    }
}

@Composable
private fun HybridMic(listening: Boolean, palette: HybridPalette, onClick: () -> Unit) {
    val ring = Brush.sweepGradient(listOf(palette.accent, palette.accent2, palette.warn, palette.bad, palette.accent))
    Box(
        Modifier.size(68.dp).clip(CircleShape).background(ring).padding(3.dp).clip(CircleShape)
            .background(if (listening) palette.accent else palette.card2).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        HybridIcon("mic", if (listening) palette.onAccent else palette.text, 28.dp)
    }
}

// ---------------------------------------------------------------- bottom bar

/**
 * The bottom bar: what's playing and its controls, the route, notifications, the phone's status.
 * Its top edge is the divider from the page and, while something plays, the playback progress.
 */
@Composable
private fun HybridBottomBar(
    state: CarUiState,
    actions: CarActions,
    palette: HybridPalette,
    tripIcon: @Composable (CarIcon, Color, String?, Int) -> Unit,
) {
    val np = state.nowPlaying
    val media = state.app(np?.appId ?: state.activeMediaAppId)
    val guidance = state.phoneGuidance
    val notif = state.apps.firstOrNull { it.kind == CarAppKind.NOTIFICATIONS }
    val navApp = state.navApp()
    val onMediaApp = (state.screen as? CarScreen.App)?.let { state.app(it.appId)?.kind } == CarAppKind.MEDIA
    val progress = rememberAnimatedPlaybackFraction(
        if (!onMediaApp && np != null && np.durationMs > 0) np else null,
    )
    // Unread bell motion: one coordinator drives ring/scale/dot from a single snapshotFlow of
    // state.unseen so the idle sway, arrival one-shot and clear always replace each other cleanly.
    val context = LocalContext.current
    val reduceMotion = remember(context) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val bellRing = remember { Animatable(0f) }
    val bellScale = remember { Animatable(1f) }
    val bellDotScale = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        if (reduceMotion) return@LaunchedEffect
        suspend fun snapNeutral() {
            bellRing.snapTo(0f)
            bellScale.snapTo(1f)
            bellDotScale.snapTo(1f)
        }
        // Gentle idle sway, once per 4 s period (start-to-start): 620 ms movement + 3380 ms still.
        suspend fun swayOnce() = coroutineScope {
            launch {
                bellRing.animateTo(3.5f, tween(110, easing = LinearOutSlowInEasing))
                bellRing.animateTo(-2.8f, tween(140, easing = FastOutSlowInEasing))
                bellRing.animateTo(1.6f, tween(130, easing = FastOutSlowInEasing))
                bellRing.animateTo(-0.6f, tween(110, easing = FastOutSlowInEasing))
                bellRing.animateTo(0f, tween(130, easing = FastOutSlowInEasing))
            }
            launch {
                bellScale.animateTo(1.03f, tween(130, easing = LinearOutSlowInEasing))
                bellScale.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
            }
            launch {
                bellDotScale.animateTo(1.16f, tween(130, easing = LinearOutSlowInEasing))
                bellDotScale.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
            }
        }
        suspend fun swayLoop() {
            while (isActive) {
                val started = android.os.SystemClock.uptimeMillis()
                swayOnce()
                val remaining = BellSwayPeriodMs - (android.os.SystemClock.uptimeMillis() - started)
                if (remaining > 0) delay(remaining)
            }
        }
        // Strong one-shot ring for a new arrival; cancels whatever was playing (collectLatest).
        suspend fun arrivalRing() = coroutineScope {
            launch {
                bellRing.animateTo(11f, tween(90, easing = LinearOutSlowInEasing))
                bellRing.animateTo(-8.5f, tween(130, easing = FastOutSlowInEasing))
                bellRing.animateTo(5.5f, tween(110, easing = FastOutSlowInEasing))
                bellRing.animateTo(-2.5f, tween(90, easing = FastOutSlowInEasing))
                bellRing.animateTo(0f, tween(120, easing = FastOutSlowInEasing))
            }
            launch {
                bellScale.animateTo(1.07f, tween(90, easing = LinearOutSlowInEasing))
                bellScale.animateTo(1f, tween(170, easing = FastOutSlowInEasing))
            }
            launch {
                bellDotScale.animateTo(1.22f, tween(100, easing = LinearOutSlowInEasing))
                bellDotScale.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
            }
        }
        var previous: Int? = null
        snapshotFlow { state.unseen }
            .transform { current ->
                val prev = previous
                previous = current
                // A decrease that stays > 0 changes nothing for the motion; don't restart anything.
                val event = when {
                    current <= 0 -> BellEvent.Cleared
                    prev == null -> BellEvent.ExistingUnread
                    current > prev -> BellEvent.Arrival
                    else -> null
                }
                if (event != null) emit(event)
            }
            .collectLatest { event ->
                when (event) {
                    BellEvent.Cleared -> snapNeutral()
                    BellEvent.ExistingUnread -> {
                        // Already unread at composition: no strong ring, just a delayed gentle sway.
                        snapNeutral()
                        delay(BellInitialDelayMs)
                        swayLoop()
                    }
                    BellEvent.Arrival -> {
                        // Snap neutral first so re-arrivals never layer; then one-shot + grace + sway.
                        snapNeutral()
                        arrivalRing()
                        delay(BellArrivalGraceMs)
                        swayLoop()
                    }
                }
            }
    }
    val skin = LocalSpatialSkin.current
    val capsule = skin != null
    Column(
        if (capsule) {
            // Floating glass capsule: inset 12 dp horizontal / 10 dp bottom, ~84 dp tall.
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
        } else {
            Modifier.fillMaxWidth().background(palette.card)
        },
    ) {
        val bodyModifier = if (skin != null) {
            Modifier.fillMaxWidth().height(84.dp)
                .liquidGlass(skin.tokens, RoundedCornerShape(26.dp), skin.map, fill = skin.tokens.fill)
        } else {
            Modifier.fillMaxWidth()
        }
        Column(bodyModifier) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(palette.line)) {
            if (!onMediaApp && np != null && np.durationMs > 0) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress)
                    .background(Brush.horizontalGradient(listOf(palette.accent, palette.accent2))))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(if (capsule) 81.dp else 96.dp)) {
            // The route pill is the one thing a narrow head unit can do without: the rail's Maps tab is right there.
            // Measure against the pre-inset width so the capsule's 12 dp side margins don't drop the pill.
            val boxWidth = maxWidth + if (capsule) 24.dp else 0.dp
            val roomy = boxWidth >= 900.dp
            Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!onMediaApp) {
                    Row(
                        Modifier.weight(1.2f).clip(RoundedCornerShape(20.dp)).clickable { media?.let(actions::openApp) ?: actions.openLauncher() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MiniArt(np, palette, 68.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(np?.title ?: media?.label ?: stringResource(R.string.media_nothing_playing), style = MaterialTheme.typography.labelLarge, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val subtitle = np?.subtitle ?: if (media != null) stringResource(R.string.media_nothing_playing) else ""
                            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.labelMedium, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    RoundIcon(Icons.Rounded.SkipPrevious, stringResource(R.string.media_action_previous), filled = false) { actions.mediaPrevious() }
                    RoundIcon(if (np?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(R.string.media_action_play_pause), filled = true) { actions.mediaPlayPause() }
                    RoundIcon(Icons.Rounded.SkipNext, stringResource(R.string.media_action_next), filled = false) { actions.mediaNext() }
                    if (roomy) {
                        Spacer(Modifier.width(14.dp))
                        val pill = RoundedCornerShape(22.dp)
                        Row(
                            Modifier.weight(1f).height(68.dp).clip(pill).background(palette.card2).border(1.dp, palette.line, pill)
                                .clickable { navApp?.let(actions::openApp) ?: actions.openLauncher() }.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(palette.accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                                HybridIcon("nav", if (palette.text.luminance() < 0.5f) palette.accent else lerp(palette.accent, Color.White, 0.25f), 22.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(guidance?.primary ?: state.trip?.let { stringResource(R.string.dash_on_route) } ?: stringResource(R.string.dash_no_route), style = MaterialTheme.typography.labelLarge, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (guidance?.secondary?.isNotEmpty() == true) {
                                    Text(guidance.secondary, style = MaterialTheme.typography.labelMedium, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                } else {
                    // While a media app is open the media/transport block is hidden: show weather
                    // and the active route (or a quiet idle nav plate) in the freed slot instead.
                    MediaAppBarSlot(state, actions, palette, tripIcon, Modifier.weight(1f))
                }
                Spacer(Modifier.width(14.dp))
                Box(
                    Modifier.size(68.dp).clip(CircleShape).background(palette.card2).border(1.dp, palette.line, CircleShape)
                        .clickable(onClickLabel = stringResource(R.string.dash_messages)) { notif?.let(actions::openApp) ?: actions.openLauncher() },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(28.dp)) {
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                rotationZ = bellRing.value
                                scaleX = bellScale.value
                                scaleY = bellScale.value
                                transformOrigin = TransformOrigin(0.5f, 0.2f)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            HybridIcon("bell", if (state.unseen > 0) palette.warn else palette.text, 28.dp)
                        }
                        DotVisibility(
                            visible = state.unseen > 0,
                            modifier = Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp),
                        ) {
                            Box(
                                Modifier.graphicsLayer {
                                    scaleX = bellDotScale.value
                                    scaleY = bellDotScale.value
                                    transformOrigin = TransformOrigin.Center
                                },
                            ) {
                                palette.UnseenDot(palette.card2)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                PhoneStatusCluster(
                    StatusColors(palette.text, palette.muted, palette.bad, palette.card),
                    if (boxWidth >= 760.dp) StatusLayout.Bar else StatusLayout.BatteryOnly,
                )
            }
        }
        }
    }
}

@Composable
internal fun MiniArt(np: NowPlaying?, palette: HybridPalette, size: Dp = 56.dp) {
    val shape = RoundedCornerShape(size * 0.22f)
    if (np?.art != null) {
        Image(np.art.asImageBitmap(), null, Modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
    } else {
        Box(Modifier.size(size).clip(shape).background(palette.card2), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.MusicNote, null, tint = palette.muted, modifier = Modifier.size(size * 0.45f))
        }
    }
}

// ---------------------------------------------------------------- dashboard

@Composable
private fun HybridDashboard(state: CarUiState, actions: CarActions, navMap: @Composable (CarAppEntry, Modifier) -> Unit, palette: HybridPalette, modifier: Modifier) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(greeting(), style = MaterialTheme.typography.headlineSmall, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(today("EEEEdMMMM"), style = MaterialTheme.typography.labelLarge, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.weather != null) {
                val pill = RoundedCornerShape(28.dp)
                val skin = LocalSpatialSkin.current
                val pillModifier = if (skin != null) {
                    Modifier.height(56.dp).liquidGlass(skin.tokens, pill, skin.map, fill = skin.tokens.chipFill, drawShadow = false)
                        .padding(horizontal = 18.dp)
                } else {
                    Modifier.height(56.dp).clip(pill).background(palette.card).border(1.dp, palette.line, pill).padding(horizontal = 18.dp)
                }
                Box(pillModifier, contentAlignment = Alignment.Center) {
                    WeatherChip(state.weather)
                }
                Spacer(Modifier.width(12.dp))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            NavCard(state, actions, navMap, Modifier.weight(1.3f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                RecentCard(state, actions, palette, Modifier.weight(1f).fillMaxWidth())
                RecentAppsCard(state, actions, palette, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** Recent apps: the last 3-4 opened apps; tapping a tile opens the app, tapping the card opens the launcher. */
@Composable
private fun RecentAppsCard(state: CarUiState, actions: CarActions, palette: HybridPalette, modifier: Modifier) {
    val accentIcon = if (palette.text.luminance() < 0.5f) palette.accent else lerp(palette.accent, Color.White, 0.25f)
    val allAppsLabel = stringResource(R.string.dash_all_apps)
    Card(modifier, onClick = { actions.openLauncher() }, onClickLabel = allAppsLabel) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val innerW = maxWidth - 32.dp
            val columns = if (innerW >= 304.dp) 4 else 3
            val shown = state.recentAppIds
                .mapNotNull { state.app(it) }
                .filter { it.kind != CarAppKind.EXIT }
                .distinctBy { it.id }
                .take(columns)
            val labelH = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
            val headerH = labelH
            val bodyH = maxHeight - 32.dp - headerH - 4.dp
            val colW = innerW / columns
            val D = minOf(colW - 8.dp, bodyH - labelH - 4.dp).coerceIn(40.dp, 64.dp)
            val iconDp = (D.value * 0.62f).roundToInt()
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.dash_recent_apps),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.dash_all_apps),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(4.dp))
                if (shown.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.dash_recent_apps_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        shown.forEach { app ->
                            RecentAppShortcut(app, actions, palette, D, iconDp, accentIcon, Modifier.width(colW))
                        }
                        if (shown.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentAppShortcut(
    app: CarAppEntry,
    actions: CarActions,
    palette: HybridPalette,
    D: Dp,
    iconDp: Int,
    accentIcon: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = app.label) { actions.openApp(app) }
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // Shape goes on the circle background/border, not a clip: a standalone badge on the
        // AppIcon must not be clipped by the circle.
        Box(
            Modifier.size(D).background(palette.card2, CircleShape).border(1.dp, palette.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AppIcon(app, iconDp, tint = accentIcon)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            app.label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

/** The last couple of notifications, or an empty state, with a count of the unseen ones. */
@Composable
private fun RecentCard(state: CarUiState, actions: CarActions, palette: HybridPalette, modifier: Modifier) {
    val recent = state.history.take(2)
    Card(
        modifier,
        onClick = { state.apps.firstOrNull { it.kind == CarAppKind.NOTIFICATIONS }?.let(actions::openApp) },
        onClickLabel = stringResource(R.string.notif_title),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Pick 1 or 2 rows from the height actually available inside the card, using the
            // current typography line heights so large fonts drop to one row instead of clipping.
            val labelH = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
            val bodyH = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
            val headerH = labelH + 2.dp // the unseen pill adds 1 dp above and below the label
            val rowH = maxOf(30.dp, bodyH) + 10.dp // 5 dp vertical padding each side
            val twoRowsH = headerH + 6.dp + rowH * 2 + 6.dp
            val lines = if (maxHeight - 32.dp >= twoRowsH) 2 else 1
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.dash_messages), style = MaterialTheme.typography.labelMedium, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (state.unseen > 0) {
                        Box(Modifier.clip(CircleShape).background(palette.warn).padding(horizontal = 12.dp, vertical = 1.dp)) {
                            Text("${state.unseen}", style = MaterialTheme.typography.labelMedium, color = Color(0xFF1A1200))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (recent.isEmpty()) {
                    Text(stringResource(R.string.dash_no_messages), style = MaterialTheme.typography.bodySmall, color = palette.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        recent.take(lines).forEach { n ->
                            RecentNoticeRow(n, state.drivingRestricted, palette)
                        }
                    }
                }
            }
        }
    }
}

/** One notification on the home card: contact icon with the source-app badge, then title + preview. */
@Composable
private fun RecentNoticeRow(n: CarNotice, driving: Boolean, palette: HybridPalette, modifier: Modifier = Modifier) {
    val preview = if (driving && n.message) stringResource(R.string.notif_new_message_placeholder) else n.text
    val title = n.title
    val description = listOf(n.sourceLabel, title, preview).filter { it.isNotBlank() }.joinToString(": ")
    val mainIcon = n.icon ?: n.sourceIcon
    val contactIcon = n.icon
    // A distinct source-app badge only when the contact icon is the main icon; the same bitmap is one icon.
    val badge = n.sourceIcon?.takeIf { contactIcon != null && it !== contactIcon && !it.sameAs(contactIcon) }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth()
            .clip(shape)
            .background(palette.card2)
            .border(1.dp, palette.line, shape)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            if (mainIcon != null) {
                Image(
                    mainIcon.asImageBitmap(), null,
                    Modifier.size(30.dp).clip(CircleShape).background(palette.card),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(palette.card).border(1.dp, palette.line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Notifications, null, tint = palette.muted, modifier = Modifier.size(16.dp))
                }
            }
            if (badge != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd).size(17.dp).clip(CircleShape).background(palette.card2),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(badge.asImageBitmap(), null, Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            buildAnnotatedString {
                if (title.isNotBlank()) {
                    withStyle(SpanStyle(color = palette.text, fontWeight = FontWeight.Medium)) { append(title) }
                    withStyle(SpanStyle(color = palette.muted)) { append(": ") }
                }
                withStyle(SpanStyle(color = palette.muted)) { append(preview) }
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * "Good morning/afternoon/evening/night" by the phone's clock, in the phone's language.
 * Morning 05:00–11:59, afternoon 12:00–17:59, evening 18:00–22:59, night 23:00–04:59.
 */
@Composable
internal fun greeting(): String {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return stringResource(when {
        hour in 5..11 -> R.string.dash_greeting_morning
        hour in 12..17 -> R.string.dash_greeting_afternoon
        hour in 18..22 -> R.string.dash_greeting_evening
        else -> R.string.dash_greeting_night
    })
}

// ---------------------------------------------------------------- icons

/**
 * Stroke-only icons matching `hybrid.html`'s own inline SVGs (same path data, same 24x24 viewBox,
 * same 1.8 stroke width) — simple enough to redraw directly rather than approximate with a
 * differently-shaped Material icon.
 */
@Composable
internal fun HybridIcon(kind: String, tint: Color, sizeDp: Dp) {
    val glyph = when (kind) {
        "home" -> "home"
        "nav" -> "navigate"
        "media" -> "music"
        "phone" -> "phone"
        "chat" -> "chat"
        "apps" -> "apps"
        "bell" -> "notifications"
        "work" -> "briefcase"
        else -> null
    }
    if (glyph != null) {
        CarGlyph(glyph, null, tint, Modifier.size(sizeDp))
        return
    }
    val strokePx = with(LocalDensity.current) { 1.8.dp.toPx() }
    // Parsed once per icon, not on every draw pass: these sit in the always-visible rail and bar.
    val parsed = remember { HashMap<String, androidx.compose.ui.graphics.Path>() }
    Canvas(Modifier.size(sizeDp)) {
        val s = size.width / 24f
        if (s <= 0f) return@Canvas
        scale(s, s, pivot = Offset.Zero) {
            val stroke = Stroke(width = strokePx / s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun path(d: String) = drawPath(parsed.getOrPut(d) { PathParser().parsePathString(d).toPath() }, tint, style = stroke)
            when (kind) {
                "home" -> path("M3 11l9-8 9 8v9a1 1 0 01-1 1h-5v-6H9v6H4a1 1 0 01-1-1z")
                "nav" -> path("M12 2l8 19-8-4-8 4z")
                "media" -> { drawCircle(tint, radius = 9f, center = Offset(12f, 12f), style = stroke); path("M10 8.5v7l6-3.5z") }
                "phone" -> path("M5 4h4l2 5-2.5 1.5a11 11 0 005 5L15 13l5 2v4a2 2 0 01-2 2A16 16 0 013 6a2 2 0 012-2z")
                "chat" -> path("M4 5h16v11H9l-5 4z")
                "apps" -> listOf(4f to 4f, 14f to 4f, 4f to 14f, 14f to 14f).forEach { (x, y) ->
                    drawRoundRect(tint, topLeft = Offset(x, y), size = Size(6f, 6f), cornerRadius = CornerRadius(1.5f), style = stroke)
                }
                "mic" -> { drawRoundRect(tint, topLeft = Offset(9f, 3f), size = Size(6f, 12f), cornerRadius = CornerRadius(3f), style = stroke); path("M5 11a7 7 0 0014 0M12 18v3") }
                "bell" -> { path("M6 16V11a6 6 0 0112 0v5l2 2H4z"); path("M10 21h4") }
                "work" -> { path("M4 8h16v11H4z"); path("M9 8V5h6v3"); path("M4 13h16") }
            }
        }
    }
}
