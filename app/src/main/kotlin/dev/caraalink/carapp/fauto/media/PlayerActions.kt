package dev.caraalink.carapp.fauto.media

/**
 * Pure layout/classification logic for the now-playing custom action row: turns app actions into
 * pills/circles, splits them around the transport cluster and fits them into the actual measured
 * action-row width before falling back to the overflow panel. Kept free of Compose so it can be
 * JVM-tested.
 */
internal object PlayerActions {
    enum class Style { PILL, CIRCLE }

    data class Chip(
        val action: CustomAction,
        val label: String,
        val style: Style,
        val sparkle: Boolean = false,
    ) {
        val hasIcon: Boolean get() = action.icon != null || sparkle
        val contentDescription: String get() = label.ifEmpty { action.id }
    }

    /** Visual diameter of an icon-only circle. */
    const val VISUAL_CIRCLE_DP = 64f
    /** Touch container width/height: circles, pills and the overflow button never go below this. */
    const val TOUCH_CIRCLE_DP = 76f
    const val CHIP_GAP_DP = 8f
    /** Pill visual width = horizontal padding 16+16 + icon 28 + gap 8 + measured/estimated text. */
    const val PILL_PADDING_DP = 32f
    const val PILL_ICON_DP = 28f
    const val PILL_ICON_GAP_DP = 8f
    const val PILL_MAX_DP = 220f
    /** Conservative average glyph width for labelLarge 22sp, including wide Cyrillic letters. */
    const val PILL_TEXT_CHAR_DP = 13f
    const val OVERFLOW_BUTTON_DP = TOUCH_CIRCLE_DP
    const val SIDE_MARGIN_DP = 12f
    const val TRANSPORT_GAP_DP = 12f
    const val TRANSPORT_GAPS_DP = TRANSPORT_GAP_DP * 2f
    const val SECONDARY_SIZE_DP = 76f

    /** Classifies one app action per the player spec; null means it has nothing to show. */
    fun chip(action: CustomAction): Chip? {
        val label = MediaActionLabels.displayLabel(action.label)
        val sparkle = action.id == "my_wave"
        return when {
            sparkle -> Chip(action, label, Style.PILL, sparkle = true)
            action.icon != null && label.isNotEmpty() -> Chip(action, label, Style.PILL)
            action.icon != null -> Chip(action, label, Style.CIRCLE)
            label.isNotEmpty() -> Chip(action, label, Style.PILL)
            else -> null
        }
    }

    fun chips(actions: List<CustomAction>): List<Chip> = actions.mapNotNull(::chip)

    /** Estimated pill visual width (without the 76 dp touch minimum) from a label length. */
    fun pillVisualWidthDp(labelLength: Int, hasIcon: Boolean = true): Float =
        (PILL_PADDING_DP + (if (hasIcon) PILL_ICON_DP + PILL_ICON_GAP_DP else 0f) + labelLength * PILL_TEXT_CHAR_DP)
            .coerceAtMost(PILL_MAX_DP)

    /** Exact pill visual width when the UI measured the label text width with the real font. */
    fun pillVisualWidthDp(hasIcon: Boolean, textWidthDp: Float): Float =
        (PILL_PADDING_DP + (if (hasIcon) PILL_ICON_DP + PILL_ICON_GAP_DP else 0f) + textWidthDp)
            .coerceAtMost(PILL_MAX_DP)

    /** Layout width of a pill: its full touch container, never below 76 dp. */
    fun touchWidthDp(visualWidthDp: Float): Float = maxOf(TOUCH_CIRCLE_DP, visualWidthDp)

    fun estimateWidthDp(chip: Chip): Float = when (chip.style) {
        Style.CIRCLE -> TOUCH_CIRCLE_DP
        Style.PILL -> touchWidthDp(pillVisualWidthDp(chip.label.length, chip.hasIcon))
    }

    /** First half (rounded up) left of transport, second half right of it. */
    fun split(chips: List<Chip>): Pair<List<Chip>, List<Chip>> {
        val startCount = (chips.size + 1) / 2
        return chips.take(startCount) to chips.drop(startCount)
    }

    fun transportWidthDp(
        playSizeDp: Float,
        secondarySizeDp: Float = SECONDARY_SIZE_DP,
        transportGapDp: Float = TRANSPORT_GAP_DP,
    ): Float = playSizeDp + 2f * secondarySizeDp + 2f * transportGapDp

    /** Actual width of either side of the centered transport cluster. */
    fun sideBoxDp(maxWidthDp: Float, transportWidthDp: Float): Float =
        ((maxWidthDp - transportWidthDp) / 2f).coerceAtLeast(0f)

    /** Usable width of each side group after the centered transport and breathing margin. */
    fun sideBudgetDp(maxWidthDp: Float, transportWidthDp: Float): Float =
        (sideBoxDp(maxWidthDp, transportWidthDp) - SIDE_MARGIN_DP).coerceAtLeast(0f)

    data class Layout(
        val startVisible: List<Chip>,
        val endVisible: List<Chip>,
        /** Original chips hidden from the row; all are reachable in the overflow panel. */
        val overflow: List<Chip>,
        val moreOnStart: Boolean,
        val moreOnEnd: Boolean,
        /**
         * The side boxes beside the centered transport cannot hold a full 76 dp control: the UI
         * renders the transport on its own row and the queue/More controls in a second row
         * instead of clamping a 76 dp child into a narrower box.
         */
        val stacked: Boolean = false,
    ) {
        val hasOverflow: Boolean get() = overflow.isNotEmpty()
    }

    /**
     * Computes the full action row for the *measured* action-row width [maxWidthDp].
     * Transport stays centered; queue stays last on the end side when present; when actions don't
     * fit, as many as fit are shown (preferring pills, converting icon pills to 76 dp circles when
     * needed) and one More button is placed on whichever side has room for it. Every remaining
     * action is returned in [Layout.overflow]. Widths come from [widthOf] (the UI passes measured
     * text widths; tests use the conservative estimates).
     */
    fun layout(
        chips: List<Chip>,
        maxWidthDp: Float,
        playSizeDp: Float,
        hasQueue: Boolean = false,
        queueWidthDp: Float = 0f,
        widthOf: (Chip) -> Float = ::estimateWidthDp,
        secondarySizeDp: Float = SECONDARY_SIZE_DP,
        spacingDp: Float = CHIP_GAP_DP,
        transportGapDp: Float = TRANSPORT_GAP_DP,
    ): Layout {
        if (chips.isEmpty()) {
            val transport = transportWidthDp(playSizeDp, secondarySizeDp, transportGapDp)
            return Layout(emptyList(), emptyList(), emptyList(), moreOnStart = false, moreOnEnd = false, stacked = sideBoxDp(maxWidthDp, transport) < OVERFLOW_BUTTON_DP)
        }
        val transport = transportWidthDp(playSizeDp, secondarySizeDp, transportGapDp)
        val sideBox = sideBoxDp(maxWidthDp, transport)
        val budget = sideBudgetDp(maxWidthDp, transport)
        val gap = spacingDp
        val (startChips, endChips) = split(chips)
        val queuePart = if (hasQueue) queueWidthDp else 0f

        // No side box can hold a full 76 dp control (plus transport): all actions go to overflow,
        // rendered in a second row where a full-size More button is reachable without clamping.
        if (sideBox < OVERFLOW_BUTTON_DP) {
            return Layout(emptyList(), emptyList(), chips, moreOnStart = false, moreOnEnd = false, stacked = true)
        }

        // First try without the More button: everything that fits stays in its preferred style.
        val rawStart = fitActions(startChips, budget, gap, widthOf)
        val rawEndCap = (budget - (if (hasQueue) queuePart + gap else 0f)).coerceAtLeast(0f)
        val rawEnd = fitActions(endChips, rawEndCap, gap, widthOf)
        val rawOverflow = rawStart.second + rawEnd.second
        if (rawOverflow.isEmpty()) {
            return Layout(rawStart.first, rawEnd.first, emptyList(), moreOnStart = false, moreOnEnd = false)
        }

        // Need a More button. Option A: More on the end side before the queue chip.
        val endFixed = OVERFLOW_BUTTON_DP + (if (hasQueue) gap + queuePart else 0f)
        val optionEnd = if (endFixed <= budget + 0.001f) {
            val startCap = budget
            val endActionsCap = (budget - endFixed - gap).coerceAtLeast(0f)
            val s = fitActions(startChips, startCap, gap, widthOf)
            val e = fitActions(endChips, endActionsCap, gap, widthOf)
            Layout(s.first, e.first, s.second + e.second, moreOnStart = false, moreOnEnd = true)
        } else null

        // Option B: More on the start side (frees the end side for the queue chip).
        val optionStart = if (OVERFLOW_BUTTON_DP <= budget + 0.001f) {
            val startActionsCap = (budget - OVERFLOW_BUTTON_DP - gap).coerceAtLeast(0f)
            val endCap = (budget - (if (hasQueue) queuePart + gap else 0f)).coerceAtLeast(0f)
            val s = fitActions(startChips, startActionsCap, gap, widthOf)
            val e = fitActions(endChips, endCap, gap, widthOf)
            Layout(s.first, e.first, s.second + e.second, moreOnStart = true, moreOnEnd = false)
        } else null

        val candidates = listOfNotNull(optionEnd, optionStart)
        val best = candidates.maxWithOrNull(
            compareBy<Layout> { it.startVisible.size + it.endVisible.size }
                .thenBy { if (it.moreOnEnd) 1 else 0 },
        )
        if (best != null) return best

        // Extremely tight width: keep every action reachable in overflow and put More where the
        // side box actually has room for a full 76 dp button (queue stays on the end side).
        val sideRoom = sideBox
        val endRoom = sideRoom - (if (hasQueue) gap + queuePart else 0f)
        val moreOnStart = endRoom < OVERFLOW_BUTTON_DP && sideRoom >= OVERFLOW_BUTTON_DP
        return Layout(emptyList(), emptyList(), chips, moreOnStart, !moreOnStart)
    }

    private fun fitActions(
        chips: List<Chip>,
        capacityDp: Float,
        spacingDp: Float,
        widthOf: (Chip) -> Float,
    ): Pair<List<Chip>, List<Chip>> {
        val visible = ArrayList<Chip>(chips.size)
        val overflow = ArrayList<Chip>()
        var used = 0f
        for (chip in chips) {
            val preferredWidth = widthOf(chip)
            val preferredNeed = preferredWidth + if (visible.isEmpty()) 0f else spacingDp
            if (used + preferredNeed <= capacityDp + 0.001f) {
                visible += chip
                used += preferredNeed
                continue
            }
            if (chip.style == Style.PILL && chip.hasIcon) {
                val circular = chip.copy(style = Style.CIRCLE)
                val circleWidth = widthOf(circular)
                val circleNeed = circleWidth + if (visible.isEmpty()) 0f else spacingDp
                if (used + circleNeed <= capacityDp + 0.001f) {
                    visible += circular
                    used += circleNeed
                    continue
                }
            }
            overflow += chip
        }
        return visible to overflow
    }
}
