package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.caraalink.BuildConfig
import dev.caraalink.R
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.host.CarRuntime
import dev.caraalink.carapp.fauto.ui.theme.LocalCarIconShape
import kotlin.math.roundToInt

/**
 * The car's own settings app, one shared screen for every shell. The surrounding shell supplies
 * its palette and the controls it actually supports through [LocalCarSettingsChrome] /
 * [LocalCarSettingsCaps] alongside [LocalCarDimens]; this screen only lays out controls.
 *
 * Layout rules:
 *  - header (back + «Настройки») is pinned outside the scrolling content in every shell;
 *  - Dusk gets a sidebar only when the received body is at least 420dp tall (7 rows of 56dp),
 *    otherwise a wrapping FlowRow of category chips;
 *  - Classic / CarPlay / Strada / Cockpit use one single-column scroll of intrinsic-height cards
 *    capped at 760dp, centered — no grid row holes, no horizontal scroll anywhere;
 *  - pills wrap in FlowRow, cards adapt their padding, and the root stays transparent so the
 *    shell's background/gradient shows through.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarSettingsScreen(settings: Settings, runtime: CarRuntime, modifier: Modifier) {
    val chrome = LocalCarSettingsChrome.current
    val caps = LocalCarSettingsCaps.current
    val skin = LocalSpatialSkin.current
    val windowChrome = LocalSpatialWindowChrome.current
    val state = remember(settings) { CarSettingsState(settings) }
    var category by remember { mutableStateOf(SettingsCategory.DISPLAY) }
    BoxWithConstraints(modifier) {
        val screenWidth = maxWidth
        val screenHeight = maxHeight
        val pad = when {
            screenWidth < 640.dp -> 16.dp
            screenWidth < 960.dp -> 20.dp
            else -> 24.dp
        }
        // Spatial uses the shared 92 dp SpatialTopBar slot (no extra top padding); other shells
        // keep the classic header reservation.
        val bodyHeight = if (skin != null) {
            screenHeight - 92.dp
        } else {
            screenHeight - pad * 2 - 56.dp - 8.dp
        }
        val twoPane = chrome.showSidebar && screenWidth >= 720.dp && bodyHeight >= 420.dp
        Column(Modifier.fillMaxSize()) {
            if (skin != null) {
                val settingsApp = runtime.ui.apps.firstOrNull { it.kind == CarAppKind.SETTINGS }
                val leading: @Composable () -> Unit = if (windowChrome.active) {
                    {
                        if (settingsApp != null) {
                            SpatialBarAppIcon(settingsApp)
                        } else {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Settings, null, tint = skin.tokens.ink, modifier = Modifier.size(40.dp))
                            }
                        }
                    }
                } else {
                    { SpatialBarBack(skin, stringResource(R.string.common_back)) { runtime.back() } }
                }
                SpatialTopBar(
                    skin = skin,
                    leading = leading,
                    title = stringResource(R.string.setup_app_entry_settings),
                )
            } else {
                CarSettingsHeader(
                    runtime = runtime,
                    chrome = chrome,
                    modifier = Modifier.padding(start = pad, end = pad, top = pad, bottom = 8.dp),
                )
            }
            if (chrome.showSidebar) {
                if (twoPane) {
                    Row(
                        Modifier.weight(1f).fillMaxWidth().padding(start = pad, end = pad, bottom = pad),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        DuskSidebar(
                            selected = category,
                            chrome = chrome,
                            onSelect = { category = it },
                            modifier = Modifier.width((screenWidth * 0.28f).coerceIn(210.dp, 260.dp)).fillMaxHeight(),
                        )
                        SettingsScrollArea(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentPadding = PaddingValues(start = 2.dp, end = 2.dp, top = 16.dp, bottom = 24.dp),
                            scrollKey = category,
                        ) {
                            SectionCards(category, state, settings, runtime, caps, chrome)
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = pad)) {
                        DuskCategoryStrip(
                            selected = category,
                            chrome = chrome,
                            onSelect = { category = it },
                        )
                        Spacer(Modifier.height(12.dp))
                        SettingsScrollArea(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
                            scrollKey = category,
                        ) {
                            SectionCards(category, state, settings, runtime, caps, chrome)
                        }
                    }
                }
            } else {
                val sections = remember(caps) { GRID_SECTIONS.filter { sectionVisible(it, caps) } }
                SettingsScrollArea(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = pad, end = pad, top = 16.dp, bottom = 24.dp),
                    scrollKey = Unit,
                ) {
                    sections.forEach { section ->
                        SectionCards(section, state, settings, runtime, caps, chrome)
                    }
                }
            }
        }
    }
}

/** Single scrollable column capped at 760dp with a subtle thumb cue and end padding clearing shell bars. */
@Composable
private fun SettingsScrollArea(
    modifier: Modifier,
    contentPadding: PaddingValues,
    scrollKey: Any? = Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val chrome = LocalCarSettingsChrome.current
    LaunchedEffect(scrollKey) { scroll.scrollTo(0) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.TopCenter)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .verticalScroll(scroll)
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            VerticalScrollCue(
                state = scroll,
                chrome = chrome,
                modifier = Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(end = 2.dp),
            )
        }
    }
}

@Composable
private fun VerticalScrollCue(state: ScrollState, chrome: CarSettingsChrome, modifier: Modifier = Modifier) {
    if (state.maxValue <= 0) return
    BoxWithConstraints(modifier.width(6.dp)) {
        val contentDp = with(LocalDensity.current) { state.maxValue.toDp() }
        val viewport = maxHeight
        val viewportV = viewport.value
        val contentV = contentDp.value
        val thumb = (viewportV * viewportV / (viewportV + contentV)).dp.coerceIn(24.dp, viewport)
        val fraction = (state.value.toFloat() / state.maxValue).coerceIn(0f, 1f)
        Box(
            Modifier.offset(y = (viewport - thumb) * fraction).align(Alignment.TopEnd)
                .width(3.dp).height(thumb)
                .clip(RoundedCornerShape(2.dp))
                .background(chrome.muted.copy(alpha = 0.35f)),
        )
    }
}

/** Dusk fallback categories: one tight horizontally-scrollable row with an edge fade when more chips exist. */
@Composable
private fun DuskCategoryStrip(
    selected: SettingsCategory,
    chrome: CarSettingsChrome,
    onSelect: (SettingsCategory) -> Unit,
) {
    val scroll = rememberScrollState()
    val canScrollForward by remember {
        derivedStateOf { scroll.maxValue > 0 && scroll.value < scroll.maxValue }
    }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsCategory.entries.forEach { category ->
                DuskCategoryChip(category, category == selected, chrome) { onSelect(category) }
            }
        }
        if (canScrollForward) {
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier.align(Alignment.CenterEnd).width(28.dp).fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))),
                )
            }
        }
    }
}

@Stable
private class CarSettingsState(settings: Settings) {
    var theme by mutableStateOf(settings.carTheme)
    var rail by mutableStateOf(railChoiceValue(settings))
    var style by mutableStateOf(settings.carStyle)
    var glassFrost by mutableStateOf(settings.spatialGlassFrost)
    var banners by mutableStateOf(settings.messageBanners)
    var aloud by mutableStateOf(settings.readMessagesAloud)
    var audio by mutableStateOf(settings.carAudio)
    var darkBar by mutableStateOf(settings.darkBar)
    var passenger by mutableStateOf(settings.ignoreDriving)
    var autoSpeaker by mutableStateOf(settings.autoSpeakerOnCall)
    var compat by mutableStateOf(settings.wirelessCompatMode)
}

private const val RAIL_CHOICE_AUTO_HIDE = "auto_hide"

/** The side-bar picker's current value: [RAIL_CHOICE_AUTO_HIDE] when [Settings.railAutoHide] is on, else [Settings.railPosition]. */
private fun railChoiceValue(settings: Settings) = if (settings.railAutoHide) RAIL_CHOICE_AUTO_HIDE else settings.railPosition

/** Applies a side-bar choice: Left/Right turn auto-hide off and set the side; Auto-hide turns it on without losing the side. */
private fun applyRailChoice(settings: Settings, choice: String) {
    if (choice == RAIL_CHOICE_AUTO_HIDE) settings.railAutoHide = true
    else { settings.railAutoHide = false; settings.railPosition = choice }
}

private enum class SettingsCategory(val labelRes: Int, val glyph: String) {
    DISPLAY(R.string.setup_category_display, "display"),
    SOUND(R.string.setup_category_sound, "sound"),
    THEME(R.string.setup_category_theme, "theme"),
    APPS(R.string.setup_category_apps, "apps"),
    DRIVING(R.string.setup_category_driving, "driving"),
    ABOUT(R.string.setup_category_about, "about"),
}

/** Grid/list order for non-sidebar shells: display, connection, theme, apps, sound, driving, about. */
private val GRID_SECTIONS = listOf(
    SettingsCategory.DISPLAY,
    SettingsCategory.THEME,
    SettingsCategory.APPS,
    SettingsCategory.SOUND,
    SettingsCategory.DRIVING,
    SettingsCategory.ABOUT,
)

private fun sectionVisible(category: SettingsCategory, caps: CarSettingsCaps): Boolean = when (category) {
    SettingsCategory.DISPLAY -> caps.dayNight || caps.railChoice != RailChoice.NONE || caps.darkBar
    SettingsCategory.THEME -> caps.colorStyle || caps.icons
    else -> true
}

// ---------------------------------------------------------------- root chrome

@Composable
private fun CarSettingsHeader(runtime: CarRuntime, chrome: CarSettingsChrome, modifier: Modifier = Modifier) {
    val windowChrome = LocalSpatialWindowChrome.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .padding(end = if (windowChrome.active) windowChrome.topEndInset else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).carFocusHighlight(CircleShape).clickable { runtime.back() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(chrome.tileFill)
                    .border(1.dp, chrome.tileBorder, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = chrome.text,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(R.string.setup_app_entry_settings),
            style = MaterialTheme.typography.headlineSmall,
            color = chrome.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DuskSidebar(
    selected: SettingsCategory,
    chrome: CarSettingsChrome,
    onSelect: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    BoxWithConstraints(
        modifier.clip(shape)
            .background(chrome.cardFill)
            .border(1.dp, chrome.cardBorder, shape),
    ) {
        val count = SettingsCategory.entries.size
        val gap: Dp = 2.dp
        val pad: Dp = 8.dp
        val innerHeight = maxHeight - pad * 2
        val rowHeight = ((innerHeight - gap * (count - 1)) / count).coerceIn(56.dp, 76.dp)
        val fits = innerHeight >= rowHeight * count + gap * (count - 1)
        Column(
            Modifier.fillMaxSize()
                .then(if (fits) Modifier else Modifier.verticalScroll(rememberScrollState()))
                .padding(pad),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            SettingsCategory.entries.forEach { category ->
                DuskSidebarItem(category, category == selected, chrome, rowHeight) { onSelect(category) }
            }
        }
    }
}

@Composable
private fun DuskSidebarItem(
    category: SettingsCategory,
    selected: Boolean,
    chrome: CarSettingsChrome,
    rowHeight: Dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val fill = if (selected) chrome.selectedFill ?: chrome.tileFill else Color.Transparent
    val border = when {
        selected && chrome.selectedBorder != null ->
            Modifier.border(chrome.selectedBorderWidth, chrome.selectedBorder, shape)
        selected -> Modifier.border(1.dp, chrome.accent, shape)
        else -> Modifier
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = rowHeight)
            .clip(shape)
            .background(fill)
            .then(border)
            .carFocusHighlight(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CarGlyph(category.glyph, null, if (selected) chrome.accent else chrome.muted, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            stringResource(category.labelRes),
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) chrome.selectedContent else chrome.muted,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DuskCategoryChip(category: SettingsCategory, selected: Boolean, chrome: CarSettingsChrome, onClick: () -> Unit) {
    val shape = RoundedCornerShape(percent = 50)
    val border = when {
        selected && chrome.selectedBorder != null ->
            Modifier.border(chrome.selectedBorderWidth, chrome.selectedBorder, shape)
        selected -> Modifier.border(1.dp, chrome.accent, shape)
        else -> Modifier.border(1.dp, chrome.tileBorder, shape)
    }
    Row(
        Modifier.heightIn(min = 44.dp)
            .clip(shape)
            .background(if (selected) chrome.selectedFill ?: chrome.tileFill else chrome.tileFill)
            .then(border)
            .carFocusHighlight(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CarGlyph(category.glyph, null, if (selected) chrome.accent else chrome.muted, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(category.labelRes),
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) chrome.selectedContent else chrome.text,
            maxLines = 1,
            softWrap = false,
        )
    }
}

// ---------------------------------------------------------------- shared components

/** A settings card: overline title, intrinsic height, padding 16–20dp by its own width. */
@Composable
internal fun CarSettingCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    val shape = RoundedCornerShape(chrome.cardRadius)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val pad = if (maxWidth < 480.dp) 16.dp else 20.dp
        Column(
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(chrome.cardFill)
                .border(1.dp, chrome.cardBorder, shape)
                .padding(pad),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (title != null) {
                Text(
                    title.uppercase(),
                    color = chrome.muted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            content()
        }
    }
}

@Composable
private fun spatialGlassPresetLabel(frost: Float): String {
    val res = when ((frost * 4f).roundToInt().coerceIn(0, 4)) {
        0 -> R.string.setup_spatial_glass_clear
        1 -> R.string.setup_spatial_glass_light
        2 -> R.string.setup_spatial_glass_medium
        3 -> R.string.setup_spatial_glass_dense
        else -> R.string.setup_spatial_glass_frosted
    }
    return stringResource(res)
}

/** Supporting prose: wraps fully, never ellipsized. */
@Composable
internal fun SupportingText(text: String, chrome: CarSettingsChrome, modifier: Modifier = Modifier) {
    Text(
        text,
        color = chrome.muted,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
        modifier = modifier,
    )
}

/** One choice pill: 56dp minimum, fully rounded, 18sp SemiBold on one line. */
@Composable
internal fun SettingPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    allowWrap: Boolean = false,
) {
    val chrome = LocalCarSettingsChrome.current
    val shape = RoundedCornerShape(percent = 50)
    val fill = if (selected) chrome.selectedFill ?: chrome.tileFill else chrome.tileFill
    val fg = if (selected) chrome.selectedContent else chrome.text
    val border = when {
        selected && chrome.selectedBorder != null -> Modifier.border(chrome.selectedBorderWidth, chrome.selectedBorder, shape)
        selected -> Modifier
        else -> Modifier.border(1.dp, chrome.tileBorder, shape)
    }
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(fill)
            .then(border)
            .carFocusHighlight(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Text(
            label,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = if (allowWrap) 2 else 1,
            softWrap = allowWrap,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Label + optional supporting line + a wrapping FlowRow of [SettingPill]s (no horizontal scroll). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> CarChoice(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    onSelect: (T) -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            color = chrome.text,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (supporting != null) {
            SupportingText(supporting, chrome)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                SettingPill(label = label, selected = value == selected, onClick = { onSelect(value) })
            }
        }
    }
}

/** Custom car switch: 56×32dp visual with a 24dp thumb inside a 64dp focus/touch box. */
@Composable
private fun CarSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val chrome = LocalCarSettingsChrome.current
    val trackShape = RoundedCornerShape(16.dp)
    Box(
        modifier.size(64.dp).clip(CircleShape).carFocusHighlight(CircleShape)
            .clickable { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        val onColor = chrome.switchOnBrush ?: SolidColor(chrome.switchOnTrack)
        Box(
            Modifier.size(width = 56.dp, height = 32.dp).clip(trackShape)
                .background(if (checked) onColor else SolidColor(chrome.switchOffTrack))
                .border(1.dp, if (checked) onColor else SolidColor(chrome.switchOffBorder), trackShape),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier.padding(4.dp).size(24.dp).clip(CircleShape)
                    .background(if (checked) chrome.switchOnThumb else chrome.switchOffThumb),
            )
        }
    }
}

@Composable
private fun CarSwitchRow(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    chip: String? = null,
    onChange: (Boolean) -> Unit,
) {
    val chrome = LocalCarSettingsChrome.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp)
            .clip(shape)
            .carFocusHighlight(shape)
            .clickable { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                color = chrome.text,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                Spacer(Modifier.height(2.dp))
                SupportingText(supporting, chrome)
            }
            if (chip != null && checked) {
                Spacer(Modifier.height(6.dp))
                Text(
                    chip,
                    color = chrome.warnContent,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(chrome.warnFill)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        CarSwitch(checked = checked, onCheckedChange = onChange)
    }
}

// ---------------------------------------------------------------- sections

@Composable
private fun SectionCards(
    category: SettingsCategory,
    state: CarSettingsState,
    settings: Settings,
    runtime: CarRuntime,
    caps: CarSettingsCaps,
    chrome: CarSettingsChrome,
) {
    when (category) {
        SettingsCategory.DISPLAY -> {
            if (caps.dayNight || caps.railChoice != RailChoice.NONE || caps.darkBar) {
                CarSettingCard(title = stringResource(R.string.setup_category_display)) {
                    if (caps.dayNight) {
                        CarChoice(
                            title = stringResource(R.string.setup_choice_colors),
                            options = colorOptions(),
                            selected = state.theme,
                        ) { state.theme = it; settings.carTheme = it }
                    }
                    if (caps.railChoice != RailChoice.NONE) {
                        CarChoice(
                            title = stringResource(R.string.setup_choice_bar),
                            options = railOptions(caps.railChoice),
                            selected = state.rail,
                        ) { state.rail = it; applyRailChoice(settings, it) }
                    }
                    if (caps.darkBar) {
                        CarSwitchRow(
                            title = stringResource(R.string.setup_switch_dark_bar),
                            supporting = stringResource(R.string.setup_switch_dark_bar_sub),
                            checked = state.darkBar,
                        ) { state.darkBar = it; settings.darkBar = it }
                    }
                }
            }
        }
        SettingsCategory.THEME -> {
            if (caps.colorStyle) {
                CarSettingCard(title = stringResource(R.string.setup_category_theme)) {
                    CarChoice(
                        title = stringResource(R.string.setup_choice_style),
                        options = CarStyleOptions.map { it.style to stringResource(it.labelRes) },
                        selected = state.style,
                        supporting = if (state.style == Settings.STYLE_SPATIAL) {
                            stringResource(R.string.setup_style_spatial_hint)
                        } else {
                            null
                        },
                    ) { state.style = it; settings.carStyle = it }
                    if (state.style == Settings.STYLE_SPATIAL) {
                        val frostIndex = (state.glassFrost * 4f).roundToInt().coerceIn(0, 4)
                        CarSlider(
                            label = stringResource(R.string.setup_spatial_glass),
                            value = frostIndex.toFloat(),
                            range = 0f..4f,
                            step = 1f,
                            valueText = spatialGlassPresetLabel(state.glassFrost),
                            supporting = stringResource(R.string.setup_spatial_glass_sub),
                            endpoints = stringResource(R.string.setup_spatial_glass_ends),
                            onValueChange = { state.glassFrost = (it / 4f).coerceIn(0f, 1f) },
                            onValueChangeFinished = { settings.spatialGlassFrost = state.glassFrost },
                        )
                    }
                }
            }
            if (caps.icons) {
                CarSettingCard(title = stringResource(R.string.setup_section_icons)) {
                    IconShapeChoice(settings)
                    IconPackChoice(runtime, chrome)
                }
            }
        }
        SettingsCategory.APPS -> {
            val navApps = runtime.ui.apps.filter { it.isNav }
            if (navApps.isNotEmpty()) {
                CarSettingCard(title = stringResource(R.string.setup_choice_home_map)) {
                    HomeNavChoice(settings, runtime, chrome)
                }
            }
            CarSettingCard(title = stringResource(R.string.setup_section_apps_edit)) {
                SupportingText(stringResource(R.string.setup_app_list_hint), chrome)
                AppsEditor(settings, runtime, chrome)
            }
        }
        SettingsCategory.SOUND -> {
            CarSettingCard(title = stringResource(R.string.setup_category_sound)) {
                CarSwitchRow(
                    title = stringResource(R.string.setup_switch_auto_speaker),
                    supporting = stringResource(R.string.setup_switch_auto_speaker_sub),
                    checked = state.autoSpeaker,
                ) { state.autoSpeaker = it; settings.autoSpeakerOnCall = it }
                CarSwitchRow(
                    title = stringResource(R.string.msg_toggle_read_aloud_title),
                    supporting = stringResource(R.string.msg_toggle_read_aloud_subtitle),
                    checked = state.aloud,
                ) { state.aloud = it; settings.readMessagesAloud = it }
                CarSwitchRow(
                    title = stringResource(R.string.setup_switch_audio_next_connection),
                    supporting = stringResource(R.string.setup_switch_audio_next_connection_sub),
                    checked = state.audio,
                ) { state.audio = it; settings.carAudio = it }
            }
            TtsSoundSettingsSection(settings)
        }
        SettingsCategory.DRIVING -> {
            CarSettingCard(title = stringResource(R.string.setup_category_driving)) {
                CarSwitchRow(
                    title = stringResource(R.string.setup_switch_passenger),
                    supporting = stringResource(R.string.setup_switch_passenger_sub),
                    checked = state.passenger,
                    chip = stringResource(R.string.setup_switch_passenger_chip),
                ) { state.passenger = it; settings.ignoreDriving = it }
                CarSwitchRow(
                    title = stringResource(R.string.setup_switch_message_notifications),
                    supporting = stringResource(R.string.setup_switch_message_notifications_sub),
                    checked = state.banners,
                ) { state.banners = it; settings.messageBanners = it }
            }
        }
        SettingsCategory.ABOUT -> {
            CarSettingCard(title = stringResource(R.string.setup_category_about)) {
                SupportingText(stringResource(R.string.setup_about_short, BuildConfig.VERSION_NAME), chrome)
            }
        }
    }
}

@Composable
private fun colorOptions(): List<Pair<String, String>> = listOf(
    Settings.THEME_AUTO to stringResource(R.string.setup_choice_colors_auto),
    Settings.THEME_DARK to stringResource(R.string.setup_choice_dark),
    Settings.THEME_LIGHT to stringResource(R.string.setup_choice_light),
)

@Composable
private fun railOptions(choice: RailChoice): List<Pair<String, String>> {
    val side = listOf(
        Settings.RAIL_LEFT to stringResource(R.string.setup_choice_left),
        Settings.RAIL_RIGHT to stringResource(R.string.setup_choice_right),
    )
    return when (choice) {
        RailChoice.SIDE_ONLY -> side
        RailChoice.WITH_AUTO_HIDE -> side + (RAIL_CHOICE_AUTO_HIDE to stringResource(R.string.setup_choice_auto_hide))
        RailChoice.NONE -> emptyList()
    }
}

@Composable
private fun IconShapeChoice(settings: Settings) {
    var shape by remember { mutableStateOf(settings.iconShape) }
    CarChoice(
        title = stringResource(R.string.setup_choice_icon_shape),
        options = listOf(
            Settings.ICON_SHAPE_CIRCLE to stringResource(R.string.icon_shape_circle),
            Settings.ICON_SHAPE_SQUIRCLE to stringResource(R.string.icon_shape_squircle),
            Settings.ICON_SHAPE_ROUNDED to stringResource(R.string.icon_shape_rounded),
            Settings.ICON_SHAPE_SQUARE to stringResource(R.string.icon_shape_square),
        ),
        selected = shape,
    ) {
        shape = it
        settings.iconShape = it
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconPackChoice(runtime: CarRuntime, chrome: CarSettingsChrome) {
    val context = LocalContext.current
    val settings = runtime.settings
    val packs = remember(context) { dev.caraalink.carapp.IconPackCatalog.availablePacks(context) }
    var selected by remember { mutableStateOf(settings.iconPack) }
    val options = buildList {
        add(Settings.ICON_PACK_SYSTEM to stringResource(R.string.icon_pack_system))
        add(Settings.ICON_PACK_AYAN to stringResource(R.string.icon_pack_ayan))
        add(Settings.ICON_PACK_ARCTICONS to stringResource(R.string.icon_pack_arcticons))
        packs.forEach { add(it.packageName to it.label) }
    }
    CarChoice(
        title = stringResource(R.string.setup_choice_icon_pack),
        options = options,
        selected = selected,
        onSelect = { pack ->
            selected = pack
            runtime.chooseIconPack(pack)
        },
    )
    val previewApps = runtime.ui.apps.take(5)
    if (previewApps.isNotEmpty()) {
        val tileShape = LocalCarIconShape.current
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            previewApps.forEach { app ->
                Box(
                    Modifier.size(68.dp).clip(tileShape)
                        .background(chrome.tileFill)
                        .border(1.dp, chrome.tileBorder, tileShape),
                    contentAlignment = Alignment.Center,
                ) { AppIcon(app, 68, tint = chrome.text) }
            }
        }
    }
    SupportingText(
        stringResource(
            if (selected == Settings.ICON_PACK_SYSTEM) R.string.setup_icon_pack_standard_hint
            else R.string.setup_icon_pack_hint,
        ),
        chrome,
    )
    val thirdParty = selected != Settings.ICON_PACK_SYSTEM &&
        selected != Settings.ICON_PACK_AYAN &&
        selected != Settings.ICON_PACK_ARCTICONS
    if (thirdParty) {
        SupportingText(stringResource(R.string.setup_icon_pack_attribution), chrome)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeNavChoice(settings: Settings, runtime: CarRuntime, chrome: CarSettingsChrome) {
    val navApps = runtime.ui.apps.filter { it.isNav }
    if (navApps.isEmpty()) return
    var current by remember { mutableStateOf(settings.homeNavApp ?: runtime.ui.app(runtime.ui.activeNavAppId)?.packageName) }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        navApps.forEach { app ->
            val selected = app.packageName == current
            SettingPill(
                label = homeNavLabel(app),
                selected = selected,
                onClick = { current = app.packageName; runtime.chooseHomeNav(app) },
                leading = {
                    AppIcon(app, 32, tint = if (selected) chrome.selectedContent else chrome.text)
                },
            )
        }
    }
}

@Composable
private fun homeNavLabel(app: CarAppEntry): String = when (app.packageName) {
    "ru.yandex.yandexmaps" -> stringResource(R.string.setup_home_map_yandex)
    else -> app.label
}

/** Show/hide and order the apps on the car's app grid. */
@Composable
private fun AppsEditor(settings: Settings, runtime: CarRuntime, chrome: CarSettingsChrome, modifier: Modifier = Modifier) {
    val apps = runtime.ui.availableApps
    var hidden by remember { mutableStateOf(settings.hiddenApps) }
    Column(modifier.fillMaxWidth()) {
        apps.forEachIndexed { index, app ->
            val shown = runtime.appKey(app) !in hidden
            AppEditorRow(
                app = app,
                shown = shown,
                canUp = index > 0,
                canDown = index < apps.lastIndex,
                chrome = chrome,
                onToggle = {
                    runtime.setAppHidden(app, !it)
                    hidden = settings.hiddenApps
                },
                onUp = { runtime.moveApp(app, -1) },
                onDown = { runtime.moveApp(app, 1) },
            )
            if (index != apps.lastIndex) {
                Box(
                    Modifier.fillMaxWidth().padding(start = 40.dp + 14.dp).height(1.dp).background(chrome.divider),
                )
            }
        }
    }
}

/**
 * One app row: icon (40dp), label up to two lines and the switch, move buttons 56dp. On narrow
 * rows (<520dp) or large font scales the move buttons move onto a second line aligned to the end
 * so the label keeps its room. Package names are never shown.
 */
@Composable
private fun AppEditorRow(
    app: CarAppEntry,
    shown: Boolean,
    canUp: Boolean,
    canDown: Boolean,
    chrome: CarSettingsChrome,
    onToggle: (Boolean) -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 520.dp || LocalDensity.current.fontScale > 1.25f
        val labelColor = if (shown) chrome.text else chrome.muted
        if (!stacked) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(app, 40, tint = chrome.text)
                Spacer(Modifier.width(14.dp))
                Text(
                    app.label,
                    color = labelColor,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                MoveButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.setup_app_move_up), canUp, chrome, onUp)
                MoveButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.setup_app_move_down), canDown, chrome, onDown)
                CarSwitch(checked = shown, onCheckedChange = onToggle)
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app, 40, tint = chrome.text)
                    Spacer(Modifier.width(14.dp))
                    Text(
                        app.label,
                        color = labelColor,
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CarSwitch(checked = shown, onCheckedChange = onToggle)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MoveButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.setup_app_move_up), canUp, chrome, onUp)
                    MoveButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.setup_app_move_down), canDown, chrome, onDown)
                }
            }
        }
    }
}

@Composable
private fun MoveButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    chrome: CarSettingsChrome,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier.size(56.dp).clip(shape).carFocusHighlight(shape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) chrome.text else chrome.muted.copy(alpha = 0.4f),
            modifier = Modifier.size(28.dp),
        )
    }
}
