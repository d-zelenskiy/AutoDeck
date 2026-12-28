package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import dev.caraalink.R

/**
 * Launcher-owned chrome glyphs from the bundled Arcticons line set, thickened for car viewing
 * distance (the raw Arcticons stroke is too thin at 22–30 dp). App tiles use the chosen app icon
 * pack (Ayan by default); launcher controls always stay in one Arcticons language.
 */
@Composable
internal fun CarGlyph(
    name: String,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val res = when (name) {
        "home" -> R.drawable.ic_arctic_ui_home
        "navigate" -> R.drawable.ic_arctic_ui_navigate
        "music" -> R.drawable.ic_arctic_ui_music
        "phone" -> R.drawable.ic_arctic_ui_phone
        "chat" -> R.drawable.ic_arctic_ui_chat
        "apps" -> R.drawable.ic_arctic_ui_apps
        "notifications" -> R.drawable.ic_arctic_ui_notifications
        "briefcase" -> R.drawable.ic_arctic_ui_emoji_briefcase
        "search" -> R.drawable.ic_arctic_ui_emoji_search
        "settings" -> R.drawable.ic_arctic_ui_settings
        "power" -> R.drawable.ic_arctic_ui_power
        "car" -> R.drawable.ic_arctic_ui_car
        "compass" -> R.drawable.ic_arctic_ui_compass
        "gear" -> R.drawable.ic_arctic_ui_emoji_gear
        "display" -> R.drawable.ic_cat_display
        "sound" -> R.drawable.ic_cat_sound
        "connection" -> R.drawable.ic_cat_connection
        "theme" -> R.drawable.ic_cat_theme
        "driving" -> R.drawable.ic_cat_driving
        "about" -> R.drawable.ic_info
        else -> return
    }
    Icon(painterResource(res), contentDescription, tint = tint, modifier = modifier)
}
