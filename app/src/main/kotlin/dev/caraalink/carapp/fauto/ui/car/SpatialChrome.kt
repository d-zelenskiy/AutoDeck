package dev.caraalink.carapp.fauto.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreHoriz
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.caraalink.R
import dev.caraalink.carapp.fauto.ui.theme.LocalCarDimens
import dev.caraalink.ui.theme.spatial.liquidGlass
import kotlin.math.roundToInt

/** One 48 dp icon action in the shared Spatial top bar. */
internal data class SpatialBarAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

/** Shared 48 dp circular glass-like bar button (44 dp visual disc inside the 48 dp touch target). */
@Composable
internal fun SpatialBarIconButton(
    skin: SpatialSkin,
    action: SpatialBarAction,
    modifier: Modifier = Modifier,
) {
    SpatialCircleButton(
        skin = skin,
        label = action.label,
        onClick = action.onClick,
        modifier = modifier,
        enabled = action.enabled,
        touchSize = 48.dp,
        visualSize = 44.dp,
    ) {
        Icon(action.icon, null, tint = skin.tokens.ink, modifier = Modifier.size(22.dp))
    }
}

/** Shared leading app icon (no click target) for window root screens. */
@Composable
internal fun SpatialBarAppIcon(app: CarAppEntry) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        AppIcon(app, 44)
    }
}

/** Shared leading back button. */
@Composable
internal fun SpatialBarBack(skin: SpatialSkin, label: String, onClick: () -> Unit) {
    SpatialBarIconButton(
        skin = skin,
        action = SpatialBarAction(Icons.AutoMirrored.Rounded.ArrowBack, label, onClick),
    )
}

/** Shared 56 dp glass tab pill for the bar's scrollable tab strip. */
@Composable
internal fun SpatialBarTab(
    skin: SpatialSkin,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
) {
    val (_, fg) = spatialPillColors(skin, selected)
    Row(
        Modifier.height(56.dp)
            .spatialPill(skin, selected = selected, onClick = onClick, onClickLabel = label)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Shared Spatial top bar: 92 dp slot (8 dp top inset + 84 dp capsule, 12 dp side inset + window
 * chrome inset), 26 dp liquid-glass capsule. Width priority: leading 48 dp -> title/tabs
 * weight(1f) -> primary action 48 dp -> More 48 dp -> accent chip 120 dp; chip drops first, then
 * secondary actions collapse into More. Tabs scroll horizontally and never wrap.
 */
@Composable
internal fun SpatialTopBar(
    skin: SpatialSkin,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    tabs: (@Composable RowScope.() -> Unit)? = null,
    primary: SpatialBarAction? = null,
    actions: List<SpatialBarAction> = emptyList(),
    accentChip: (@Composable () -> Unit)? = null,
    accentChipWidth: Dp = 120.dp,
) {
    val chrome = LocalSpatialWindowChrome.current
    val endInset = if (chrome.active) chrome.topEndInset else 0.dp
    val tokens = skin.tokens
    val gap = 8.dp
    // Keep a readable title while an accent chip is present; actions collapse only when even a
    // compact title no longer fits (305 dp windows still show leading + title + one action).
    val titleMinChip = 88.dp
    val titleMinAction = 64.dp
    var openMore by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxWidth().then(modifier)) {
        val boundsW = maxWidth
        val capsuleW = (boundsW - 12.dp - 12.dp - endInset).coerceAtLeast(0.dp)
        val innerW = (capsuleW - 24.dp).coerceAtLeast(0.dp)
        val leadingW = 48.dp

        fun rowWidth(primaryShown: Boolean, secondaryCount: Int, moreShown: Boolean, chipShown: Boolean): Dp {
            var children = 1
            var width = leadingW
            if (primaryShown) { children++; width += 48.dp }
            if (secondaryCount > 0) { children += secondaryCount; width += 48.dp * secondaryCount }
            if (moreShown) { children++; width += 48.dp }
            if (chipShown) { children++; width += accentChipWidth }
            return width + gap * (children - 1)
        }

        var showChip = accentChip != null
        var secondaryDirect = actions.size
        var showMore = false
        val hasTitleArea = title != null || tabs != null
        fun fitsWithTitle(minTitle: Dp): Boolean =
            innerW >= rowWidth(primary != null, secondaryDirect, showMore, showChip) + gap + minTitle

        if (hasTitleArea) {
            if (showChip && !fitsWithTitle(titleMinChip)) showChip = false
            if (secondaryDirect > 0 && !fitsWithTitle(titleMinAction)) {
                secondaryDirect = 0
                showMore = true
            }
            if (showChip && !fitsWithTitle(titleMinChip)) showChip = false
        } else {
            if (showChip && innerW < rowWidth(primary != null, secondaryDirect, showMore, true)) showChip = false
            if (secondaryDirect > 0 && innerW < rowWidth(primary != null, secondaryDirect, showMore, false)) {
                secondaryDirect = 0
                showMore = true
            }
            if (showChip && innerW < rowWidth(primary != null, secondaryDirect, showMore, true)) showChip = false
        }

        val actionsW = rowWidth(primary != null, secondaryDirect, showMore, showChip)
        val titleSpace = (innerW - actionsW - gap).coerceAtLeast(0.dp)
        val endActionCount = (if (primary != null) 1 else 0) + secondaryDirect +
            (if (showMore) 1 else 0) + (if (showChip) 1 else 0)
        val showTitleArea = hasTitleArea &&
            !(innerW < 220.dp && endActionCount >= 2) &&
            (titleSpace >= 56.dp || (endActionCount <= 1 && titleSpace >= 24.dp))

        Box(
            Modifier.fillMaxWidth().height(92.dp)
                .padding(start = 12.dp, end = 12.dp + endInset, top = 8.dp),
        ) {
            Row(
                Modifier.fillMaxSize()
                    .liquidGlass(
                        tokens = tokens,
                        shape = SpatialOuterShape,
                        backdrop = skin.map,
                        fill = tokens.fill,
                        drawShadow = false,
                    )
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { leading() }
                if (showTitleArea) {
                    if (tabs != null) {
                        Row(
                            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            content = tabs,
                        )
                    } else if (title != null) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 28.sp,
                                lineHeight = 34.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = tokens.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (primary != null) SpatialBarIconButton(skin, primary)
                actions.take(secondaryDirect).forEach { SpatialBarIconButton(skin, it) }
                if (showMore) {
                    SpatialBarIconButton(
                        skin = skin,
                        action = SpatialBarAction(
                            icon = Icons.Rounded.MoreHoriz,
                            label = stringResource(R.string.player_actions_more),
                            onClick = { openMore = true },
                        ),
                    )
                }
                if (showChip && accentChip != null) {
                    Box(Modifier.widthIn(max = accentChipWidth)) { accentChip() }
                }
            }
        }

        if (openMore) {
            val density = LocalDensity.current
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(
                    x = -with(density) { (12.dp + endInset).roundToPx() },
                    y = with(density) { 92.dp.roundToPx() },
                ),
                onDismissRequest = { openMore = false },
                properties = PopupProperties(focusable = true),
            ) {
                val popShape = RoundedCornerShape(22.dp)
                Column(
                    Modifier.widthIn(max = 260.dp)
                        .padding(8.dp)
                        .clipShape(popShape, tokens.sheetFill, tokens.rimColors.first())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    actions.forEach { action ->
                        val rowShape = RoundedCornerShape(14.dp)
                        Row(
                            Modifier.fillMaxWidth().height(64.dp)
                                .clipShape(rowShape, tokens.chipFill, Color.Transparent)
                                .carFocusHighlight(rowShape)
                                .clickable(enabled = action.enabled) {
                                    openMore = false
                                    action.onClick()
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(action.icon, null, tint = tokens.ink, modifier = Modifier.size(24.dp))
                            Text(action.label, color = tokens.ink, fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Root scaffold: shared bar (optionally hidden) above a full-remaining-height content box. */
@Composable
internal fun SpatialScreenScaffold(
    skin: SpatialSkin,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    tabs: (@Composable RowScope.() -> Unit)? = null,
    primary: SpatialBarAction? = null,
    actions: List<SpatialBarAction> = emptyList(),
    accentChip: (@Composable () -> Unit)? = null,
    accentChipWidth: Dp = 120.dp,
    barVisible: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        if (barVisible) {
            SpatialTopBar(
                skin = skin,
                leading = leading,
                title = title,
                tabs = tabs,
                primary = primary,
                actions = actions,
                accentChip = accentChip,
                accentChipWidth = accentChipWidth,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = content)
    }
}

private fun Modifier.clipShape(shape: RoundedCornerShape, fill: Color, rim: Color): Modifier =
    this.then(Modifier.clip(shape).background(fill).border(1.dp, rim, shape))
