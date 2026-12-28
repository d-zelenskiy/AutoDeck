package dev.caraalink.service

import dev.caraalink.connection.CarLink
import dev.caraalink.connection.ConnectionPhase
import dev.caraalink.connection.ConnectionSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkPolicyTest {
    private val error = ConnectionSnapshot(phase = ConnectionPhase.ERROR)

    @Test
    fun stopsOnlyOnTheChangeIntoError() {
        assertTrue(UsbLinkForegroundService.shouldStopOnError(ConnectionPhase.STREAMING, error))
        // A leftover ERROR must not stop a new cable session's first update.
        assertFalse(UsbLinkForegroundService.shouldStopOnError(ConnectionPhase.ERROR, error.copy(link = CarLink.CABLE)))
        assertFalse(UsbLinkForegroundService.shouldStopOnError(ConnectionPhase.STREAMING, error.copy(link = CarLink.WIRELESS)))
        assertFalse(UsbLinkForegroundService.shouldStopOnError(ConnectionPhase.ATTACHED, ConnectionSnapshot(phase = ConnectionPhase.STREAMING)))
    }

    @Test
    fun failedAttemptsKeepTryingInsideTheReconnectWindow() {
        assertEquals(null, UsbLinkForegroundService.afterFailedAttempt(reconnectUntil = 120_000, now = 60_000))
        assertEquals(dev.caraalink.connection.WirelessPhase.FAILED, UsbLinkForegroundService.afterFailedAttempt(reconnectUntil = 120_000, now = 120_001))
        assertEquals(dev.caraalink.connection.WirelessPhase.FAILED, UsbLinkForegroundService.afterFailedAttempt(reconnectUntil = 0, now = 5_000))
    }

    @Test
    fun detachSwitchesToWirelessOnlyWhenEnabledPermittedAndOnCable() {
        assertTrue(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = true, hasRememberedCar = true, hasPermission = true,
                stopping = false, link = CarLink.CABLE,
            ),
        )
        assertFalse(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = false, hasRememberedCar = true, hasPermission = true,
                stopping = false, link = CarLink.CABLE,
            ),
        )
        assertFalse(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = true, hasRememberedCar = false, hasPermission = true,
                stopping = false, link = CarLink.CABLE,
            ),
        )
        assertFalse(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = true, hasRememberedCar = true, hasPermission = false,
                stopping = false, link = CarLink.CABLE,
            ),
        )
        assertFalse(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = true, hasRememberedCar = true, hasPermission = true,
                stopping = true, link = CarLink.CABLE,
            ),
        )
        assertFalse(
            UsbLinkForegroundService.shouldAutoSwitchOnDetach(
                enabled = true, hasRememberedCar = true, hasPermission = true,
                stopping = false, link = CarLink.WIRELESS,
            ),
        )
    }

    @Test
    fun `session release counts as silenced only when it did not hand over Android Auto`() {
        assertTrue(UsbLinkForegroundService.sessionReleaseSilencedMedia(handsOverAndroidAuto = false, silencedOnRelease = true))
        assertFalse(UsbLinkForegroundService.sessionReleaseSilencedMedia(handsOverAndroidAuto = true, silencedOnRelease = false))
        assertFalse(UsbLinkForegroundService.sessionReleaseSilencedMedia(handsOverAndroidAuto = true, silencedOnRelease = true))
        assertFalse(UsbLinkForegroundService.sessionReleaseSilencedMedia(handsOverAndroidAuto = false, silencedOnRelease = false))
    }
}
