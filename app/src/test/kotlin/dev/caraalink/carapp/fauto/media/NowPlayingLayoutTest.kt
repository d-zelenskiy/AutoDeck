package dev.caraalink.carapp.fauto.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingLayoutTest {
    private fun layout(
        w: Float,
        h: Float,
        endInset: Float = 0f,
        hasDuration: Boolean = true,
        hasArtist: Boolean = true,
        hasError: Boolean = false,
        hasErrorAction: Boolean = false,
        errorLines: Int = 1,
        hasHeaderAction: Boolean = false,
        fontScale: Float = 1f,
    ) = nowPlayingLayout(
        boundsW = w,
        boundsH = h,
        endInset = endInset,
        hasDuration = hasDuration,
        hasArtist = hasArtist,
        hasError = hasError,
        hasErrorAction = hasErrorAction,
        errorLines = errorLines,
        hasHeaderAction = hasHeaderAction,
        fontScale = fontScale,
    )

    /** Every mode must fit inside the bounds it was chosen for. */
    private fun assertFits(layout: NowPlayingLayout, w: Float, h: Float) {
        val label = "$w x $h ${layout.mode}/${layout.tier}"
        assertTrue("$label required=${layout.requiredHeight} > $h", layout.requiredHeight <= h + 0.01f)
        when (layout.mode) {
            NowPlayingMode.STACK_HERO -> {
                assertEquals("$label hero required", layout.art + layout.nonArtHeight, layout.requiredHeight, 0.01f)
                assertTrue("$label art ${layout.art} + nonArt ${layout.nonArtHeight} > $h", layout.art + layout.nonArtHeight <= h + 0.01f)
            }
            NowPlayingMode.SIDE_BY_SIDE -> {
                assertTrue("$label info ${layout.nonArtHeight} > innerH ${layout.innerH}", layout.nonArtHeight <= layout.innerH + 0.01f)
            }
            NowPlayingMode.COMPACT -> {
                assertEquals("$label compact required", layout.nonArtHeight, layout.requiredHeight, 0.01f)
            }
        }
    }

    @Test
    fun `split panes use height budgeted hero with fitted art and real component budgets`() {
        // Wide tier B: outer/gap/pad + 2 title lines + artist + seek + transport + safety = 326,
        // so art is the remaining height (501 - 326 = 175), not the old over-budget 179.
        val wide1 = layout(517f, 501f)
        assertEquals(NowPlayingMode.STACK_HERO, wide1.mode)
        assertEquals(NowPlayingTier.B, wide1.tier)
        assertEquals(175f, wide1.art, 0.01f)
        assertEquals(326f, wide1.nonArtHeight, 0.01f)
        assertEquals(84f, wide1.transportPlay, 0.01f)
        assertEquals(72f, wide1.transportSecondary, 0.01f)
        assertEquals(10f, wide1.transportGap, 0.01f)
        assertEquals(2, wide1.titleLines)
        assertEquals(28f, wide1.titleSizeSp, 0.01f)
        assertEquals(34f, wide1.titleLineHeightSp, 0.01f)
        assertFits(wide1, 517f, 501f)

        val wide2 = layout(468f, 514f)
        assertEquals(NowPlayingMode.STACK_HERO, wide2.mode)
        assertEquals(NowPlayingTier.B, wide2.tier)
        assertEquals(188f, wide2.art, 0.01f)
        assertFits(wide2, 468f, 514f)

        val wide3 = layout(436f, 516f)
        assertEquals(NowPlayingMode.STACK_HERO, wide3.mode)
        assertEquals(NowPlayingTier.B, wide3.tier)
        assertEquals(190f, wide3.art, 0.01f)
        assertFits(wide3, 436f, 516f)

        // Narrow tier B: real budget 306 -> art 516 - 306 = 210, narrow transport 76/64/10.
        val narrow = layout(305f, 516f)
        assertEquals(NowPlayingMode.STACK_HERO, narrow.mode)
        assertEquals(NowPlayingTier.B, narrow.tier)
        assertEquals(210f, narrow.art, 0.01f)
        assertEquals(306f, narrow.nonArtHeight, 0.01f)
        assertEquals(76f, narrow.transportPlay, 0.01f)
        assertEquals(64f, narrow.transportSecondary, 0.01f)
        assertEquals(10f, narrow.transportGap, 0.01f)
        assertEquals(24f, narrow.titleSizeSp, 0.01f)
        assertEquals(28f, narrow.titleLineHeightSp, 0.01f)
        assertEquals(18f, narrow.artistSizeSp, 0.01f)
        assertEquals(22f, narrow.artistLineHeightSp, 0.01f)
        assertEquals(2, narrow.titleLines)
        assertFits(narrow, 305f, 516f)
    }

    @Test
    fun `wide and fullscreen windows stay side by side with full info and footer`() {
        for ((w, h) in listOf(884f to 516f, 908f to 542f)) {
            val l = layout(w, h)
            assertEquals("$w x $h", NowPlayingMode.SIDE_BY_SIDE, l.mode)
            assertEquals(300f, l.art, 0.01f)
            assertTrue(l.fullInfo)
            assertTrue(l.footerVisible)
            assertTrue(l.eyebrow)
            assertTrue(l.seekBelow)
            assertEquals(96f, l.transportPlay, 0.01f)
            assertEquals(76f, l.transportSecondary, 0.01f)
            assertEquals(12f, l.transportGap, 0.01f)
            assertFits(l, w, h)
        }
    }

    @Test
    fun `side full info drops to compact info when an error card no longer fits`() {
        // Full info with a 3-line error + action needs ~494 dp > 452 dp available (516 - insets
        // and footer), so the layout must not keep the overflowing full-info variant.
        val l = layout(884f, 516f, hasError = true, hasErrorAction = true, errorLines = 3)
        assertEquals(NowPlayingMode.SIDE_BY_SIDE, l.mode)
        assertFalse(l.fullInfo)
        assertEquals(132f, l.errorExtra, 0.01f)
        assertFits(l, 884f, 516f)
    }

    @Test
    fun `portrait and tight widths pick hero tiers with fitted caps`() {
        // Portrait 411x700: tall but inner width < 420 -> tier B with 300 art cap, 2 lines.
        val portrait = layout(411f, 700f)
        assertEquals(NowPlayingMode.STACK_HERO, portrait.mode)
        assertEquals(NowPlayingTier.B, portrait.tier)
        assertEquals(300f, portrait.art, 0.01f)
        assertEquals(2, portrait.titleLines)
        assertFits(portrait, 411f, 700f)

        // Tier C wide: real budget 266 -> art 420 - 266 = 154 (old 170 overflowed by 8 dp).
        val cWide = layout(700f, 420f)
        assertEquals(NowPlayingMode.STACK_HERO, cWide.mode)
        assertEquals(NowPlayingTier.C, cWide.tier)
        assertEquals(154f, cWide.art, 0.01f)
        assertEquals(266f, cWide.nonArtHeight, 0.01f)
        assertEquals(1, cWide.titleLines)
        assertFits(cWide, 700f, 420f)

        val c640 = layout(640f, 420f)
        assertEquals(NowPlayingMode.STACK_HERO, c640.mode)
        assertEquals(NowPlayingTier.C, c640.tier)
        assertEquals(154f, c640.art, 0.01f)
        assertFits(c640, 640f, 420f)

        // Tier C narrow: real budget 258 -> art 420 - 258 = 162.
        val cNarrow = layout(300f, 420f)
        assertEquals(NowPlayingMode.STACK_HERO, cNarrow.mode)
        assertEquals(NowPlayingTier.C, cNarrow.tier)
        assertEquals(162f, cNarrow.art, 0.01f)
        assertEquals(258f, cNarrow.nonArtHeight, 0.01f)
        assertEquals(24f, cNarrow.titleSizeSp, 0.01f)
        assertEquals(18f, cNarrow.artistSizeSp, 0.01f)
        assertFits(cNarrow, 300f, 420f)
    }

    @Test
    fun `tier A tall layout uses eyebrow and times below`() {
        val a = layout(600f, 700f)
        assertEquals(NowPlayingMode.STACK_HERO, a.mode)
        assertEquals(NowPlayingTier.A, a.tier)
        assertTrue(a.eyebrow)
        assertTrue(a.seekBelow)
        assertEquals(96f, a.transportPlay, 0.01f)
        assertEquals(76f, a.transportSecondary, 0.01f)
        assertEquals(12f, a.transportGap, 0.01f)
        assertEquals(300f, a.art, 0.01f)
        assertFits(a, 600f, 700f)
    }

    @Test
    fun `compact is only for genuinely small bounds and hides art when title would collapse`() {
        // 305x390: inner width 265 -> mini art 74.2, still leaves 182 dp for the title.
        val c1 = layout(305f, 390f)
        assertEquals(NowPlayingMode.COMPACT, c1.mode)
        assertEquals(74.2f, c1.art, 0.01f)
        assertTrue(c1.compactShowArt)
        assertTrue(c1.showSeek)
        assertFits(c1, 305f, 390f)

        // 240x500: inner/header width 200 < 210 guard -> mini art hidden, full title width.
        val c2 = layout(240f, 500f)
        assertEquals(NowPlayingMode.COMPACT, c2.mode)
        assertEquals(56f, c2.art, 0.01f)
        assertFalse(c2.compactShowArt)
        assertFits(c2, 240f, 500f)

        // 200x300: tiny; no mini art, seek still fits.
        val tiny = layout(200f, 300f)
        assertEquals(NowPlayingMode.COMPACT, tiny.mode)
        assertFalse(tiny.compactShowArt)
        assertTrue(tiny.showSeek)
        assertFits(tiny, 200f, 300f)

        // With a 48 dp header button and a 90 dp end inset, the mini art shrinks to 58 dp so the
        // title column still keeps >= 96 dp; 1 dp more inset hides it entirely.
        val tightNoButton = layout(340f, 390f, endInset = 90f)
        assertEquals(NowPlayingMode.COMPACT, tightNoButton.mode)
        assertTrue(tightNoButton.compactShowArt)
        assertEquals(84f, tightNoButton.art, 0.01f)
        assertFits(tightNoButton, 340f, 390f)

        val tightWithButton = layout(340f, 390f, endInset = 90f, hasHeaderAction = true)
        assertEquals(NowPlayingMode.COMPACT, tightWithButton.mode)
        assertTrue(tightWithButton.compactShowArt)
        assertEquals(58f, tightWithButton.art, 0.01f)
        val textSpace = tightWithButton.innerW - 90f - tightWithButton.art - 8f - 48f
        assertTrue("title space $textSpace >= 96", textSpace >= 95.99f)
        assertFits(tightWithButton, 340f, 390f)

        val tooTight = layout(340f, 390f, endInset = 91f, hasHeaderAction = true)
        assertEquals(NowPlayingMode.COMPACT, tooTight.mode)
        assertFalse(tooTight.compactShowArt)
        assertFits(tooTight, 340f, 390f)
    }

    @Test
    fun `budget reacts to missing artist, duration and error card height`() {
        // 530 high keeps all variants below the 300 dp width cap so deltas stay visible.
        val base = layout(517f, 530f)
        assertEquals(204f, base.art, 0.01f)
        val noArtist = layout(517f, 530f, hasArtist = false)
        assertEquals(base.art + 28f, noArtist.art, 0.01f)
        val noDuration = layout(517f, 530f, hasDuration = false)
        assertEquals(base.art + 62f, noDuration.art, 0.01f) // 6 + 48 + 8 seek block
        val all = layout(517f, 530f, hasArtist = false, hasDuration = false)
        assertEquals(base.art + 28f + 62f, all.art, 0.01f)
        listOf(noArtist, noDuration, all).forEach { assertFits(it, 517f, 530f) }

        // Error reserve is realistic: >= 100 dp base, more with action/multiline, and every
        // variant still fits the 600 dp bounds (earlier 64 dp budget overflowed).
        val tall = layout(517f, 600f)
        assertEquals(274f, tall.art, 0.01f)
        val err = layout(517f, 600f, hasError = true)
        assertEquals(100f, err.errorExtra, 0.01f)
        assertEquals(tall.art - 100f, err.art, 0.01f)
        assertFits(err, 517f, 600f)

        val errAction = layout(517f, 600f, hasError = true, hasErrorAction = true)
        assertEquals(116f, errAction.errorExtra, 0.01f)
        // Wide tier B falls back to one title line when the action error would leave < 170 art.
        assertEquals(1, errAction.titleLines)
        assertEquals(192f, errAction.art, 0.01f)
        assertFits(errAction, 517f, 600f)

        val err3 = layout(517f, 600f, hasError = true, errorLines = 3)
        assertEquals(132f, err3.errorExtra, 0.01f)
        assertEquals(1, err3.titleLines)
        assertEquals(176f, err3.art, 0.01f)
        assertFits(err3, 517f, 600f)

        val err3Action = layout(517f, 600f, hasError = true, hasErrorAction = true, errorLines = 3)
        assertEquals(132f, err3Action.errorExtra, 0.01f)
        assertEquals(1, err3Action.titleLines)
        assertEquals(176f, err3Action.art, 0.01f)
        assertFits(err3Action, 517f, 600f)

        // Narrow tier B keeps its two title lines and subtracts the error budget directly.
        val narrowTall = layout(340f, 600f)
        assertEquals(294f, narrowTall.art, 0.01f)
        val narrowActionErr = layout(340f, 600f, hasError = true, hasErrorAction = true)
        assertEquals(116f, narrowActionErr.errorExtra, 0.01f)
        assertEquals(2, narrowActionErr.titleLines)
        assertEquals(narrowTall.art - 116f, narrowActionErr.art, 0.01f)
        assertFits(narrowActionErr, 340f, 600f)
        val narrow3Err = layout(340f, 600f, hasError = true, errorLines = 3)
        assertEquals(132f, narrow3Err.errorExtra, 0.01f)
        assertEquals(2, narrow3Err.titleLines)
        assertEquals(narrowTall.art - 132f, narrow3Err.art, 0.01f)
        assertFits(narrow3Err, 340f, 600f)

        // A header action only matters vertically when the title+artist block is shorter than 48 dp.
        val cNoArtist = layout(300f, 420f, hasArtist = false)
        val cNoArtistButton = layout(300f, 420f, hasArtist = false, hasHeaderAction = true)
        assertEquals(cNoArtist.art - 20f, cNoArtistButton.art, 0.01f)
        assertFits(cNoArtist, 300f, 420f)
        assertFits(cNoArtistButton, 300f, 420f)
    }

    @Test
    fun `error card helper reserves realistic heights for action and multiline messages`() {
        assertEquals(0f, errorBlockHeight(false), 0.01f)
        val base = errorBlockHeight(true)
        assertTrue("base $base >= 100", base >= 100f)
        val action = errorBlockHeight(true, hasAction = true)
        assertTrue("action $action > base $base", action > base)
        val threeLines = errorBlockHeight(true, lines = 3)
        assertTrue("3 lines $threeLines > base $base", threeLines > base)
        assertTrue(errorBlockHeight(true, lines = 3, fontScale = 1.5f) > threeLines)

        assertEquals(1, estimateErrorLines("Short"))
        assertEquals(3, estimateErrorLines("Очень длинное сообщение об ошибке, которое точно не влезет в одну строку"))
        assertTrue(estimateErrorLines("Сообщение средней длины", hasAction = true) >=
            estimateErrorLines("Сообщение средней длины", hasAction = false))
    }

    @Test
    fun `transport steps down when the card is narrower than the cluster`() {
        val plain = layout(305f, 516f)
        assertEquals(76f, plain.transportPlay, 0.01f)
        assertEquals(64f, plain.transportSecondary, 0.01f)
        assertEquals(10f, plain.transportGap, 0.01f)

        val l = layout(305f, 516f, endInset = 56f)
        assertEquals(NowPlayingMode.STACK_HERO, l.mode)
        val transportWidth = l.transportPlay + 2f * l.transportSecondary + 2f * l.transportGap
        assertTrue("transport fits innerW ${l.innerW}", transportWidth <= l.innerW + 0.01f)
        assertEquals(56f, l.transportPlay, 0.01f)
        assertEquals(48f, l.transportSecondary, 0.01f)
        assertEquals(4f, l.transportGap, 0.01f)
        assertFits(l, 305f, 516f)
    }

    @Test
    fun `compact error card drops mini art or seek before overflowing`() {
        val l = layout(305f, 390f, hasError = true, hasErrorAction = true, errorLines = 3)
        assertEquals(NowPlayingMode.COMPACT, l.mode)
        assertEquals(132f, l.errorExtra, 0.01f)
        assertFalse("mini art must be dropped when the error card needs room", l.compactShowArt)
        assertTrue(l.requiredHeight <= 390.01f)
        assertFits(l, 305f, 390f)

        // Very short bounds: after dropping art, the seek bar also has to go to fit the budget.
        val veryShort = layout(305f, 300f, hasError = true, hasErrorAction = true, errorLines = 3)
        assertEquals(NowPlayingMode.COMPACT, veryShort.mode)
        assertFalse(veryShort.compactShowArt)
        assertFalse(veryShort.showSeek)
        assertEquals(56f, veryShort.transportPlay, 0.01f)
        assertFits(veryShort, 305f, 300f)
    }
}
