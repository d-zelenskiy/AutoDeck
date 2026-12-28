package dev.caraalink.carapp.templates

import androidx.car.app.model.GridTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactLayoutTest {

    @Test
    fun `compact panel keeps the target formula when wide and leaves a usable map lane when narrow`() {
        assertEquals(304f, compactPanelWidth(945f), 0.01f)
        assertEquals(304f, compactPanelWidth(800f), 0.01f)
        assertEquals(304f, compactPanelWidth(1280f), 0.01f)

        for (width in listOf(280f, 250f, 200f, 160f)) {
            val panel = compactPanelWidth(width)
            val lane = compactLaneWidth(width)
            assertTrue("panel fits ($width)", panel <= width)
            assertTrue("lane at least one action ($width)", lane >= COMPACT_LANE_MIN_DP - 0.01f)
            assertEquals(width, panel + COMPACT_LANE_GAP_DP + lane, 0.01f)
        }
    }

    @Test
    fun `strip rows wrap by actual action widths`() {
        assertEquals(0, compactStripRows(emptyList(), 300f, 6f))
        assertEquals(1, compactStripRows(listOf(144f, 144f), 300f, 6f))
        assertEquals(2, compactStripRows(listOf(144f, 144f, 144f), 300f, 6f))
        assertEquals(3, compactStripRows(listOf(48f, 48f, 48f, 48f, 48f), 150f, 6f))
        // A single pill never exceeds the lane: it takes its own row instead of overflowing.
        assertEquals(1, compactStripRows(listOf(144f), 100f, 6f))
    }

    @Test
    fun `map strip collision plan keeps map actions and trims only overflowing top actions`() {
        val map = listOf(48f, 48f)
        val top = listOf(144f, 144f, 144f)

        val roomy = compactMapStripPlan(top, map, laneWidthDp = 300f, laneHeightDp = 150f, gapDp = 6f)
        assertEquals(2, roomy.topVisibleCount)

        val tight = compactMapStripPlan(top, map, laneWidthDp = 300f, laneHeightDp = 100f, gapDp = 6f)
        assertEquals(0, tight.topVisibleCount)

        val noMap = compactMapStripPlan(top, emptyList(), laneWidthDp = 300f, laneHeightDp = 200f, gapDp = 6f)
        assertEquals(3, noMap.topVisibleCount)
    }

    @Test
    fun `compact grid columns fit the panel width and keep at least one column`() {
        // 235 dp panel minus 8 dp padding each side gives ~105 dp cells at 2 columns.
        assertEquals(2, compactGridColumns(219f, GridTemplate.ITEM_SIZE_MEDIUM, 8f))
        assertEquals(1, compactGridColumns(164f, GridTemplate.ITEM_SIZE_MEDIUM, 8f))
        assertEquals(2, compactGridColumns(288f, GridTemplate.ITEM_SIZE_LARGE, 8f))
        assertEquals(2, compactGridColumns(219f, 3, 8f))
        assertEquals(3, compactGridColumns(288f, GridTemplate.ITEM_SIZE_SMALL, 8f))
        assertEquals(1, compactGridColumns(40f, GridTemplate.ITEM_SIZE_SMALL, 8f))
    }
}
