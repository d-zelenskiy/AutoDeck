package dev.caraalink.carapp.fauto.media

/** Which player layout the available bounds picked. */
internal enum class NowPlayingMode { SIDE_BY_SIDE, STACK_HERO, COMPACT }

/** Hero size tier (or the side/compact sentinel). */
internal enum class NowPlayingTier { FULL, A, B, C, COMPACT }

internal data class TransportDp(val secondary: Float, val play: Float, val gap: Float)

/**
 * Pure now-playing layout decision (all values in dp/sp, free of Compose so it is JVM-testable).
 * Normal split panes get a height-budgeted STACK_HERO with a single artwork and info card;
 * COMPACT is only for genuinely small bounds. Vertical budgets are built from real component
 * heights plus a small safety margin, including the measured/estimated error card height.
 */
internal data class NowPlayingLayout(
    val mode: NowPlayingMode,
    val tier: NowPlayingTier,
    /** Side artwork diameter, hero artwork diameter, or compact mini artwork diameter. */
    val art: Float,
    val titleSizeSp: Float,
    val titleLineHeightSp: Float,
    val titleLines: Int,
    val artistSizeSp: Float,
    val artistLineHeightSp: Float,
    val eyebrow: Boolean,
    /** Times under the seek bar (hero tier A / side full info). */
    val seekBelow: Boolean,
    val transportPlay: Float,
    val transportSecondary: Float,
    val transportGap: Float,
    val outerH: Float,
    val outerV: Float,
    val artGap: Float,
    val cardPadH: Float,
    val cardPadV: Float,
    val fullInfo: Boolean = false,
    val footerVisible: Boolean = false,
    val showSeek: Boolean = true,
    val compactShowArt: Boolean = false,
    /** Realistic error block height (card + spacer) reserved in the vertical budget. */
    val errorExtra: Float = 0f,
    val endInset: Float = 0f,
    val innerW: Float = 0f,
    val innerH: Float = 0f,
    /** Hero: vertical budget excluding art; side/compact: required content height. */
    val nonArtHeight: Float = 0f,
    /** Total vertical height the chosen mode needs. */
    val requiredHeight: Float = 0f,
)

internal fun compactTransportSizesDp(innerWidth: Float): TransportDp = when {
    innerWidth >= 260f -> TransportDp(secondary = 76f, play = 84f, gap = 12f)
    innerWidth >= 240f -> TransportDp(secondary = 72f, play = 80f, gap = 8f)
    innerWidth >= 216f -> TransportDp(secondary = 64f, play = 72f, gap = 8f)
    innerWidth >= 184f -> TransportDp(secondary = 56f, play = 64f, gap = 4f)
    innerWidth >= 160f -> TransportDp(secondary = 48f, play = 56f, gap = 4f)
    else -> TransportDp(secondary = 48f, play = 48f, gap = 0f)
}

/** Descending compact transport options used to step down again when height is the limit. */
private val COMPACT_TRANSPORT_LADDER = listOf(
    TransportDp(secondary = 76f, play = 84f, gap = 12f),
    TransportDp(secondary = 72f, play = 80f, gap = 8f),
    TransportDp(secondary = 64f, play = 72f, gap = 8f),
    TransportDp(secondary = 56f, play = 64f, gap = 4f),
    TransportDp(secondary = 48f, play = 56f, gap = 4f),
    TransportDp(secondary = 48f, play = 48f, gap = 0f),
)

private fun transportWidth(t: TransportDp): Float = t.play + 2f * t.secondary + 2f * t.gap

private fun guardTransport(base: TransportDp, innerWidth: Float): TransportDp =
    if (transportWidth(base) > innerWidth) compactTransportSizesDp(innerWidth) else base

// Real component dimensions used by the vertical budgets.
private const val HERO_SAFETY_DP = 8f
private const val SIDE_SAFETY_DP = 8f
private const val COMPACT_SAFETY_DP = 4f
private const val ERROR_ICON_DP = 40f
private const val ERROR_PADDING_V_DP = 40f // 20 dp top + 20 dp bottom
private const val ERROR_LINE_HEIGHT_DP = 24f // titleMedium line height per line
private const val ERROR_PILL_DP = 56f
private const val ERROR_SAFETY_DP = 14f
private const val HEADER_BUTTON_DP = 48f
private const val COMPACT_MIN_TEXT_DP = 96f
private const val SEEK_HEIGHT_DP = 48f
private const val TIME_ROW_DP = 18f
private const val COMPACT_MINI_GAP_DP = 8f

/**
 * Height the ErrorCard takes vertically: 20 dp padding top/bottom, max(40 dp icon, 1-3 text
 * lines, 56 dp action Pill) content, plus the spacer before the next row.
 */
internal fun errorBlockHeight(
    hasError: Boolean,
    hasAction: Boolean = false,
    lines: Int = 1,
    fontScale: Float = 1f,
    spacer: Float = 6f,
): Float {
    if (!hasError) return 0f
    val textHeight = lines.coerceAtLeast(1) * ERROR_LINE_HEIGHT_DP * fontScale
    val content = maxOf(ERROR_ICON_DP, textHeight, if (hasAction) ERROR_PILL_DP else 0f)
    // Extra safety the reviewer asked for: a 1-line error still reserves >= 100 dp including
    // the spacer (40 dp padding + 40 dp icon row + 6 dp spacer + 14 dp margin).
    return ERROR_PADDING_V_DP + content + ERROR_SAFETY_DP + spacer
}

/**
 * Conservative line-count estimate for the error message (max 3 lines shown by ErrorCard).
 * A trailing action Pill eats horizontal room on narrow cards, so fewer chars fit per line.
 */
internal fun estimateErrorLines(message: String?, hasAction: Boolean = false): Int {
    if (message.isNullOrEmpty()) return 1
    val charsPerLine = if (hasAction) 12 else 18
    return ((message.length + charsPerLine - 1) / charsPerLine).coerceIn(1, 3)
}

internal fun nowPlayingLayout(
    boundsW: Float,
    boundsH: Float,
    endInset: Float = 0f,
    hasDuration: Boolean = true,
    hasArtist: Boolean = true,
    hasError: Boolean = false,
    hasErrorAction: Boolean = false,
    errorLines: Int = 1,
    hasHeaderAction: Boolean = false,
    fontScale: Float = 1f,
): NowPlayingLayout {
    // ---- SIDE_BY_SIDE: compute real info-pane height requirements for full vs compact info
    val sideRoomy = boundsH >= 360f
    val sideOuterH = if (sideRoomy) 24f else 16f
    val sideOuterV = 12f
    val sideAvailW = (boundsW - sideOuterH * 2f).coerceAtLeast(0f)
    val sideAvailH = (boundsH - sideOuterV * 2f).coerceAtLeast(0f)
    val sideFooterVisible = boundsH >= 380f
    val sideFooterReserve = if (sideFooterVisible) 40f else 0f
    val sideInfoAvailH = (sideAvailH - sideFooterReserve).coerceAtLeast(0f)
    val sideArtGap = 20f
    val sideMinInfoW = 320f
    val sideMinArt = 180f
    val sideCandidateArt = minOf(sideAvailH, 300f, (sideAvailW - sideArtGap - sideMinInfoW).coerceAtLeast(0f))
    val sideInfoWidth = (sideAvailW - sideCandidateArt - sideArtGap).coerceAtLeast(0f)
    val sideWidthOk = sideAvailW >= 640f && sideAvailH >= 280f &&
        sideCandidateArt >= sideMinArt && sideInfoWidth >= 460f

    val sideErrorFull = errorBlockHeight(hasError, hasErrorAction, errorLines, fontScale, spacer = 10f)
    val sideErrorCompact = errorBlockHeight(hasError, hasErrorAction, errorLines, fontScale, spacer = 6f)
    val sideFullInnerW = (sideInfoWidth - 40f - endInset).coerceAtLeast(0f)
    val sideFullTransport = guardTransport(TransportDp(76f, 96f, 12f), sideFullInnerW)
    val sideCompactInnerW = (sideInfoWidth - 32f - endInset).coerceAtLeast(0f)
    val sideCompactTransport = guardTransport(compactTransportSizesDp(sideCompactInnerW), sideCompactInnerW)

    // Full info: card padding + error + TrackHeader(24+4) + 2-line title + artist + seek
    // (times below) + transport row.
    val sideFullContentH = 40f +
        sideErrorFull +
        24f + 4f +
        2f * 36f * fontScale +
        (if (hasArtist) 2f + 24f * fontScale else 0f) +
        10f + (SEEK_HEIGHT_DP + 2f + TIME_ROW_DP * fontScale) + 10f +
        sideFullTransport.play +
        SIDE_SAFETY_DP
    // Compact info (side still side-by-side): card padding + error + 1-line title + artist +
    // seek + transport row.
    val sideCompactContentH = 32f +
        sideErrorCompact +
        28f * fontScale +
        (if (hasArtist) 2f + 20f * fontScale else 0f) +
        6f + SEEK_HEIGHT_DP + 8f +
        sideCompactTransport.play +
        SIDE_SAFETY_DP

    val sideFullInfo = boundsH >= 360f && sideInfoWidth >= 470f &&
        sideInfoAvailH >= sideFullContentH &&
        (sideInfoWidth - 40f - endInset) >= 380f
    val sideBySide = sideWidthOk && sideInfoAvailH >= sideCompactContentH
    if (sideBySide) {
        val compactInfo = !sideFullInfo
        val infoPad = if (compactInfo) 16f else 20f
        val infoInnerW = (sideInfoWidth - infoPad * 2f - endInset).coerceAtLeast(0f)
        val transport = if (compactInfo) sideCompactTransport else sideFullTransport
        val contentH = if (compactInfo) sideCompactContentH else sideFullContentH
        val requiredH = 2f * sideOuterV + maxOf(sideCandidateArt, contentH) +
            (if (sideFooterVisible) sideFooterReserve else 0f)
        return NowPlayingLayout(
            mode = NowPlayingMode.SIDE_BY_SIDE,
            tier = NowPlayingTier.FULL,
            art = sideCandidateArt,
            titleSizeSp = if (compactInfo) 24f else 28f,
            titleLineHeightSp = if (compactInfo) 28f else 34f,
            titleLines = if (compactInfo) 1 else 2,
            artistSizeSp = if (compactInfo) 18f else 20f,
            artistLineHeightSp = if (compactInfo) 22f else 26f,
            eyebrow = !compactInfo,
            seekBelow = sideFullInfo,
            transportPlay = transport.play,
            transportSecondary = transport.secondary,
            transportGap = transport.gap,
            outerH = sideOuterH,
            outerV = sideOuterV,
            artGap = sideArtGap,
            cardPadH = infoPad,
            cardPadV = infoPad,
            fullInfo = sideFullInfo,
            footerVisible = sideFooterVisible,
            errorExtra = if (compactInfo) sideErrorCompact else sideErrorFull,
            endInset = endInset,
            innerW = infoInnerW,
            innerH = sideInfoAvailH,
            nonArtHeight = contentH,
            requiredHeight = requiredH,
        )
    }

    // ---- STACK_HERO: height-budgeted artwork + info card (no footer, no duplicate mini art)
    if (boundsW >= 280f && boundsH >= 400f) {
        val tier = when {
            boundsH >= 640f && (boundsW - 48f) >= 420f -> NowPlayingTier.A
            boundsH >= 480f -> NowPlayingTier.B
            else -> NowPlayingTier.C
        }
        var outerH: Float
        var outerV: Float
        var artGap: Float
        var padH: Float
        var padV: Float
        var titleSize: Float
        var titleLine: Float
        var titleLines: Int
        var artistSize: Float
        var artistLine: Float
        var eyebrow: Boolean
        var baseTransport: TransportDp
        var wide = false
        when (tier) {
            NowPlayingTier.A -> {
                outerH = 24f
                outerV = 16f
                artGap = 20f
                padH = 20f
                padV = 16f
                titleSize = 28f
                titleLine = 34f
                titleLines = 2
                artistSize = 20f
                artistLine = 26f
                eyebrow = true
                baseTransport = TransportDp(76f, 96f, 12f)
            }
            NowPlayingTier.B -> {
                wide = boundsW - 40f >= 360f
                outerH = if (wide) 20f else 16f
                outerV = 16f
                artGap = 16f
                padH = 20f
                padV = if (wide) 14f else 16f
                titleSize = if (wide) 28f else 24f
                titleLine = if (wide) 34f else 28f
                titleLines = 2
                artistSize = if (wide) 20f else 18f
                artistLine = if (wide) 26f else 22f
                eyebrow = false
                baseTransport = if (wide) TransportDp(72f, 84f, 10f) else TransportDp(64f, 76f, 10f)
            }
            else -> {
                outerH = 16f
                outerV = 12f
                artGap = 12f
                padH = 16f
                padV = 12f
                wide = boundsW - 32f >= 360f
                titleSize = if (wide) 28f else 24f
                titleLine = if (wide) 34f else 28f
                titleLines = 1
                artistSize = if (wide) 20f else 18f
                artistLine = if (wide) 24f else 22f
                eyebrow = false
                baseTransport = TransportDp(64f, 76f, 10f)
            }
        }
        val errorHero = errorBlockHeight(hasError, hasErrorAction, errorLines, fontScale, spacer = 6f)
        val innerW = (boundsW - 2f * outerH - 2f * padH - endInset).coerceAtLeast(0f)
        val transport = guardTransport(baseTransport, innerW)
        val seekBelow = tier == NowPlayingTier.A
        fun contentFor(lines: Int): Float {
            val titleBlock = lines * titleLine * fontScale
            val artistBlock = if (hasArtist) 2f + artistLine * fontScale else 0f
            val headerBlock = maxOf(titleBlock + artistBlock, if (hasHeaderAction) HEADER_BUTTON_DP else 0f)
            var h = outerV * 2f + artGap + padV * 2f + errorHero
            if (eyebrow) h += 24f + 4f
            h += headerBlock
            if (hasDuration) {
                val seekBlock = if (seekBelow) SEEK_HEIGHT_DP + 2f + TIME_ROW_DP * fontScale else SEEK_HEIGHT_DP
                h += (if (tier == NowPlayingTier.A) 8f else 6f) + seekBlock +
                    (if (tier == NowPlayingTier.A) 10f else 8f)
            }
            h += transport.play
            return h + HERO_SAFETY_DP
        }
        var finalLines = titleLines
        var contentH = contentFor(finalLines)
        var rawArt = boundsH - contentH
        if (tier == NowPlayingTier.B && wide && rawArt < 170f) {
            finalLines = 1
            contentH = contentFor(finalLines)
            rawArt = boundsH - contentH
        }
        if (rawArt >= 140f) {
            val upper = minOf(300f, (boundsW - 2f * outerH).coerceAtLeast(0f))
            val art = minOf(rawArt, upper).coerceAtLeast(140f).coerceAtMost(300f)
            val innerH = (boundsH - 2f * outerV - 2f * padV).coerceAtLeast(0f)
            return NowPlayingLayout(
                mode = NowPlayingMode.STACK_HERO,
                tier = tier,
                art = art,
                titleSizeSp = titleSize,
                titleLineHeightSp = titleLine,
                titleLines = finalLines,
                artistSizeSp = artistSize,
                artistLineHeightSp = artistLine,
                eyebrow = eyebrow,
                seekBelow = seekBelow,
                transportPlay = transport.play,
                transportSecondary = transport.secondary,
                transportGap = transport.gap,
                outerH = outerH,
                outerV = outerV,
                artGap = artGap,
                cardPadH = padH,
                cardPadV = padV,
                errorExtra = errorHero,
                endInset = endInset,
                innerW = innerW,
                innerH = innerH,
                nonArtHeight = contentH,
                requiredHeight = art + contentH,
            )
        }
    }

    // ---- COMPACT: genuinely small bounds, with width/height guards for mini art and seek
    val outerH = 8f
    val outerV = 12f
    val padH = 12f
    val padV = 12f
    val innerW = (boundsW - 2f * outerH - 2f * padH).coerceAtLeast(0f)
    val innerH = (boundsH - 2f * outerV - 2f * padV).coerceAtLeast(0f)
    val headerAvail = (innerW - endInset).coerceAtLeast(0f)
    val wide = headerAvail >= 340f
    val titleSize = if (wide) 26f else 24f
    val titleLine = if (wide) 30f else 28f
    val artistSize = if (wide) 22f else 18f
    val artistLine = if (wide) 26f else 22f
    var transport = compactTransportSizesDp(innerW)
    val errorCompact = errorBlockHeight(hasError, hasErrorAction, errorLines, fontScale, spacer = 6f)

    val endWidth = if (hasHeaderAction) HEADER_BUTTON_DP else 0f
    val rawMini = minOf(84f, innerW * 0.28f, innerH * 0.26f).coerceIn(56f, 84f)
    val miniCap = headerAvail - endWidth - COMPACT_MINI_GAP_DP - COMPACT_MIN_TEXT_DP
    val miniArt = if (miniCap >= 56f) minOf(rawMini, miniCap).coerceIn(56f, 84f) else rawMini
    var showArt = innerH >= 230f && headerAvail >= 210f && miniCap >= 56f &&
        (headerAvail - miniArt - COMPACT_MINI_GAP_DP - endWidth) >= COMPACT_MIN_TEXT_DP
    var showSeek = hasDuration && innerH >= 200f
    val titleH = titleLine * fontScale
    val artistH = if (hasArtist) artistLine * fontScale else 0f
    fun compactContent(artVisible: Boolean, seekVisible: Boolean): Float {
        val headerTextH = titleH + artistH
        val headerH = maxOf(
            if (artVisible) miniArt else 0f,
            headerTextH,
            if (hasHeaderAction) HEADER_BUTTON_DP else 0f,
        )
        val seekH = if (seekVisible) 8f + SEEK_HEIGHT_DP else 0f
        return outerV * 2f + padV * 2f + errorCompact + headerH + seekH + 8f +
            transport.play + COMPACT_SAFETY_DP
    }
    var compactContentH = compactContent(showArt, showSeek)
    if (compactContentH > boundsH) {
        showArt = false
        compactContentH = compactContent(false, showSeek)
    }
    if (compactContentH > boundsH && showSeek) {
        showSeek = false
        compactContentH = compactContent(showArt, false)
    }
    if (compactContentH > boundsH) {
        // Even without mini art/seek the transport cluster can be too tall for the bounds:
        // step it down to the next smaller option that still fits the inner width.
        val smaller = COMPACT_TRANSPORT_LADDER
            .filter { it.play < transport.play && transportWidth(it) <= innerW }
            .sortedByDescending { it.play }
        for (candidate in smaller) {
            transport = candidate
            compactContentH = compactContent(showArt, showSeek)
            if (compactContentH <= boundsH) break
        }
    }
    return NowPlayingLayout(
        mode = NowPlayingMode.COMPACT,
        tier = NowPlayingTier.COMPACT,
        art = miniArt,
        titleSizeSp = titleSize,
        titleLineHeightSp = titleLine,
        titleLines = 1,
        artistSizeSp = artistSize,
        artistLineHeightSp = artistLine,
        eyebrow = false,
        seekBelow = false,
        transportPlay = transport.play,
        transportSecondary = transport.secondary,
        transportGap = transport.gap,
        outerH = outerH,
        outerV = outerV,
        artGap = COMPACT_MINI_GAP_DP,
        cardPadH = padH,
        cardPadV = padV,
        footerVisible = false,
        showSeek = showSeek,
        compactShowArt = showArt,
        errorExtra = errorCompact,
        endInset = endInset,
        innerW = innerW,
        innerH = innerH,
        nonArtHeight = compactContentH,
        requiredHeight = compactContentH,
    )
}
