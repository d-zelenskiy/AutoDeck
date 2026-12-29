package dev.caraalink.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoQualityPolicyTest {

    @Test
    fun `thermal status lowers the ceiling and recovers when cool`() {
        assertEquals(6_000_000, VideoQualityPolicy.baselineBps(6_000_000, VideoQualityPolicy.THERMAL_NONE, true))
        assertEquals(4_500_000, VideoQualityPolicy.baselineBps(6_000_000, VideoQualityPolicy.THERMAL_MODERATE, true))
        assertEquals(3_300_000, VideoQualityPolicy.baselineBps(6_000_000, VideoQualityPolicy.THERMAL_SEVERE, true))
        assertEquals(2_400_000, VideoQualityPolicy.baselineBps(6_000_000, VideoQualityPolicy.THERMAL_CRITICAL, true))
        assertEquals(6_000_000, VideoQualityPolicy.baselineBps(6_000_000, VideoQualityPolicy.THERMAL_CRITICAL, false))
        assertEquals(6_000_000, VideoQualityPolicy.thermalCeiling(6_000_000, VideoQualityPolicy.THERMAL_NONE, true))
    }

    @Test
    fun `drops lower bitrate by 15 percent but respect the floor`() {
        val next = VideoQualityPolicy.nextBitrate(
            currentBps = 6_000_000,
            baseBps = 6_000_000,
            droppedFrames = 2,
            queuedFrames = 0,
            backlogAgeMs = 0,
            stableTicks = 0,
            thermalStatus = VideoQualityPolicy.THERMAL_NONE,
            adaptiveEnabled = true,
            thermalEnabled = true,
        )
        assertEquals((6_000_000 * 0.85f).toInt(), next)

        var current = 6_000_000
        repeat(20) {
            current = VideoQualityPolicy.nextBitrate(
                currentBps = current, baseBps = 6_000_000, droppedFrames = 5,
                queuedFrames = 0, backlogAgeMs = 0, stableTicks = 0,
                thermalStatus = VideoQualityPolicy.THERMAL_NONE,
                adaptiveEnabled = true, thermalEnabled = true,
            )
        }
        assertEquals(2_100_000, current) // 35% of 6 Mbps
        assertTrue(current >= VideoQualityPolicy.MIN_BITRATE_BPS)
    }

    @Test
    fun `queue depth or transport backlog counts as pressure`() {
        val byQueue = VideoQualityPolicy.nextBitrate(
            currentBps = 4_000_000, baseBps = 4_000_000, droppedFrames = 0, queuedFrames = 2,
            backlogAgeMs = 0, stableTicks = 10, thermalStatus = 0, adaptiveEnabled = true, thermalEnabled = false,
        )
        val byBacklog = VideoQualityPolicy.nextBitrate(
            currentBps = 4_000_000, baseBps = 4_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 200, stableTicks = 10, thermalStatus = 0, adaptiveEnabled = true, thermalEnabled = false,
        )
        assertEquals((4_000_000 * 0.85f).toInt(), byQueue)
        assertEquals(byQueue, byBacklog)
    }

    @Test
    fun `bitrate recovers gradually after several stable ticks and never exceeds base`() {
        val waiting = VideoQualityPolicy.nextBitrate(
            currentBps = 3_000_000, baseBps = 6_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 0, stableTicks = 2, thermalStatus = 0, adaptiveEnabled = true, thermalEnabled = true,
        )
        assertEquals(3_000_000, waiting)

        val recovered = VideoQualityPolicy.nextBitrate(
            currentBps = 3_000_000, baseBps = 6_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 0, stableTicks = 3, thermalStatus = 0, adaptiveEnabled = true, thermalEnabled = true,
        )
        assertEquals((3_000_000 * 1.10f).toInt(), recovered)

        val capped = VideoQualityPolicy.nextBitrate(
            currentBps = 5_950_000, baseBps = 6_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 0, stableTicks = 5, thermalStatus = 0, adaptiveEnabled = true, thermalEnabled = true,
        )
        assertEquals(6_000_000, capped)
    }

    @Test
    fun `idle traffic ignores drops queue and backlog and still counts stable ticks`() {
        val idleAtBase = VideoQualityPolicy.nextBitrate(
            currentBps = 4_000_000, baseBps = 4_000_000, droppedFrames = 5, queuedFrames = 4,
            backlogAgeMs = 500, stableTicks = 0, thermalStatus = 0, adaptiveEnabled = true,
            thermalEnabled = false, activeTraffic = false,
        )
        assertEquals(4_000_000, idleAtBase)

        val idleRecovers = VideoQualityPolicy.nextBitrate(
            currentBps = 3_000_000, baseBps = 6_000_000, droppedFrames = 5, queuedFrames = 4,
            backlogAgeMs = 500, stableTicks = VideoQualityPolicy.RECOVERY_TICKS, thermalStatus = 0,
            adaptiveEnabled = true, thermalEnabled = false, activeTraffic = false,
        )
        assertEquals((3_000_000 * 1.10f).toInt(), idleRecovers)
    }

    @Test
    fun `adaptive off follows only the thermal ceiling`() {
        val cooled = VideoQualityPolicy.nextBitrate(
            currentBps = 2_000_000, baseBps = 6_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 0, stableTicks = 0, thermalStatus = 0, adaptiveEnabled = false, thermalEnabled = true,
        )
        val hot = VideoQualityPolicy.nextBitrate(
            currentBps = 6_000_000, baseBps = 6_000_000, droppedFrames = 0, queuedFrames = 0,
            backlogAgeMs = 0, stableTicks = 0, thermalStatus = VideoQualityPolicy.THERMAL_SEVERE,
            adaptiveEnabled = false, thermalEnabled = true,
        )
        assertEquals(6_000_000, cooled)
        assertEquals(3_300_000, hot)
    }
}
