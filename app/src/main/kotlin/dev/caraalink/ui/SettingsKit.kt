package dev.caraalink.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.caraalink.R
import dev.caraalink.desktop.LauncherTheme
import dev.caraalink.ui.theme.Dash

/**
 * Adaptive horizontal gutter shared by the phone pages that use [SubScreen]: 16dp on phones,
 * 20dp on large phones / small tablets and 24dp on tablets. Never a fixed width tied to one
 * screen size, so long strings and larger font scales still fit.
 */
val LocalDashGutter = staticCompositionLocalOf { 16.dp }

/** Dashboard section overline: small, bold, tracked, muted; uppercased by the kit. */
@Composable
fun DashSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        color = Dash.Muted,
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.5.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** A dashboard tile holding a group of rows: rounded 16dp, tile fill with a hairline border. */
@Composable
fun DashTile(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Dash.Tile)
            .border(1.dp, Dash.TileBorder, shape),
        content = content,
    )
}

enum class DashChipTone { OK, ATTENTION, NEUTRAL }

/** Small status pill with a real word, not just a dot: colour lives here, nowhere else in a row. */
@Composable
fun DashChip(text: String, tone: DashChipTone, modifier: Modifier = Modifier) {
    val bg = when (tone) {
        DashChipTone.OK -> Dash.GlowTeal
        DashChipTone.ATTENTION -> Dash.GlowAmber
        DashChipTone.NEUTRAL -> Dash.Track
    }
    val fg = when (tone) {
        DashChipTone.OK -> Dash.Teal
        DashChipTone.ATTENTION -> Dash.Amber
        DashChipTone.NEUTRAL -> Dash.Muted
    }
    Text(
        text,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .heightIn(min = 24.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/**
 * One settings row inside a [DashTile]: a 36dp rounded track with a 20dp muted line glyph, title
 * and optional supporting text (both capped at two lines), an optional status chip and an
 * auto-mirrored chevron. When the row is narrow (<300dp) or the font scale is large (>=1.3) the
 * chip stacks under the text instead of squeezing it. Draws an inset hairline divider when asked.
 */
@Composable
fun DashSettingRow(
    icon: Painter,
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    chip: String? = null,
    chipTone: DashChipTone = DashChipTone.NEUTRAL,
    showDivider: Boolean = false,
    showChevron: Boolean = true,
    iconAlpha: Float = 1f,
    quiet: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val stacked = maxWidth < 300.dp || fontScale >= 1.3f
        val padX: Dp = if (maxWidth < 360.dp) 12.dp else 16.dp
        val shape = RoundedCornerShape(0.dp)
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .let { base ->
                        if (onClick != null) base.clip(shape).clickable(onClick = onClick) else base
                    }
                    .semantics(mergeDescendants = true) {}
                    .padding(horizontal = padX, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Dash.Track),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = Dash.Muted,
                        modifier = Modifier.size(20.dp).alpha(iconAlpha),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = if (quiet) Dash.Muted else Dash.Text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (supporting != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            supporting,
                            color = Dash.Muted,
                            fontSize = 13.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (stacked && chip != null) {
                        Spacer(Modifier.height(6.dp))
                        DashChip(chip, chipTone)
                    }
                }
                if (!stacked && chip != null) {
                    Spacer(Modifier.width(8.dp))
                    DashChip(chip, chipTone)
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
                if (onClick != null && showChevron) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = Dash.Muted,
                        modifier = Modifier.size(20.dp).alpha(if (quiet) 0.7f else 1f),
                    )
                }
            }
            if (showDivider) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = padX + 36.dp + 12.dp)
                        .height(1.dp)
                        .background(Dash.TileBorder),
                )
            }
        }
    }
}

data class DashChoice<T>(val value: T, val label: String, val supporting: String? = null)

/**
 * Dashboard-styled single-choice dialog replacing the stock AlertDialog/RadioButton picker.
 * Full-width dialog window, dark tile surface with a 20dp radius and hairline border, options
 * at least 52dp tall and scrollable when taller than 70% of the available height. Selecting an
 * option applies it and closes; the quiet close link dismisses.
 */
@Composable
fun <T> DashChoiceDialog(
    title: String,
    options: List<DashChoice<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(20.dp)
            val optionsMaxHeight = maxHeight * 0.7f
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Dash.Tile)
                    .border(1.dp, Dash.TileBorder, shape)
                    .padding(20.dp),
            ) {
                Text(
                    title,
                    color = Dash.Text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = optionsMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    options.forEach { option ->
                        val isSelected = option.value == selected
                        val rowShape = RoundedCornerShape(12.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(rowShape)
                                .background(if (isSelected) Dash.GlowTeal else Color.Transparent)
                                .border(1.5.dp, if (isSelected) Dash.Teal else Dash.TileBorder, rowShape)
                                .clickable {
                                    onSelect(option.value)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    option.label,
                                    color = if (isSelected) Dash.Text else Dash.Muted,
                                    fontSize = 16.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (option.supporting != null) {
                                    Text(
                                        option.supporting,
                                        color = Dash.Muted,
                                        fontSize = 12.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isSelected) {
                                Spacer(Modifier.width(8.dp))
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Dash.Teal,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DashLink(stringResource(R.string.close), onDismiss)
                }
            }
        }
    }
}

/**
 * Dashboard-styled theme picker matching [DashChoiceDialog]: lighting mode segmented pills and
 * the four launcher palettes with swatches of the currently selected scheme. Every tap applies
 * immediately and keeps the dialog open; back or the close link dismisses.
 */
@Composable
fun DashThemeDialog(
    title: String,
    themeId: Int,
    dark: Boolean,
    onDarkChange: (Boolean) -> Unit,
    onThemeChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(20.dp)
            val bodyMaxHeight = maxHeight * 0.7f
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(Dash.Tile)
                    .border(1.dp, Dash.TileBorder, shape)
                    .padding(20.dp),
            ) {
                Text(
                    title,
                    color = Dash.Text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = bodyMaxHeight)
                        .verticalScroll(rememberScrollState()),
                ) {
                    DashSectionLabel(stringResource(R.string.launcher_mode_title))
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ModePill(
                            text = stringResource(R.string.theme_mode_dark_short),
                            selected = dark,
                            modifier = Modifier.weight(1f),
                            onClick = { onDarkChange(true) },
                        )
                        ModePill(
                            text = stringResource(R.string.theme_mode_light_short),
                            selected = !dark,
                            modifier = Modifier.weight(1f),
                            onClick = { onDarkChange(false) },
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    DashSectionLabel(stringResource(R.string.launcher_palette_title_short))
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier.fillMaxWidth().selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LauncherTheme.all.forEach { theme ->
                            val isSelected = theme.id == themeId
                            val tc = if (dark) theme.dark else theme.light
                            val rowShape = RoundedCornerShape(12.dp)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clip(rowShape)
                                    .background(if (isSelected) Dash.GlowTeal else Color.Transparent)
                                    .border(1.5.dp, if (isSelected) Dash.Teal else Dash.TileBorder, rowShape)
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = { onThemeChange(theme.id) },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(tc.primary)
                                        .border(1.dp, Dash.TileBorder, CircleShape),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    stringResource(theme.nameRes),
                                    color = if (isSelected) Dash.Text else Dash.Muted,
                                    fontSize = 16.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = Dash.Teal,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DashLink(stringResource(R.string.close), onDismiss)
                }
            }
        }
    }
}

/** One equal-width segment of the lighting-mode switch: teal fill when selected, track when not. */
@Composable
private fun ModePill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val pillShape = RoundedCornerShape(999.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(pillShape)
            .background(if (selected) Dash.Teal else Dash.Track)
            .border(1.5.dp, if (selected) Dash.Teal else Dash.TileBorder, pillShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) Dash.OnAlert else Dash.Text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Neutral secondary action: 54dp minimum, 16dp radius, quiet hairline border. */
@Composable
fun DashOutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(shape)
            .background(Dash.Tile)
            .border(1.5.dp, Dash.TileBorder, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) Dash.Text else Dash.Muted,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Shared page for Settings, Help, About, Diagnostics, Nearby and the car-apps picker: a 56dp
 * minimum header with a 48dp auto-mirrored back button and a 24sp sentence-case title, an
 * adaptive gutter provided through [LocalDashGutter], content capped at 1000dp centered on
 * tablets and 24dp of end padding so the last row is never clipped. Set [scrollable] to false
 * for pages that manage their own scrolling (the Settings grid).
 */
@Composable
fun SubScreen(
    title: String,
    onBack: () -> Unit,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize().dashGlow(Dash.GlowIdle), color = Color.Transparent, contentColor = Dash.Text) {
        BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
            val gutter: Dp = when {
                maxWidth < 480.dp -> 16.dp
                maxWidth < 840.dp -> 20.dp
                else -> 24.dp
            }
            CompositionLocalProvider(LocalDashGutter provides gutter) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .padding(horizontal = gutter, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.common_back),
                                tint = Dash.Text,
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text(
                            title,
                            color = Dash.Text,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (scrollable) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        ) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                Column(
                                    Modifier.widthIn(max = 1000.dp).fillMaxWidth(),
                                    content = content,
                                )
                            }
                            Spacer(Modifier.height(24.dp))
                        }
                    } else {
                        Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                }
            }
        }
    }
}
