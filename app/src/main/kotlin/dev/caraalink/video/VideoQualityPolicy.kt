package dev.caraalink.video

/**
 * Pure decision logic for the mirror video encoder's bitrate. Kept free of
 * Android types so the trade-offs can be unit tested; [dev.caraalink.link.CarSession]
 * feeds it queue/drop/thermal observations every few seconds.
 */
object VideoQualityPolicy {
    /** Never squeeze the encoder below this, even under heavy drops or heat. */
    const val MIN_BITRATE_BPS = 800_000
    /** Adaptive bitrate never drops below this fraction of the car's requested bitrate. */
    const val MIN_FLOOR_FRACTION = 0.35f
    const val DROP_FACTOR = 0.85f
    const val RECOVERY_FACTOR = 1.10f
    /** Consecutive healthy ticks (5 s each in CarSession) before raising the bitrate back. */
    const val RECOVERY_TICKS = 3

    // Values match android.os.PowerManager thermal status constants (API 29+).
    const val THERMAL_NONE = 0
    const val THERMAL_LIGHT = 1
    const val THERMAL_MODERATE = 2
    const val THERMAL_SEVERE = 3
    const val THERMAL_CRITICAL = 4
    const val THERMAL_EMERGENCY = 5
    const val THERMAL_SHUTDOWN = 6

    /** Bitrate multiplier for a PowerManager thermal status. */
    fun thermalFactor(status: Int): Float = when (status) {
        THERMAL_MODERATE -> 0.75f
        THERMAL_SEVERE -> 0.55f
        THERMAL_CRITICAL, THERMAL_EMERGENCY, THERMAL_SHUTDOWN -> 0.40f
        else -> 1.0f
    }

    /** Highest bitrate allowed by the current thermal status. */
    fun thermalCeiling(baseBps: Int, thermalStatus: Int, thermalEnabled: Boolean): Int {
        if (!thermalEnabled || baseBps <= 0) return baseBps.coerceAtLeast(0)
        return (baseBps * thermalFactor(thermalStatus)).toInt().coerceAtLeast(1)
    }

    /** Starting bitrate for a fresh encoder. */
    fun baselineBps(baseBps: Int, thermalStatus: Int, thermalEnabled: Boolean): Int =
        thermalCeiling(baseBps, thermalStatus, thermalEnabled)

    /**
     * Next target bitrate after one observation tick.
     *
     * [droppedFrames] is the number of frames dropped since the previous tick,
     * [queuedFrames] is the current queue depth, [backlogAgeMs] is how long the
     * oldest transport write has waited, and [stableTicks] counts consecutive
     * ticks without pressure. Neither adaptive nor thermal control may exceed
     * [baseBps], and the floor is the larger of [MIN_BITRATE_BPS] and
     * [MIN_FLOOR_FRACTION] of the base (clamped to the thermal ceiling).
     */
    fun nextBitrate(
        currentBps: Int,
        baseBps: Int,
        droppedFrames: Int,
        queuedFrames: Int,
        backlogAgeMs: Long,
        stableTicks: Int,
        thermalStatus: Int,
        adaptiveEnabled: Boolean,
        thermalEnabled: Boolean,
        maxPushLagMs: Long = 150L,
        activeTraffic: Boolean = true,
    ): Int {
        if (baseBps <= 0) return 0
        val ceiling = thermalCeiling(baseBps, thermalStatus, thermalEnabled)
        if (!adaptiveEnabled) return ceiling
        val floor = maxOf(MIN_BITRATE_BPS, (baseBps * MIN_FLOOR_FRACTION).toInt()).coerceAtMost(ceiling)
        val pressure = activeTraffic && (droppedFrames > 0 || queuedFrames > 1 || backlogAgeMs > maxPushLagMs)
        var next = currentBps.coerceIn(floor, ceiling)
        next = if (pressure) {
            (next * DROP_FACTOR).toInt().coerceAtLeast(floor)
        } else if (stableTicks >= RECOVERY_TICKS) {
            (next * RECOVERY_FACTOR).toInt().coerceAtMost(ceiling)
        } else {
            next.coerceAtMost(ceiling)
        }
        return next.coerceIn(floor, ceiling)
    }
}
