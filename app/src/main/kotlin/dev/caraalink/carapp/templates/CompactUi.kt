package dev.caraalink.carapp.templates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Density tier for compact (dashboard map-card) template rendering. */
internal enum class CompactTier { SHORT, STANDARD, LARGE }

/**
 * Compact template metrics. The panel/card height picks the tier:
 * Short (<300 dp), Standard (300..399 dp), Large (>=400 dp).
 */
@Immutable
internal data class CompactDimens(
    val gutter: Dp = 8.dp,
    val cardRadius: Dp = 20.dp,
    val touchTarget: Dp = 56.dp,
    val iconSize: Dp = 22.dp,
    val headerMinHeight: Dp = 48.dp,
    val headerPadding: Dp = 8.dp,
    val rowMinHeight: Dp = 56.dp,
    val rowGap: Dp = 3.dp,
    val listHpad: Dp = 8.dp,
    val rowHpadStart: Dp = 14.dp,
    val rowHpadEnd: Dp = 10.dp,
    val rowVpad: Dp = 6.dp,
    val rowTitleSp: Int = 18,
    val rowTitleLineSp: Int = 24,
    val secondarySp: Int = 14,
    val secondaryLineSp: Int = 18,
    val rowIconSize: Dp = 32.dp,
    val rowImageSize: Dp = 36.dp,
    val groupOuter: Dp = 16.dp,
    val groupInner: Dp = 6.dp,
    val stripGap: Dp = 6.dp,
    val stripIcon: Dp = 24.dp,
)

internal const val COMPACT_ACTION_DP = 48f
internal const val COMPACT_ACTION_MAX_DP = 144f
internal const val COMPACT_PANEL_MIN_DP = 200f
internal const val COMPACT_PANEL_MAX_DP = 304f
internal const val COMPACT_PANEL_RATIO = 0.54f
internal const val COMPACT_LANE_GAP_DP = 6f
internal const val COMPACT_LANE_MIN_DP = 48f
internal const val COMPACT_HEADER_TITLE_SMALL_SP = 16
internal const val COMPACT_HEADER_TITLE_STANDARD_SP = 18
internal const val COMPACT_HEADER_TITLE_LARGE_SP = 20

internal fun compactTier(panelInnerHeightDp: Float): CompactTier = when {
    panelInnerHeightDp >= 400f -> CompactTier.LARGE
    panelInnerHeightDp >= 300f -> CompactTier.STANDARD
    else -> CompactTier.SHORT
}

internal fun compactDimens(tier: CompactTier): CompactDimens = when (tier) {
    CompactTier.SHORT -> CompactDimens(
        headerMinHeight = 48.dp,
        rowMinHeight = 50.dp,
        rowGap = 2.dp,
        listHpad = 6.dp,
        rowHpadStart = 12.dp,
        rowHpadEnd = 8.dp,
        rowVpad = 4.dp,
        rowTitleSp = 16,
        rowTitleLineSp = 20,
        secondarySp = 14,
        secondaryLineSp = 18,
        rowIconSize = 28.dp,
        rowImageSize = 32.dp,
        groupOuter = 14.dp,
        groupInner = 4.dp,
        stripGap = 4.dp,
        stripIcon = 22.dp,
    )
    CompactTier.STANDARD -> CompactDimens(
        headerMinHeight = 48.dp,
        rowMinHeight = 56.dp,
        rowGap = 3.dp,
        listHpad = 8.dp,
        rowHpadStart = 14.dp,
        rowHpadEnd = 10.dp,
        rowVpad = 6.dp,
        rowTitleSp = 18,
        rowTitleLineSp = 24,
        secondarySp = 14,
        secondaryLineSp = 18,
        rowIconSize = 32.dp,
        rowImageSize = 36.dp,
        groupOuter = 16.dp,
        groupInner = 6.dp,
        stripGap = 6.dp,
        stripIcon = 24.dp,
    )
    CompactTier.LARGE -> CompactDimens(
        headerMinHeight = 52.dp,
        rowMinHeight = 64.dp,
        rowGap = 4.dp,
        listHpad = 10.dp,
        rowHpadStart = 16.dp,
        rowHpadEnd = 12.dp,
        rowVpad = 8.dp,
        rowTitleSp = 20,
        rowTitleLineSp = 26,
        secondarySp = 15,
        secondaryLineSp = 20,
        rowIconSize = 36.dp,
        rowImageSize = 44.dp,
        groupOuter = 18.dp,
        groupInner = 8.dp,
        stripGap = 8.dp,
        stripIcon = 24.dp,
    )
}

internal val LocalCompact = staticCompositionLocalOf { false }
internal val LocalCompactTier = staticCompositionLocalOf { CompactTier.STANDARD }

@Composable
internal fun compactDimens(): CompactDimens = compactDimens(LocalCompactTier.current)

internal fun compactHeaderTitleSp(tier: CompactTier): Int = when (tier) {
    CompactTier.SHORT -> COMPACT_HEADER_TITLE_SMALL_SP
    CompactTier.STANDARD -> COMPACT_HEADER_TITLE_STANDARD_SP
    CompactTier.LARGE -> COMPACT_HEADER_TITLE_LARGE_SP
}

/**
 * Start-side panel width in compact map templates: 54% of inner width, clamped 200..304 dp.
 * On very narrow screens it shrinks further so a usable map lane (at least one action wide)
 * always remains to the right of the panel.
 */
internal fun compactPanelWidth(innerWidthDp: Float): Float {
    val usable = innerWidthDp.coerceAtLeast(0f)
    val maxWithLane = (usable - COMPACT_LANE_GAP_DP - COMPACT_LANE_MIN_DP).coerceAtLeast(0f)
    return (usable * COMPACT_PANEL_RATIO).coerceIn(COMPACT_PANEL_MIN_DP, COMPACT_PANEL_MAX_DP)
        .coerceAtMost(maxWithLane)
        .coerceAtMost(usable)
}

/** Map lane width to the right of the compact panel (panel + 6 dp gap). */
internal fun compactLaneWidth(innerWidthDp: Float): Float =
    (innerWidthDp - compactPanelWidth(innerWidthDp) - COMPACT_LANE_GAP_DP).coerceAtLeast(0f)

/** Worst-case width of one compact action in a strip: icon square, or a titled pill at its cap. */
internal fun compactActionWidthDp(titled: Boolean): Float =
    if (titled) COMPACT_ACTION_MAX_DP else COMPACT_ACTION_DP

/**
 * Number of rows a wrapping (FlowRow) action strip occupies in [laneWidthDp]. Items use their
 * worst-case widths, so this is an upper bound on the actual rendered rows.
 */
internal fun compactStripRows(widthsDp: List<Float>, laneWidthDp: Float, gapDp: Float): Int {
    if (widthsDp.isEmpty()) return 0
    val lane = laneWidthDp.coerceAtLeast(0f)
    val gap = gapDp.coerceAtLeast(0f)
    var rows = 1
    var rowWidth = 0f
    var inRow = false
    for (w in widthsDp) {
        val width = w.coerceAtMost(lane)
        if (!inRow) {
            rowWidth = width
            inRow = true
        } else if (rowWidth + gap + width <= lane + 0.001f) {
            rowWidth += gap + width
        } else {
            rows++
            rowWidth = width
        }
    }
    return rows
}

internal fun compactStripHeight(rows: Int, gapDp: Float): Float =
    if (rows <= 0) 0f else rows * COMPACT_ACTION_DP + (rows - 1) * gapDp

/** Layout plan for compact map action strips: wrapping top rows + bottom map controls. */
internal data class CompactMapStripPlan(
    val topVisibleCount: Int,
    val laneWidthDp: Float,
)

/**
 * Collision plan for compact map strips. Map actions always stay; top actions are a prefix that
 * fits above them. Widths are worst-case compact action widths so the rendered FlowRows never
 * grow taller than the planned rows (no overlap).
 */
internal fun compactMapStripPlan(
    topWidthsDp: List<Float>,
    mapWidthsDp: List<Float>,
    laneWidthDp: Float,
    laneHeightDp: Float,
    gapDp: Float,
): CompactMapStripPlan {
    val mapRows = compactStripRows(mapWidthsDp, laneWidthDp, gapDp)
    val mapHeight = compactStripHeight(mapRows, gapDp)
    val gap = if (mapRows > 0 && topWidthsDp.isNotEmpty()) gapDp else 0f
    val remaining = laneHeightDp - mapHeight - gap
    var visibleTop = 0
    for (k in topWidthsDp.indices) {
        val rows = compactStripRows(topWidthsDp.subList(0, k + 1), laneWidthDp, gapDp)
        if (compactStripHeight(rows, gapDp) <= remaining + 0.001f) visibleTop = k + 1 else break
    }
    return CompactMapStripPlan(topVisibleCount = visibleTop, laneWidthDp = laneWidthDp)
}
