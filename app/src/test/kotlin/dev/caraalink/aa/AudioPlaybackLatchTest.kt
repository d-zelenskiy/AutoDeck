package dev.caraalink.aa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPlaybackLatchTest {

    @Test
    fun `terminal latch closes once and stays closed`() {
        val latch = TerminalLatch()
        assertFalse(latch.isClosed)
        assertTrue(latch.close())
        assertTrue(latch.isClosed)
        assertFalse(latch.close())
        assertTrue(latch.isClosed)
    }

    @Test
    fun `capture gate refuses start after cancel and cancels running once`() {
        val gate = CaptureGate()
        assertFalse(gate.canContinue())
        assertTrue(gate.tryStart())
        assertTrue(gate.canContinue())
        assertFalse(gate.tryStart())
        assertTrue(gate.cancel())
        assertFalse(gate.canContinue())
        assertFalse(gate.cancel())
        assertFalse(gate.tryStart())
    }

    @Test
    fun `capture gate stays cancelled even if cancelled before start`() {
        val gate = CaptureGate()
        assertFalse(gate.cancel())
        assertFalse(gate.tryStart())
        assertFalse(gate.canContinue())
    }

    @Test
    fun `capture gate can start after a failed attempt`() {
        val gate = CaptureGate()
        assertTrue(gate.tryStart())
        gate.startFailed()
        assertFalse(gate.canContinue())
        assertTrue(gate.tryStart())
        assertTrue(gate.canContinue())
    }
}
