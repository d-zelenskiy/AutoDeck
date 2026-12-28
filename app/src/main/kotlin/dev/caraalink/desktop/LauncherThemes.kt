package dev.caraalink.desktop

import androidx.compose.ui.graphics.Color
import dev.caraalink.R

/** Material 3 Expressive color tokens for one light/dark scheme. */
data class LauncherColors(
    val bg: Color,
    val surfaceLow: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val error: Color,
    val outlineVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
)

/** One of the four Material You seed palettes for the car launcher; switchable in Theme or Settings. */
data class LauncherTheme(
    val id: Int,
    val nameRes: Int,
    val dark: LauncherColors,
    val light: LauncherColors,
) {
    companion object {
        val all: List<LauncherTheme> = listOf(
            LauncherTheme(
                id = 0, nameRes = R.string.theme_militech,
                dark = LauncherColors(
                    bg = Color(0xFF111412), surfaceLow = Color(0xFF191C1A), surface = Color(0xFF1D201E),
                    surfaceHigh = Color(0xFF272B28), onSurface = Color(0xFFE1E3DF), onSurfaceVariant = Color(0xFFC1C9C1),
                    outlineVariant = Color(0xFF414943), primary = Color(0xFF8BD6B3), onPrimary = Color(0xFF003824),
                    primaryContainer = Color(0xFF005236), onPrimaryContainer = Color(0xFFA7F3CE),
                    secondaryContainer = Color(0xFF354B40), onSecondaryContainer = Color(0xFFD0E8DA),
                    error = Color(0xFFFFB4AB),
                ),
                light = LauncherColors(
                    bg = Color(0xFFF5FBF6), surfaceLow = Color(0xFFEFF5F0), surface = Color(0xFFE9EFEA),
                    surfaceHigh = Color(0xFFE3EAE5), onSurface = Color(0xFF171D1A), onSurfaceVariant = Color(0xFF414943),
                    outlineVariant = Color(0xFFC1C9C1), primary = Color(0xFF1A6B4C), onPrimary = Color(0xFFFFFFFF),
                    primaryContainer = Color(0xFFA7F3CE), onPrimaryContainer = Color(0xFF002114),
                    secondaryContainer = Color(0xFFD0E8DA), onSecondaryContainer = Color(0xFF0B1F16),
                    error = Color(0xFFBA1A1A),
                ),
            ),
            LauncherTheme(
                id = 1, nameRes = R.string.theme_arasaka,
                dark = LauncherColors(
                    bg = Color(0xFF101318), surfaceLow = Color(0xFF181C22), surface = Color(0xFF1C2026),
                    surfaceHigh = Color(0xFF272A31), onSurface = Color(0xFFE1E2E9), onSurfaceVariant = Color(0xFFC2C6D0),
                    outlineVariant = Color(0xFF42474E), primary = Color(0xFFA2C9FF), onPrimary = Color(0xFF00315C),
                    primaryContainer = Color(0xFF004882), onPrimaryContainer = Color(0xFFD3E4FF),
                    secondaryContainer = Color(0xFF38485C), onSecondaryContainer = Color(0xFFD5E4F8),
                    error = Color(0xFFFFB4AB),
                ),
                light = LauncherColors(
                    bg = Color(0xFFF7F9FF), surfaceLow = Color(0xFFF1F3FA), surface = Color(0xFFEBEEF4),
                    surfaceHigh = Color(0xFFE5E8EE), onSurface = Color(0xFF181C22), onSurfaceVariant = Color(0xFF42474E),
                    outlineVariant = Color(0xFFC2C6D0), primary = Color(0xFF1E60A6), onPrimary = Color(0xFFFFFFFF),
                    primaryContainer = Color(0xFFD3E4FF), onPrimaryContainer = Color(0xFF001C38),
                    secondaryContainer = Color(0xFFD5E4F8), onSecondaryContainer = Color(0xFF0D1D2E),
                    error = Color(0xFFBA1A1A),
                ),
            ),
            LauncherTheme(
                id = 2, nameRes = R.string.theme_netrunner,
                dark = LauncherColors(
                    bg = Color(0xFF181210), surfaceLow = Color(0xFF211A17), surface = Color(0xFF251E1B),
                    surfaceHigh = Color(0xFF302825), onSurface = Color(0xFFEDE0DB), onSurfaceVariant = Color(0xFFD7C2B9),
                    outlineVariant = Color(0xFF52443D), primary = Color(0xFFFFB598), onPrimary = Color(0xFF552008),
                    primaryContainer = Color(0xFF72361C), onPrimaryContainer = Color(0xFFFFDBCD),
                    secondaryContainer = Color(0xFF5C4034), onSecondaryContainer = Color(0xFFFFDBCD),
                    error = Color(0xFFFFB4AB),
                ),
                light = LauncherColors(
                    bg = Color(0xFFFFF8F6), surfaceLow = Color(0xFFFCF1ED), surface = Color(0xFFF6EBE7),
                    surfaceHigh = Color(0xFFF0E6E1), onSurface = Color(0xFF221A16), onSurfaceVariant = Color(0xFF52443D),
                    outlineVariant = Color(0xFFD7C2B9), primary = Color(0xFF8F4C31), onPrimary = Color(0xFFFFFFFF),
                    primaryContainer = Color(0xFFFFDBCD), onPrimaryContainer = Color(0xFF370E00),
                    secondaryContainer = Color(0xFFFFDBCD), onSecondaryContainer = Color(0xFF2C160C),
                    error = Color(0xFFBA1A1A),
                ),
            ),
            LauncherTheme(
                id = 3, nameRes = R.string.theme_synth,
                dark = LauncherColors(
                    bg = Color(0xFF141218), surfaceLow = Color(0xFF1D1B20), surface = Color(0xFF211F24),
                    surfaceHigh = Color(0xFF2B292F), onSurface = Color(0xFFE6E1E9), onSurfaceVariant = Color(0xFFCAC4CF),
                    outlineVariant = Color(0xFF48454E), primary = Color(0xFFD2BCFF), onPrimary = Color(0xFF381E72),
                    primaryContainer = Color(0xFF4F378A), onPrimaryContainer = Color(0xFFEADDFF),
                    secondaryContainer = Color(0xFF4A4458), onSecondaryContainer = Color(0xFFE8DEF8),
                    error = Color(0xFFFFB4AB),
                ),
                light = LauncherColors(
                    bg = Color(0xFFFEF7FF), surfaceLow = Color(0xFFF8F1FA), surface = Color(0xFFF2ECF4),
                    surfaceHigh = Color(0xFFECE6EE), onSurface = Color(0xFF1D1B20), onSurfaceVariant = Color(0xFF48454E),
                    outlineVariant = Color(0xFFCAC4CF), primary = Color(0xFF6750A4), onPrimary = Color(0xFFFFFFFF),
                    primaryContainer = Color(0xFFEADDFF), onPrimaryContainer = Color(0xFF22005D),
                    secondaryContainer = Color(0xFFE8DEF8), onSecondaryContainer = Color(0xFF1E192B),
                    error = Color(0xFFBA1A1A),
                ),
            ),
        )
    }
}
