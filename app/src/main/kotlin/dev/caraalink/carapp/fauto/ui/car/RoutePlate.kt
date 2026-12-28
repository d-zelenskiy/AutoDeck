package dev.caraalink.carapp.fauto.ui.car

import android.graphics.Bitmap
import androidx.car.app.model.CarIcon
import androidx.car.app.navigation.model.Maneuver
import dev.caraalink.carapp.templates.plain

/** What the active route plate is describing. */
internal enum class RoutePlateKind { HOSTED_STEP, PHONE_GUIDANCE, ON_ROUTE }

/** Everything the compact bar nav plate shows, already resolved from the best active source. */
internal data class RoutePlate(
    val kind: RoutePlateKind,
    val primary: String,
    val secondary: String = "",
    val trailing: String = "",
    val maneuverIcon: CarIcon? = null,
    val maneuverType: Int = Maneuver.TYPE_UNKNOWN,
    val phoneArrow: Bitmap? = null,
    val packageName: String? = null,
) {
    /**
     * Standard width has no trailing metadata column, so phone guidance whose second line was
     * empty may reuse the detail line there instead of wasting the line. Wide shows trailing
     * separately and never duplicates it; hosted/on-route plates don't borrow the ETA.
     */
    fun secondaryFor(wide: Boolean): String =
        if (wide) secondary
        else if (kind == RoutePlateKind.PHONE_GUIDANCE && secondary.isBlank()) trailing
        else secondary
}

internal data class RouteDistanceInput(val displayDistance: Double, val displayUnit: Int)

internal data class RouteStepInput(
    val cue: String = "",
    val road: String = "",
    val maneuverType: Int = Maneuver.TYPE_UNKNOWN,
    val maneuverIcon: CarIcon? = null,
    val remainingDistance: RouteDistanceInput? = null,
)

internal data class RouteTripInput(
    val steps: List<RouteStepInput> = emptyList(),
    val currentRoad: String = "",
    val destinations: List<String> = emptyList(),
    val destinationArrivalMs: Long? = null,
    val destinationRemainingTimeSeconds: Long? = null,
    val destinationDistance: RouteDistanceInput? = null,
    val packageName: String? = null,
)

internal data class RoutePhoneInput(
    val packageName: String = "",
    val primary: String = "",
    val secondary: String = "",
    val detail: String = "",
    val instruction: String = "",
    val arrow: Bitmap? = null,
)

/** Plain input for the pure mapping; the adapter below extracts it from [CarUiState]. */
internal data class RoutePlateInput(
    val trip: RouteTripInput? = null,
    val phone: RoutePhoneInput? = null,
    val navAppLabel: String? = null,
)

internal interface RoutePlateFormat {
    val onRoute: String
    val mapsLabel: String
    fun distance(displayDistance: Double, displayUnit: Int): String?
    fun duration(seconds: Long): String?
    /** Already wrapped with the localized "Arrival %s" label; null when unknown. */
    fun arrival(epochMillis: Long): String?
}

/** Pure route-plate precedence/field selection: hosted step > phone guidance > hosted on-route. */
internal fun routePlate(input: RoutePlateInput, format: RoutePlateFormat): RoutePlate? {
    val trip = input.trip
    val step = trip?.steps?.firstOrNull()
    if (trip != null && step != null) {
        val roadText = firstNonBlank(step.cue, step.road, trip.currentRoad)
        val distance = distanceText(step.remainingDistance, format)
        val primary = distance ?: roadText.ifBlank { format.onRoute }
        val secondary = if (distance != null && roadText.isNotBlank() && roadText != primary) roadText else ""
        return RoutePlate(
            kind = RoutePlateKind.HOSTED_STEP,
            primary = primary,
            secondary = secondary,
            trailing = destinationTrailing(trip, format),
            maneuverIcon = step.maneuverIcon,
            maneuverType = step.maneuverType,
            packageName = trip.packageName,
        )
    }
    val phone = input.phone
    if (phone != null) {
        val primary = phone.primary.trim()
        val instruction = phone.instruction.trim()
        val secondary = phone.secondary.trim().ifBlank {
            if (instruction.isNotBlank() && instruction != primary) instruction else ""
        }
        return RoutePlate(
            kind = RoutePlateKind.PHONE_GUIDANCE,
            primary = primary,
            secondary = secondary,
            trailing = phone.detail.trim(),
            phoneArrow = phone.arrow,
            packageName = phone.packageName,
        )
    }
    if (trip != null) {
        val destination = trip.destinations.firstOrNull().orEmpty().trim()
        val secondary = destination.ifBlank {
            input.navAppLabel?.trim().orEmpty().ifBlank { format.mapsLabel }
        }
        return RoutePlate(
            kind = RoutePlateKind.ON_ROUTE,
            primary = format.onRoute,
            secondary = secondary,
            trailing = destinationTrailing(trip, format),
            packageName = trip.packageName,
        )
    }
    return null
}

/** Adapter from the live car UI state to the pure route-plate input. */
internal fun routePlate(ui: CarUiState, format: RoutePlateFormat): RoutePlate? {
    val trip = ui.trip?.let { t ->
        val estimates = t.stepTravelEstimates.orEmpty()
        RouteTripInput(
            steps = t.steps.orEmpty().mapIndexed { index, step ->
                val distance = estimates.getOrNull(index)?.remainingDistance
                RouteStepInput(
                    cue = step.cue.plain(),
                    road = step.road.plain(),
                    maneuverType = step.maneuver?.type ?: Maneuver.TYPE_UNKNOWN,
                    maneuverIcon = step.maneuver?.icon,
                    remainingDistance = distance?.let { RouteDistanceInput(it.displayDistance, it.displayUnit) },
                )
            },
            currentRoad = t.currentRoad.plain(),
            destinations = t.destinations.orEmpty().map { it?.name?.plain().orEmpty() },
            destinationArrivalMs = t.destinationTravelEstimates.orEmpty().firstOrNull()
                ?.arrivalTimeAtDestination?.timeSinceEpochMillis,
            destinationRemainingTimeSeconds = t.destinationTravelEstimates.orEmpty().firstOrNull()
                ?.remainingTimeSeconds,
            destinationDistance = t.destinationTravelEstimates.orEmpty().firstOrNull()
                ?.remainingDistance?.let { RouteDistanceInput(it.displayDistance, it.displayUnit) },
            packageName = ui.tripPackage,
        )
    }
    val phone = ui.phoneGuidance?.let { p ->
        RoutePhoneInput(
            packageName = p.packageName,
            primary = p.primary,
            secondary = p.secondary,
            detail = p.detail,
            instruction = p.instruction,
            arrow = p.arrow,
        )
    }
    return routePlate(
        RoutePlateInput(trip = trip, phone = phone, navAppLabel = ui.navApp()?.label),
        format,
    )
}

private fun firstNonBlank(vararg values: String): String =
    values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

private fun distanceText(distance: RouteDistanceInput?, format: RoutePlateFormat): String? {
    if (distance == null) return null
    val value = distance.displayDistance
    if (!value.isFinite() || value <= 0.0) return null
    val text = format.distance(value, distance.displayUnit)?.trim().orEmpty()
    if (text.isEmpty()) return null
    // Some apps report 0 or a sub-unit distance that rounds to "0 m"/"0.0 km": never show a fake 0.
    val numeric = text.substringBefore(' ').replace(',', '.').toDoubleOrNull()
    if (numeric != null && numeric <= 0.0) return null
    return text
}

private fun destinationTrailing(trip: RouteTripInput, format: RoutePlateFormat): String {
    trip.destinationArrivalMs?.let { format.arrival(it)?.trim().orEmpty() }
        ?.takeIf { it.isNotBlank() }?.let { return it }
    trip.destinationRemainingTimeSeconds
        ?.takeIf { it >= 0L }
        ?.let { format.duration(it)?.trim().orEmpty() }
        ?.takeIf { it.isNotBlank() }?.let { return it }
    return distanceText(trip.destinationDistance, format).orEmpty()
}

// ---------------------------------------------------------------- responsive bar slot

internal enum class BarSlotTier { COMPACT, STANDARD, WIDE }

internal data class BarSlotPlan(
    val tier: BarSlotTier,
    val showCondition: Boolean,
    val showWeather: Boolean,
    val showIdle: Boolean,
    val showSecondary: Boolean,
    val showTrailing: Boolean,
    val badgeSizeDp: Int,
)

internal const val BAR_SLOT_COMPACT_MAX_DP = 420f
internal const val BAR_SLOT_WIDE_MIN_DP = 720f
internal const val BAR_SLOT_CONDITION_MIN_DP = 640f
internal const val BAR_SLOT_WEATHER_HIDE_WITH_GUIDANCE_DP = 330f
internal const val BAR_SLOT_MAX_FONT_SCALE = 1.25f

/**
 * Responsive plan for the free slot in the bottom bar when a media app is open.
 * Compact (<420 dp or font scale >1.25) is single-line with a 44 dp badge and no idle plate;
 * standard 420..719 keeps two lines; wide ≥720 adds the weather condition and trailing ETA.
 */
internal fun barSlotPlan(slotWidthDp: Float, fontScale: Float, hasGuidance: Boolean, hasWeather: Boolean): BarSlotPlan {
    val compact = fontScale > BAR_SLOT_MAX_FONT_SCALE || slotWidthDp < BAR_SLOT_COMPACT_MAX_DP
    val tier = when {
        compact -> BarSlotTier.COMPACT
        slotWidthDp >= BAR_SLOT_WIDE_MIN_DP -> BarSlotTier.WIDE
        else -> BarSlotTier.STANDARD
    }
    val showCondition = !compact && slotWidthDp >= BAR_SLOT_CONDITION_MIN_DP
    val showWeather = hasWeather && !(hasGuidance && slotWidthDp < BAR_SLOT_WEATHER_HIDE_WITH_GUIDANCE_DP)
    return BarSlotPlan(
        tier = tier,
        showCondition = showCondition,
        showWeather = showWeather,
        showIdle = !compact,
        showSecondary = !compact,
        showTrailing = tier == BarSlotTier.WIDE,
        badgeSizeDp = if (compact) 44 else 48,
    )
}
