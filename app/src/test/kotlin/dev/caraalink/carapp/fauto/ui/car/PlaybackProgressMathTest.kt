package dev.caraalink.carapp.fauto.ui.car

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackProgressMathTest {
    @Test
    fun `paused position does not advance`() {
        assertEquals(30_000L, PlaybackProgressMath.positionMs(30_000L, 180_000L, playing = false, sampledAtMs = 5_000L, nowMs = 65_000L))
    }

    @Test
    fun `playing position extrapolates from the sample`() {
        assertEquals(42_000L, PlaybackProgressMath.positionMs(30_000L, 180_000L, playing = true, sampledAtMs = 5_000L, nowMs = 17_000L))
    }

    @Test
    fun `clock skew in the future does not move backwards`() {
        assertEquals(30_000L, PlaybackProgressMath.positionMs(30_000L, 180_000L, playing = true, sampledAtMs = 10_000L, nowMs = 5_000L))
    }

    @Test
    fun `position clamps to track bounds and ignores negative input`() {
        assertEquals(180_000L, PlaybackProgressMath.positionMs(179_000L, 180_000L, playing = true, sampledAtMs = 1_000L, nowMs = 20_000L))
        assertEquals(0L, PlaybackProgressMath.positionMs(-5_000L, 180_000L, playing = true, sampledAtMs = 1_000L, nowMs = 1_000L))
    }

    @Test
    fun `unknown duration leaves position unclamped`() {
        assertEquals(12_000L, PlaybackProgressMath.positionMs(10_000L, 0L, playing = true, sampledAtMs = 1_000L, nowMs = 3_000L))
    }

    @Test
    fun `fraction is bounded and handles missing duration`() {
        assertEquals(0.5f, PlaybackProgressMath.fraction(60_000L, 120_000L, playing = false, sampledAtMs = 0L, nowMs = 999_000L), 0f)
        assertEquals(1f, PlaybackProgressMath.fraction(999_000L, 120_000L, playing = false, sampledAtMs = 0L, nowMs = 0L), 0f)
        assertEquals(0f, PlaybackProgressMath.fraction(60_000L, 0L, playing = true, sampledAtMs = 0L, nowMs = 999_000L), 0f)
    }

    @Test
    fun `huge elapsed time saturates instead of overflowing`() {
        val pos = PlaybackProgressMath.positionMs(1L, 0L, playing = true, sampledAtMs = 1L, nowMs = Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, pos)
    }
}
