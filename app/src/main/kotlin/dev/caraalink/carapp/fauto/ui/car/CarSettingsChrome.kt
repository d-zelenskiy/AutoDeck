package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.caraalink.ui.theme.spatial.SpatialTokens

/** Which side-bar choices the car settings screen may offer for this shell. */
enum class RailChoice { NONE, SIDE_ONLY, WITH_AUTO_HIDE }

/**
 * Shell-specific visual tokens for the one shared car settings screen. Each shell supplies its
 * own values alongside [LocalCarDimens] so every layout keeps its own material (Classic's solid
 * cards, Dusk's glass panels + gradient selection, CarPlay's white glass, Strada/Cockpit palettes)
 * without forking the settings code.
 */
@Immutable
data class CarSettingsChrome(
    val cardFill: Color,
    val cardBorder: Color,
    val tileFill: Color,
    val tileBorder: Color,
    val text: Color,
    val muted: Color,
    val divider: Color,
    val accent: Color,
    val selectedFill: Color?,
    val selectedContent: Color,
    val selectedBorder: Brush?,
    val selectedBorderWidth: Dp,
    val switchOnTrack: Color,
    val switchOnThumb: Color,
    val switchOffTrack: Color,
    val switchOffBorder: Color,
    val switchOffThumb: Color,
    val warnFill: Color,
    val warnContent: Color,
    val dialogFill: Color,
    val cardRadius: Dp,
    val gutter: Dp,
    val showSidebar: Boolean,
    /** Optional gradient for the ON switch track, so Dusk's active controls share the rail's accent→accent2 gradient. */
    val switchOnBrush: Brush? = null,
)

/** Which controls a shell actually uses; inert controls are hidden rather than shown dead. */
@Immutable
data class CarSettingsCaps(
    val dayNight: Boolean,
    val railChoice: RailChoice,
    val darkBar: Boolean,
    val colorStyle: Boolean,
    val icons: Boolean,
)

private val FallbackChrome = CarSettingsChrome(
    cardFill = Color(0xFF171A2E),
    cardBorder = Color(0x24FFFFFF),
    tileFill = Color(0xFF1F2340),
    tileBorder = Color(0x24FFFFFF),
    text = Color.White,
    muted = Color(0xFFBCC0D6),
    divider = Color(0x24FFFFFF),
    accent = Color(0xFFFF4D63),
    selectedFill = Color(0xFF1F2340),
    selectedContent = Color.White,
    selectedBorder = SolidColor(Color(0xFFFF4D63)),
    selectedBorderWidth = 2.dp,
    switchOnTrack = Color(0xFFFF4D63),
    switchOnThumb = Color.White,
    switchOffTrack = Color(0xFF1F2340),
    switchOffBorder = Color(0x24FFFFFF),
    switchOffThumb = Color(0xFFBCC0D6),
    warnFill = Color(0xFFFFB547).copy(alpha = 0.18f),
    warnContent = Color(0xFFFFB547),
    dialogFill = Color(0xFF171A2E),
    cardRadius = 24.dp,
    gutter = 16.dp,
    showSidebar = false,
)

val LocalCarSettingsChrome = staticCompositionLocalOf { FallbackChrome }
val LocalCarSettingsCaps = staticCompositionLocalOf {
    CarSettingsCaps(
        dayNight = true,
        railChoice = RailChoice.WITH_AUTO_HIDE,
        darkBar = true,
        colorStyle = true,
        icons = true,
    )
}

/** Classic (HybridShell): solid cards, accent-outlined selection, accent switches. */
internal fun classicChrome(p: HybridPalette, cardRadius: Dp, gutter: Dp): CarSettingsChrome = CarSettingsChrome(
    cardFill = p.card,
    cardBorder = p.line,
    tileFill = p.card2,
    tileBorder = p.line,
    text = p.text,
    muted = p.muted,
    divider = p.line,
    accent = p.accent,
    selectedFill = p.card2,
    selectedContent = p.text,
    selectedBorder = SolidColor(p.accent),
    selectedBorderWidth = 2.dp,
    switchOnTrack = p.accent,
    switchOnThumb = p.onAccent,
    switchOffTrack = p.card2,
    switchOffBorder = p.line,
    switchOffThumb = p.muted,
    warnFill = p.warn.copy(alpha = 0.18f),
    warnContent = p.warn,
    dialogFill = p.card,
    cardRadius = cardRadius,
    gutter = gutter,
    showSidebar = false,
)

/** Dusk (DuskUIShell): translucent panels, card2 selection with accent→accent2 gradient border. */
internal fun duskChrome(p: HybridPalette, cardRadius: Dp, gutter: Dp): CarSettingsChrome = CarSettingsChrome(
    cardFill = p.card.copy(alpha = 0.55f),
    cardBorder = p.line,
    tileFill = p.card2,
    tileBorder = p.line,
    text = p.text,
    muted = p.muted,
    divider = p.line,
    accent = p.accent,
    selectedFill = p.card2,
    selectedContent = Color.White,
    selectedBorder = Brush.linearGradient(listOf(p.accent, p.accent2)),
    selectedBorderWidth = 2.dp,
    switchOnTrack = p.accent,
    switchOnThumb = p.onAccent,
    switchOffTrack = p.card2,
    switchOffBorder = p.line,
    switchOffThumb = p.muted,
    warnFill = p.warn.copy(alpha = 0.18f),
    warnContent = p.warn,
    dialogFill = p.card,
    cardRadius = cardRadius,
    gutter = gutter,
    showSidebar = true,
    switchOnBrush = Brush.linearGradient(listOf(p.accent, p.accent2)),
)

/** Spatial Glass (HybridShell): translucent-safe cards and chips over the shell's app scrim. */
internal fun spatialChrome(p: HybridPalette, tokens: SpatialTokens, cardRadius: Dp, gutter: Dp): CarSettingsChrome = CarSettingsChrome(
    // Tinted #12161E @0.74 / Light #FFFFFF @0.66: translucent glass safe over the lighter screen scrim.
    cardFill = if (tokens.dark) Color(0xFF12161E).copy(alpha = 0.74f) else Color(0xFFFFFFFF).copy(alpha = 0.66f),
    cardBorder = tokens.rimColors.first(),
    tileFill = tokens.chipFill,
    tileBorder = p.line,
    text = p.text,
    muted = p.muted,
    divider = p.line,
    accent = p.accent,
    selectedFill = tokens.chipActive,
    selectedContent = p.text,
    selectedBorder = SolidColor(p.accent),
    selectedBorderWidth = 2.dp,
    switchOnTrack = p.accent,
    switchOnThumb = p.onAccent,
    switchOffTrack = tokens.chipFill,
    switchOffBorder = p.line,
    switchOffThumb = p.muted,
    warnFill = p.warn.copy(alpha = 0.18f),
    warnContent = p.warn,
    dialogFill = if (tokens.dark) Color(0xFF12161E) else Color(0xFFFFFFFF),
    cardRadius = cardRadius,
    gutter = gutter,
    showSidebar = false,
)

internal val ClassicCaps = CarSettingsCaps(
    dayNight = true,
    railChoice = RailChoice.SIDE_ONLY,
    darkBar = true,
    colorStyle = true,
    icons = true,
)

internal val DuskCaps = CarSettingsCaps(
    dayNight = true,
    railChoice = RailChoice.WITH_AUTO_HIDE,
    darkBar = true,
    colorStyle = true,
    icons = true,
)

internal val CarPlayCaps = CarSettingsCaps(
    dayNight = false,
    railChoice = RailChoice.SIDE_ONLY,
    darkBar = false,
    colorStyle = false,
    icons = true,
)

internal val StradaCaps = CarSettingsCaps(
    dayNight = true,
    railChoice = RailChoice.NONE,
    darkBar = false,
    colorStyle = false,
    icons = true,
)

internal val CockpitCaps = CarSettingsCaps(
    dayNight = false,
    railChoice = RailChoice.NONE,
    darkBar = false,
    colorStyle = false,
    icons = true,
)
