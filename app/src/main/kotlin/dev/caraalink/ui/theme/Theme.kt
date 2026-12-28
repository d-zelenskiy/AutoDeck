package dev.caraalink.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import androidx.preference.PreferenceManager
import dev.caraalink.desktop.LauncherColors
import dev.caraalink.desktop.LauncherTheme
import dev.caraalink.settings.AppSettings

/** Immutable snapshot of the dashboard tokens derived from a [LauncherColors] palette. */
data class DashPalette(
    val background: Color,
    val tile: Color,
    val tileBorder: Color,
    val track: Color,
    val teal: Color,
    val cyan: Color,
    val amber: Color,
    val orange: Color,
    val text: Color,
    val muted: Color,
    val glowTeal: Color,
    val glowAmber: Color,
    val glowIdle: Color,
    val sheet: Color,
    val onAlert: Color,
) {
    companion object {
        /** Legacy dark dashboard values, kept as the pre-apply default. */
        val Default = DashPalette(
            background = Color(0xFF0A0E12),
            tile = Color(0xFF121A20),
            tileBorder = Color(0xFF1D2A31),
            track = Color(0xFF16252B),
            teal = Color(0xFF5EEAD4),
            cyan = Color(0xFF22D3EE),
            amber = Color(0xFFFBBF24),
            orange = Color(0xFFF97316),
            text = Color(0xFFE8F1F2),
            muted = Color(0xFF8AA3A8),
            glowTeal = Color(0xFF0F2A2E),
            glowAmber = Color(0xFF2A1D0A),
            glowIdle = Color(0xFF0E1D22),
            sheet = Color(0xFF10171C),
            onAlert = Color(0xFF1A0F02),
        )
    }
}

private fun blend(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

private fun paletteFor(c: LauncherColors, dark: Boolean): DashPalette {
    val amber = if (dark) Color(0xFFFBBF24) else Color(0xFF92400E)
    return DashPalette(
        background = c.bg,
        tile = c.surface,
        tileBorder = blend(c.surface, c.outlineVariant, 0.5f),
        track = if (dark) c.surfaceLow else blend(c.surfaceLow, c.onSurfaceVariant, 0.22f),
        teal = c.primary,
        cyan = if (dark) c.onPrimaryContainer else c.primary,
        amber = amber,
        orange = if (dark) Color(0xFFF97316) else Color(0xFFC2410C),
        text = c.onSurface,
        muted = c.onSurfaceVariant,
        glowTeal = if (dark) blend(c.bg, c.primary, 0.16f) else c.primaryContainer,
        glowAmber = if (dark) blend(c.bg, amber, 0.16f) else blend(c.bg, amber, 0.18f),
        glowIdle = if (dark) c.surfaceLow else blend(c.bg, Color.White, 0.6f),
        sheet = c.surfaceLow,
        onAlert = if (dark) Color(0xFF1A0F02) else Color.White,
    )
}

/** Dashboard palette: follows the car launcher's Material You theme, teal when fine, amber when alerting. */
object Dash {
    private var palette by mutableStateOf(DashPalette.Default)

    val Background: Color get() = palette.background
    val Tile: Color get() = palette.tile
    val TileBorder: Color get() = palette.tileBorder
    val Track: Color get() = palette.track
    val Teal: Color get() = palette.teal
    val Cyan: Color get() = palette.cyan
    val Amber: Color get() = palette.amber
    val Orange: Color get() = palette.orange
    val Text: Color get() = palette.text
    val Muted: Color get() = palette.muted
    val GlowTeal: Color get() = palette.glowTeal
    val GlowAmber: Color get() = palette.glowAmber
    val GlowIdle: Color get() = palette.glowIdle
    val Sheet: Color get() = palette.sheet
    val OnAlert: Color get() = palette.onAlert

    /** Updates the dynamic tokens from the launcher palette; a no-op when unchanged. */
    fun apply(colors: LauncherColors, dark: Boolean) {
        val next = paletteFor(colors, dark)
        if (palette != next) palette = next
    }
}

private fun schemeFor(c: LauncherColors, p: DashPalette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c.primary,
        onPrimary = c.onPrimary,
        primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer,
        secondary = p.cyan,
        onSecondary = if (dark) c.bg else c.onPrimary,
        secondaryContainer = c.secondaryContainer,
        onSecondaryContainer = c.onSecondaryContainer,
        tertiary = p.amber,
        onTertiary = p.onAlert,
        tertiaryContainer = p.glowAmber,
        onTertiaryContainer = p.text,
        error = c.error,
        onError = if (dark) Color(0xFF690005) else Color.White,
        background = c.bg,
        onBackground = c.onSurface,
        surface = c.bg,
        onSurface = c.onSurface,
        surfaceVariant = c.surfaceLow,
        onSurfaceVariant = c.onSurfaceVariant,
        surfaceContainerLowest = c.bg,
        surfaceContainerLow = c.surfaceLow,
        surfaceContainer = c.surface,
        surfaceContainerHigh = c.surfaceHigh,
        surfaceContainerHighest = blend(c.surfaceHigh, c.outlineVariant, 0.2f),
        outline = c.outlineVariant,
        outlineVariant = p.tileBorder,
    )
}

private val Base = Typography()
private val Type = Base.copy(
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Bold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.Bold),
)

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun AaBridgeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var themeId by remember { mutableStateOf(AppSettings.carLauncherTheme(context)) }
    var dark by remember { mutableStateOf(AppSettings.carLauncherDark(context)) }

    // Settings and the launcher can change the theme while this screen is composed;
    // follow the preference directly so the phone app updates live.
    val prefs = remember(context) { PreferenceManager.getDefaultSharedPreferences(context) }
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

    val theme = LauncherTheme.all.firstOrNull { it.id == themeId } ?: LauncherTheme.all.first()
    val colors = if (dark) theme.dark else theme.light

    // Apply synchronously before content so every Dash.* read in this composition sees the new palette.
    Dash.apply(colors, dark)
    val palette = paletteFor(colors, dark)
    val scheme = remember(colors, dark) { schemeFor(colors, palette, dark) }

    val view = LocalView.current
    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(colorScheme = scheme, typography = Type, content = content)
}
