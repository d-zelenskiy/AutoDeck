package dev.caraalink.carapp.fauto.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerActionsTest {
    private fun action(id: String, label: String = "", icon: IconRef? = null) =
        CustomAction(id, label, icon) {}

    private val icon = IconRef(null, 1)

    private fun chipsOf(vararg specs: Triple<String, String, Boolean>): List<PlayerActions.Chip> =
        specs.map { (id, label, hasIcon) ->
            PlayerActions.chip(action(id, label, if (hasIcon) icon else null)) ?: error("hidden $id")
        }

    private fun usedWidth(chips: List<PlayerActions.Chip>, gap: Float = PlayerActions.CHIP_GAP_DP): Float {
        if (chips.isEmpty()) return 0f
        return chips.sumOf { PlayerActions.estimateWidthDp(it).toDouble() }.toFloat() + gap * (chips.size - 1)
    }

    @Test
    fun `classifies actions into pills circles and hidden`() {
        val wave = PlayerActions.chip(action("my_wave", "Wave"))!!
        assertEquals(PlayerActions.Style.PILL, wave.style)
        assertTrue(wave.sparkle)
        assertEquals("Wave", wave.label)

        val iconLabel = PlayerActions.chip(action("like", "Кнопка like", icon))!!
        assertEquals(PlayerActions.Style.PILL, iconLabel.style)
        assertEquals("like", iconLabel.label)
        assertTrue(iconLabel.hasIcon)

        val iconOnly = PlayerActions.chip(action("like", "", icon))!!
        assertEquals(PlayerActions.Style.CIRCLE, iconOnly.style)
        assertEquals("like", iconOnly.contentDescription)

        val textOnly = PlayerActions.chip(action("dislike", "Кнопка Дизлайка"))!!
        assertEquals(PlayerActions.Style.PILL, textOnly.style)
        assertEquals("Дизлайка", textOnly.label)

        assertNull(PlayerActions.chip(action("empty", "  ")))
    }

    @Test
    fun `splits first half to start and second half to end`() {
        val chips = listOf(
            PlayerActions.chip(action("a", "A")),
            PlayerActions.chip(action("b", "B")),
            PlayerActions.chip(action("c", "C")),
        ).filterNotNull()
        val (start, end) = PlayerActions.split(chips)
        assertEquals(listOf("a", "b"), start.map { it.action.id })
        assertEquals(listOf("c"), end.map { it.action.id })

        val two = PlayerActions.split(chips.take(2))
        assertEquals(1, two.first.size)
        assertEquals(1, two.second.size)
        assertEquals(1, PlayerActions.split(chips.take(1)).first.size)
        assertEquals(0, PlayerActions.split(chips.take(1)).second.size)
    }

    @Test
    fun `width estimates use full touch containers and realistic Cyrillic text`() {
        // Circle touch container is 76 dp, not the 64 dp visual diameter.
        val circle = PlayerActions.Chip(action("i", "", icon), "", PlayerActions.Style.CIRCLE)
        assertEquals(76f, PlayerActions.estimateWidthDp(circle), 0.001f)
        // Icon pill: 32 padding + 28 icon + 8 gap + text.
        assertEquals(120f, PlayerActions.pillVisualWidthDp(true, 52f), 0.001f)
        assertEquals(120f, PlayerActions.estimateWidthDp(PlayerActions.chip(action("like", "like", icon))!!), 0.001f)
        assertEquals(172f, PlayerActions.estimateWidthDp(PlayerActions.chip(action("dislike", "Дизлайка", icon))!!), 0.001f)
        // Text-only pill has no icon reservation but still keeps a 76 dp touch target when short.
        assertEquals(45f, PlayerActions.pillVisualWidthDp(false, 13f), 0.001f)
        assertEquals(76f, PlayerActions.estimateWidthDp(PlayerActions.chip(action("a", "A"))!!), 0.001f)
        assertEquals(220f, PlayerActions.pillVisualWidthDp(100, hasIcon = true), 0.001f)
    }

    @Test
    fun `layout keeps preferred pills when they fit`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "dislike", true),
        )
        val layout = PlayerActions.layout(chips, maxWidthDp = 1000f, playSizeDp = 96f)
        assertEquals(listOf("like"), layout.startVisible.map { it.action.id })
        assertEquals(listOf("dislike"), layout.endVisible.map { it.action.id })
        assertTrue(layout.startVisible.all { it.style == PlayerActions.Style.PILL })
        assertTrue(layout.endVisible.all { it.style == PlayerActions.Style.PILL })
        assertTrue(layout.overflow.isEmpty())
        assertFalse(layout.moreOnStart || layout.moreOnEnd)
    }

    @Test
    fun `layout converts an icon pill to a circle before overflowing`() {
        val chips = chipsOf(Triple("like", "like", true))
        val layout = PlayerActions.layout(chips, maxWidthDp = 473f, playSizeDp = 96f)
        assertEquals(PlayerActions.Style.CIRCLE, layout.startVisible.single().style)
        assertTrue(layout.endVisible.isEmpty())
        assertTrue(layout.overflow.isEmpty())
        assertFalse(layout.moreOnStart || layout.moreOnEnd)
    }

    @Test
    fun `zoom regression narrow right column keeps full-size items and all actions reachable`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        val transport = PlayerActions.transportWidthDp(96f)
        val budget = PlayerActions.sideBudgetDp(473f, transport)
        assertEquals(88.5f, budget, 0.001f)

        val layout = PlayerActions.layout(chips, maxWidthDp = 473f, playSizeDp = 96f)
        // Like fits as a full 76 dp circle on the left; More goes right; dislike/wave in overflow.
        assertTrue(layout.moreOnEnd)
        assertFalse(layout.moreOnStart)
        assertEquals(listOf("like"), layout.startVisible.map { it.action.id })
        assertEquals(PlayerActions.Style.CIRCLE, layout.startVisible.single().style)
        assertTrue(layout.endVisible.isEmpty())
        assertEquals(setOf("dislike", "volna"), layout.overflow.map { it.action.id }.toSet())

        // Every visible child fits within its side budget and is at least a 76 dp touch target.
        assertEquals(76f, usedWidth(layout.startVisible), 0.001f)
        assertTrue(usedWidth(layout.startVisible) <= budget)
        assertTrue(PlayerActions.OVERFLOW_BUTTON_DP <= budget)
        assertTrue(layout.startVisible.all { PlayerActions.estimateWidthDp(it) >= PlayerActions.TOUCH_CIRCLE_DP })
        // No action is dropped or duplicated across visible + overflow.
        val all = layout.startVisible + layout.endVisible + layout.overflow
        assertEquals(3, all.size)
        assertEquals(setOf("like", "dislike", "volna"), all.map { it.action.id }.toSet())
    }

    @Test
    fun `overflow and queue do not compete on the same tight end side`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        val layout = PlayerActions.layout(
            chips,
            maxWidthDp = 473f,
            playSizeDp = 96f,
            hasQueue = true,
            queueWidthDp = PlayerActions.TOUCH_CIRCLE_DP,
        )
        // End side can only hold the queue circle, so More moves to start; all 3 actions overflow.
        assertTrue(layout.moreOnStart)
        assertFalse(layout.moreOnEnd)
        assertTrue(layout.startVisible.isEmpty())
        assertTrue(layout.endVisible.isEmpty())
        assertEquals(3, layout.overflow.size)
        assertEquals(setOf("like", "dislike", "volna"), layout.overflow.map { it.action.id }.toSet())
    }

    @Test
    fun `queue plus overflow chooses side with more visible actions`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        val queue = PlayerActions.TOUCH_CIRCLE_DP
        val layout = PlayerActions.layout(
            chips,
            maxWidthDp = 700f,
            playSizeDp = 96f,
            hasQueue = true,
            queueWidthDp = queue,
        )
        val budget = PlayerActions.sideBudgetDp(700f, PlayerActions.transportWidthDp(96f))
        // Start: like circle 76 + More 76 + gap 8 = 160 <= 202; End: volna circle 76 + Queue 76 + gap 8 = 160.
        assertTrue(layout.moreOnStart)
        assertFalse(layout.moreOnEnd)
        assertEquals(listOf("like"), layout.startVisible.map { it.action.id })
        assertEquals(listOf("volna"), layout.endVisible.map { it.action.id })
        assertEquals(listOf("dislike"), layout.overflow.map { it.action.id })
        assertTrue(usedWidth(layout.startVisible) + PlayerActions.CHIP_GAP_DP + PlayerActions.OVERFLOW_BUTTON_DP <= budget + 0.001f)
        assertTrue(usedWidth(layout.endVisible) + PlayerActions.CHIP_GAP_DP + queue <= budget + 0.001f)
        val all = layout.startVisible + layout.endVisible + layout.overflow
        assertEquals(3, all.size)
    }

    @Test
    fun `single action fits on start while queue occupies the end`() {
        val chips = chipsOf(Triple("like", "like", true))
        val layout = PlayerActions.layout(
            chips,
            maxWidthDp = 473f,
            playSizeDp = 96f,
            hasQueue = true,
            queueWidthDp = PlayerActions.TOUCH_CIRCLE_DP,
        )
        assertEquals(listOf("like"), layout.startVisible.map { it.action.id })
        assertTrue(layout.overflow.isEmpty())
        assertFalse(layout.moreOnStart || layout.moreOnEnd)
    }

    @Test
    fun `narrow 68dp budget keeps full-size More reachable without clamping`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        // Compact transport (260 dp) in a 420 dp column: 80 dp side boxes, 68 dp after the margin.
        val maxWidth = 420f
        val play = 84f
        val transport = PlayerActions.transportWidthDp(play)
        assertEquals(68f, PlayerActions.sideBudgetDp(maxWidth, transport), 0.001f)
        val sideBox = PlayerActions.sideBoxDp(maxWidth, transport)
        assertEquals(80f, sideBox, 0.001f)
        assertTrue(sideBox >= PlayerActions.OVERFLOW_BUTTON_DP)

        val layout = PlayerActions.layout(chips, maxWidthDp = maxWidth, playSizeDp = play)
        assertFalse(layout.stacked)
        assertTrue(layout.moreOnStart || layout.moreOnEnd)
        assertTrue(layout.startVisible.isEmpty())
        assertTrue(layout.endVisible.isEmpty())
        assertEquals(setOf("like", "dislike", "volna"), layout.overflow.map { it.action.id }.toSet())
        // The More button is a full 76 dp touch target; the side box has room for it (no 0..68 clamp).
        assertTrue(PlayerActions.OVERFLOW_BUTTON_DP <= sideBox)
    }

    @Test
    fun `extremely narrow column stacks transport and More instead of shrinking controls`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        val maxWidth = 290f
        val play = 96f
        val sideBox = PlayerActions.sideBoxDp(maxWidth, PlayerActions.transportWidthDp(play))
        assertTrue(sideBox < PlayerActions.TOUCH_CIRCLE_DP)

        val layout = PlayerActions.layout(chips, maxWidthDp = maxWidth, playSizeDp = play)
        assertTrue(layout.stacked)
        assertTrue(layout.startVisible.isEmpty())
        assertTrue(layout.endVisible.isEmpty())
        assertFalse(layout.moreOnStart)
        assertFalse(layout.moreOnEnd)
        assertEquals(setOf("like", "dislike", "volna"), layout.overflow.map { it.action.id }.toSet())
    }

    @Test
    fun `layout never places a control larger than its side box`() {
        val chips = chipsOf(
            Triple("like", "like", true),
            Triple("dislike", "Дизлайка", true),
            Triple("volna", "Волна", true),
        )
        for (play in listOf(84f, 96f)) {
            val transport = PlayerActions.transportWidthDp(play)
            for (width in listOf(290f, 350f, 420f, 440f, 473f, 600f, 900f)) {
                val sideBox = PlayerActions.sideBoxDp(width, transport)
                val layout = PlayerActions.layout(chips, maxWidthDp = width, playSizeDp = play)
                val all = layout.startVisible + layout.endVisible + layout.overflow
                assertEquals(3, all.size)
                if (layout.stacked) {
                    assertTrue(sideBox < PlayerActions.TOUCH_CIRCLE_DP)
                    assertTrue(layout.startVisible.isEmpty() && layout.endVisible.isEmpty())
                } else {
                    assertTrue(sideBox >= PlayerActions.TOUCH_CIRCLE_DP)
                    val worstVisible = usedWidth(layout.startVisible).coerceAtLeast(usedWidth(layout.endVisible))
                    if (worstVisible > 0f) assertTrue(worstVisible <= sideBox + 0.001f)
                    val moreRequested = layout.moreOnStart || layout.moreOnEnd
                    if (layout.hasOverflow) assertTrue(moreRequested)
                    if (moreRequested) assertTrue(PlayerActions.OVERFLOW_BUTTON_DP <= sideBox)
                }
                assertTrue(layout.startVisible.all { PlayerActions.estimateWidthDp(it) >= PlayerActions.TOUCH_CIRCLE_DP || it.style == PlayerActions.Style.PILL })
            }
        }
    }

    @Test
    fun `transport and side budget formulas match the layout`() {
        assertEquals(272f, PlayerActions.transportWidthDp(96f))
        assertEquals(260f, PlayerActions.transportWidthDp(84f))
        assertEquals((900f - 272f) / 2f - 12f, PlayerActions.sideBudgetDp(900f, 272f), 0.001f)
        assertEquals(0f, PlayerActions.sideBudgetDp(100f, 272f), 0.001f)
    }
}
