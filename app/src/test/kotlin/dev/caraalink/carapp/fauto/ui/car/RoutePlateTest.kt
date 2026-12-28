package dev.caraalink.carapp.fauto.ui.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class RoutePlateTest {
    private val format = object : RoutePlateFormat {
        override val onRoute = "On route"
        override val mapsLabel = "Maps"
        override fun distance(displayDistance: Double, displayUnit: Int): String =
            if (displayDistance < 1.0) "0 m" else "${displayDistance.roundToInt()} m"
        override fun duration(seconds: Long): String? = if (seconds < 0) null else "${seconds / 60} min"
        override fun arrival(epochMillis: Long): String? = if (epochMillis > 0) "Arrival $epochMillis" else null
    }

    private fun phone(
        primary: String = "200 m",
        secondary: String = "",
        detail: String = "Arrive 10:30",
        instruction: String = "Turn left",
    ) = RoutePhoneInput(
        packageName = "com.google.android.apps.maps",
        primary = primary,
        secondary = secondary,
        detail = detail,
        instruction = instruction,
        arrow = null,
    )

    private fun step(
        cue: String = "Turn right",
        road: String = "Main St",
        distance: RouteDistanceInput? = RouteDistanceInput(300.0, 1),
    ) = RouteStepInput(
        cue = cue,
        road = road,
        maneuverType = 5,
        remainingDistance = distance,
    )

    @Test
    fun `phone guidance only maps primary secondary detail and package`() {
        val plate = routePlate(RoutePlateInput(phone = phone()), format)!!
        assertEquals(RoutePlateKind.PHONE_GUIDANCE, plate.kind)
        assertEquals("200 m", plate.primary)
        assertEquals("Turn left", plate.secondary)
        assertEquals("Arrive 10:30", plate.trailing)
        assertEquals("com.google.android.apps.maps", plate.packageName)
        assertEquals("Turn left", plate.secondaryFor(wide = true))
        assertEquals("Turn left", plate.secondaryFor(wide = false))
    }

    @Test
    fun `phone guidance blank secondary falls back to instruction or standard detail`() {
        val instructionFallback = routePlate(
            RoutePlateInput(phone = phone(secondary = "", instruction = "Continue straight")),
            format,
        )!!
        assertEquals("Continue straight", instructionFallback.secondary)

        val detailOnly = routePlate(
            RoutePlateInput(phone = phone(primary = "500 m", secondary = "", detail = "Keep right · 5 min", instruction = "500 m")),
            format,
        )!!
        assertEquals("", detailOnly.secondary)
        assertEquals("Keep right · 5 min", detailOnly.trailing)
        // Wide shows trailing separately; standard reuses detail instead of leaving a blank line.
        assertEquals("", detailOnly.secondaryFor(wide = true))
        assertEquals("Keep right · 5 min", detailOnly.secondaryFor(wide = false))
    }

    @Test
    fun `hosted trip step wins over phone guidance`() {
        val trip = RouteTripInput(
            steps = listOf(step(cue = "Turn right", road = "Main St", distance = RouteDistanceInput(300.0, 1))),
            currentRoad = "Current Rd",
            destinations = listOf("Home"),
            destinationArrivalMs = 1_700_000_000_000,
            destinationRemainingTimeSeconds = 600,
            packageName = "com.nav.hosted",
        )
        val plate = routePlate(RoutePlateInput(trip = trip, phone = phone(), navAppLabel = "Maps"), format)!!
        assertEquals(RoutePlateKind.HOSTED_STEP, plate.kind)
        assertEquals("300 m", plate.primary)
        assertEquals("Turn right", plate.secondary)
        assertEquals("Arrival 1700000000000", plate.trailing)
        assertEquals("com.nav.hosted", plate.packageName)
        assertEquals(5, plate.maneuverType)
    }

    @Test
    fun `hosted step without distance uses cue road or current road and never fake zero`() {
        val zeroDistance = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "Turn left", road = "", distance = RouteDistanceInput(0.0, 1))),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        assertEquals("Turn left", zeroDistance.primary)
        assertEquals("", zeroDistance.secondary)

        val roundedZero = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "Turn left", road = "", distance = RouteDistanceInput(0.4, 1))),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        assertEquals("Turn left", roundedZero.primary)

        val roadFallback = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "", road = "Main St", distance = null)),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        assertEquals("Main St", roadFallback.primary)

        val currentRoadFallback = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "", road = "", distance = null)),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        assertEquals("Current Rd", currentRoadFallback.primary)

        val onRoute = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "", road = "", distance = null)),
                    currentRoad = "",
                ),
            ),
            format,
        )!!
        assertEquals("On route", onRoute.primary)
        assertEquals("", onRoute.secondary)
    }

    @Test
    fun `hosted step skips secondary identical to distance and uses current road fallback`() {
        val plate = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "300 m", road = "", distance = RouteDistanceInput(300.0, 1))),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        // Cue is the first non-blank; it equals the distance primary, so it is skipped as secondary.
        assertEquals("300 m", plate.primary)
        assertEquals("", plate.secondary)

        val viaCurrent = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    steps = listOf(step(cue = "", road = "", distance = RouteDistanceInput(300.0, 1))),
                    currentRoad = "Current Rd",
                ),
            ),
            format,
        )!!
        assertEquals("300 m", viaCurrent.primary)
        assertEquals("Current Rd", viaCurrent.secondary)
    }

    @Test
    fun `trip without steps maps to on route with destination and eta fallbacks`() {
        val withDestination = routePlate(
            RoutePlateInput(
                trip = RouteTripInput(
                    destinations = listOf("Office"),
                    destinationArrivalMs = 1_700_000_000_000,
                ),
                navAppLabel = "Google Maps",
            ),
            format,
        )!!
        assertEquals(RoutePlateKind.ON_ROUTE, withDestination.kind)
        assertEquals("On route", withDestination.primary)
        assertEquals("Office", withDestination.secondary)
        assertEquals("Arrival 1700000000000", withDestination.trailing)

        val navAppLabel = routePlate(
            RoutePlateInput(trip = RouteTripInput(), navAppLabel = "Google Maps"),
            format,
        )!!
        assertEquals("Google Maps", navAppLabel.secondary)

        val mapsFallback = routePlate(RoutePlateInput(trip = RouteTripInput()), format)!!
        assertEquals("Maps", mapsFallback.secondary)

        val durationFallback = routePlate(
            RoutePlateInput(trip = RouteTripInput(destinationRemainingTimeSeconds = 600)),
            format,
        )!!
        assertEquals("10 min", durationFallback.trailing)

        val distanceFallback = routePlate(
            RoutePlateInput(trip = RouteTripInput(destinationDistance = RouteDistanceInput(1200.0, 1))),
            format,
        )!!
        assertEquals("1200 m", distanceFallback.trailing)

        val noTrailing = routePlate(
            RoutePlateInput(trip = RouteTripInput(destinationDistance = RouteDistanceInput(0.0, 1))),
            format,
        )!!
        assertEquals("", noTrailing.trailing)
    }

    @Test
    fun `phone guidance wins over trip without steps but no route gives null`() {
        val input = RoutePlateInput(trip = RouteTripInput(), phone = phone())
        val plate = routePlate(input, format)!!
        assertEquals(RoutePlateKind.PHONE_GUIDANCE, plate.kind)

        assertNull(routePlate(RoutePlateInput(), format))
    }

    @Test
    fun `adaptive width plan thresholds and font scale override`() {
        val compact = barSlotPlan(400f, 1f, hasGuidance = false, hasWeather = true)
        assertEquals(BarSlotTier.COMPACT, compact.tier)
        assertFalse(compact.showCondition)
        assertTrue(compact.showWeather)
        assertFalse(compact.showIdle)
        assertFalse(compact.showSecondary)
        assertFalse(compact.showTrailing)
        assertEquals(44, compact.badgeSizeDp)

        val standard = barSlotPlan(600f, 1f, hasGuidance = true, hasWeather = true)
        assertEquals(BarSlotTier.STANDARD, standard.tier)
        assertFalse(standard.showCondition)
        assertTrue(standard.showIdle)
        assertTrue(standard.showSecondary)
        assertFalse(standard.showTrailing)
        assertEquals(48, standard.badgeSizeDp)

        val standardCondition = barSlotPlan(640f, 1f, hasGuidance = true, hasWeather = true)
        assertTrue(standardCondition.showCondition)

        val wide = barSlotPlan(720f, 1f, hasGuidance = true, hasWeather = true)
        assertEquals(BarSlotTier.WIDE, wide.tier)
        assertTrue(wide.showCondition)
        assertTrue(wide.showTrailing)
        assertTrue(wide.showSecondary)
        assertEquals(48, wide.badgeSizeDp)

        val forcedCompact = barSlotPlan(900f, 1.3f, hasGuidance = true, hasWeather = true)
        assertEquals(BarSlotTier.COMPACT, forcedCompact.tier)
        assertFalse(forcedCompact.showCondition)
        assertFalse(forcedCompact.showIdle)
        assertFalse(forcedCompact.showSecondary)
        assertFalse(forcedCompact.showTrailing)
        assertEquals(44, forcedCompact.badgeSizeDp)
    }

    @Test
    fun `weather hides below 330 with guidance and stays without it`() {
        val tightGuidance = barSlotPlan(320f, 1f, hasGuidance = true, hasWeather = true)
        assertFalse(tightGuidance.showWeather)
        assertFalse(tightGuidance.showIdle)

        val justEnough = barSlotPlan(330f, 1f, hasGuidance = true, hasWeather = true)
        assertTrue(justEnough.showWeather)

        val alone = barSlotPlan(320f, 1f, hasGuidance = false, hasWeather = true)
        assertTrue(alone.showWeather)

        val noWeather = barSlotPlan(900f, 1f, hasGuidance = true, hasWeather = false)
        assertFalse(noWeather.showWeather)
    }
}
