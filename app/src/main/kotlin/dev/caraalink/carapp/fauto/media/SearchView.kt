package dev.caraalink.carapp.fauto.media

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.caraalink.R
import dev.caraalink.carapp.fauto.ui.car.LocalSpatialSkin
import dev.caraalink.carapp.fauto.ui.car.carFocusHighlight
import dev.caraalink.carapp.fauto.ui.car.spatialSheet
import dev.caraalink.settings.AppLocale
import dev.caraalink.settings.AppSettings
import java.util.Locale

/**
 * Search entry. The car screen is a virtual display where the phone's IME does not appear, so
 * we draw our own keyboard; like Android Auto, it is locked while driving.
 */
@Composable
internal fun SearchView(ui: MediaUi, driving: Boolean) {
    if (driving) {
        Placeholder(stringResource(R.string.search_parked_only), loading = false, icon = Icons.Rounded.Search)
        return
    }
    val skin = LocalSpatialSkin.current
    val keyboardModifier = if (skin != null) {
        // Outer 4 + sheet 4 vertical top/bottom = the same 16 dp total as the non-spatial inset,
        // keeping 5 weighted key rows at >=48 dp on 800x480-class content heights.
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)
            .spatialSheet(skin).padding(horizontal = 12.dp, vertical = 4.dp)
    } else {
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)
    }
    CarKeyboard(
        onText = { ui.query += it },
        onBackspace = { ui.query = ui.query.dropLast(1) },
        onClear = { ui.query = "" },
        onSearch = { ui.search(ui.query) },
        searchEnabled = ui.query.isNotBlank(),
        modifier = keyboardModifier,
    )
}

private enum class MediaKbdLang { Ru, En }

private val DIGIT_ROW = "1234567890"
private val LATIN_ROWS = listOf("qwertyuiop", "asdfghjkl'", "zxcvbnm-")
private val CYRILLIC_ROWS = listOf("йцукенгшщзх", "фывапролджэ", "ёячсмитьбю")

/** Default layout follows the saved car keyboard choice, then the app/system locale. */
private fun defaultMediaKbdLang(context: Context): MediaKbdLang = when (AppSettings.carKeyboardLang(context)) {
    "ru" -> MediaKbdLang.Ru
    "en" -> MediaKbdLang.En
    else -> when (AppLocale.language(context)) {
        "ru" -> MediaKbdLang.Ru
        "en" -> MediaKbdLang.En
        else -> if (Locale.getDefault().language.startsWith("ru")) MediaKbdLang.Ru else MediaKbdLang.En
    }
}

/** A big-key QWERTY/ЙЦУКЕН keyboard whose rows share the available height. */
@Composable
internal fun CarKeyboard(
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onSearch: () -> Unit,
    searchEnabled: Boolean,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var lang by remember { mutableStateOf(defaultMediaKbdLang(context)) }
    val letterRows = when (lang) {
        MediaKbdLang.Ru -> CYRILLIC_ROWS
        MediaKbdLang.En -> LATIN_ROWS
    }
    val rows = listOf(DIGIT_ROW) + letterRows
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        rows.forEachIndexed { r, keys ->
            KeyRow(Modifier.weight(1f)) {
                keys.forEach { c -> Key(c.uppercase(), Modifier.weight(1f)) { onText(c.toString()) } }
                if (r == rows.lastIndex) Key(null, Modifier.weight(2f), Icons.AutoMirrored.Rounded.Backspace, onClick = onBackspace)
            }
        }
        KeyRow(Modifier.weight(1f)) {
            Key(null, Modifier.weight(1.2f), Icons.Rounded.Clear, onClick = onClear)
            val currentLabel = stringResource(if (lang == MediaKbdLang.Ru) R.string.kbd_lang_ru_label else R.string.kbd_lang_en_label)
            val currentName = stringResource(if (lang == MediaKbdLang.Ru) R.string.kbd_layout_ru else R.string.kbd_layout_en)
            val targetName = stringResource(if (lang == MediaKbdLang.Ru) R.string.kbd_layout_en else R.string.kbd_layout_ru)
            val switchDesc = stringResource(R.string.kbd_lang_switch, currentName, targetName)
            Key(
                label = currentLabel,
                modifier = Modifier.weight(2f),
                desc = switchDesc,
            ) {
                val next = if (lang == MediaKbdLang.Ru) MediaKbdLang.En else MediaKbdLang.Ru
                lang = next
                AppSettings.setCarKeyboardLang(context, if (next == MediaKbdLang.Ru) "ru" else "en")
            }
            Key(null, Modifier.weight(3.3f), Icons.Rounded.SpaceBar) { onText(" ") }
            Key(stringResource(R.string.media_action_search), Modifier.weight(2.5f), Icons.Rounded.Search, primary = true, enabled = searchEnabled, onClick = onSearch)
        }
    }
}

@Composable
private fun KeyRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(max = 76.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Key(
    label: String?,
    modifier: Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    desc: String? = null,
    onClick: () -> Unit,
) {
    val bg = if (primary && enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (primary && enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(bg)
            .then(if (desc != null) Modifier.semantics { contentDescription = desc } else Modifier)
            .carFocusHighlight(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, label, tint = fg, modifier = Modifier.size(30.dp))
            if (label != null) {
                if (icon != null) Box(Modifier.size(8.dp))
                Text(label, style = MaterialTheme.typography.titleMedium, color = fg)
            }
        }
    }
}
