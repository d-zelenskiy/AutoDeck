package dev.caraalink.ui

import dev.caraalink.connection.CarLink
import dev.caraalink.connection.ConnectionSnapshot
import dev.caraalink.connection.WirelessPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStateTest {

    @Test
    fun homeStates() {
        assertEquals(HomeState.READY, homeState(carConnected = false))
        assertEquals(HomeState.CONNECTED, homeState(carConnected = true))
    }

    @Test
    fun setupSteps() {
        // AA required (legacy/AA-default flow)
        assertEquals(1, SetupProgress(false, false, false, false, aaRequired = true).currentStep())
        assertEquals(2, SetupProgress(true, false, false, false, aaRequired = true).currentStep())
        assertEquals(3, SetupProgress(true, true, false, false, aaRequired = true).currentStep())
        assertEquals(4, SetupProgress(true, false, true, false, aaRequired = true).currentStep())
        assertEquals(5, SetupProgress(true, false, true, true, aaRequired = true).currentStep())
    }

    @Test
    fun setupProgress_currentStep_skipsAaStepsWhenNotRequired() {
        assertEquals(1, SetupProgress(false, false, false, false, aaRequired = false).currentStep())
        assertEquals(4, SetupProgress(true, false, false, false, aaRequired = false).currentStep())
        assertEquals(4, SetupProgress(true, false, true, false, aaRequired = false).currentStep())
        assertEquals(5, SetupProgress(true, false, true, true, aaRequired = false).currentStep())
    }

    @Test
    fun wirelessHomeStates() {
        assertEquals(HomeState.SEARCHING, homeState(false, WirelessPhase.SEARCHING))
        assertEquals(HomeState.SEARCHING, homeState(false, WirelessPhase.RECONNECTING))
        assertEquals(HomeState.CONNECTING, homeState(false, WirelessPhase.CONNECTING))
        assertEquals(HomeState.NOT_FOUND, homeState(false, WirelessPhase.NOT_FOUND))
        assertEquals(HomeState.NOT_FOUND, homeState(false, WirelessPhase.FAILED))
        assertEquals(HomeState.WIFI_OFF, homeState(false, WirelessPhase.WIFI_OFF))
        assertEquals(HomeState.CONNECTED, homeState(true, WirelessPhase.IDLE))
    }

    @Test
    fun modesFollowSelectionAndSnapshot() {
        assertEquals(CarMode.STANDALONE, startingCarMode(standaloneCarApps = true))
        assertEquals(CarMode.ANDROID_AUTO, startingCarMode(standaloneCarApps = false))
        assertEquals(CarMode.ANDROID_AUTO, activeCarMode(ConnectionSnapshot()))
        assertEquals(CarMode.PHONE_SCREEN, activeCarMode(ConnectionSnapshot(mirroring = true)))
        assertEquals(CarMode.CAR_APPS_DESKTOP, activeCarMode(ConnectionSnapshot(desktop = true)))
        assertEquals(CarMode.STANDALONE, activeCarMode(ConnectionSnapshot(carApps = true)))
    }

    @Test
    fun aaPrepareOnlyForAaMode() {
        assertFalse(shouldShowAaPrepare(serverRunning = true, carConnected = false, standaloneCarApps = false, activeMode = CarMode.ANDROID_AUTO))
        assertTrue(shouldShowAaPrepare(serverRunning = false, carConnected = false, standaloneCarApps = false, activeMode = CarMode.ANDROID_AUTO))
        assertFalse(shouldShowAaPrepare(serverRunning = false, carConnected = false, standaloneCarApps = true, activeMode = CarMode.STANDALONE))
        assertTrue(shouldShowAaPrepare(serverRunning = false, carConnected = true, standaloneCarApps = true, activeMode = CarMode.ANDROID_AUTO))
        assertFalse(shouldShowAaPrepare(serverRunning = false, carConnected = true, standaloneCarApps = false, activeMode = CarMode.PHONE_SCREEN))
        assertFalse(shouldShowAaPrepare(serverRunning = false, carConnected = true, standaloneCarApps = false, activeMode = CarMode.CAR_APPS_DESKTOP))
        assertFalse(shouldShowAaPrepare(serverRunning = false, carConnected = true, standaloneCarApps = false, activeMode = CarMode.STANDALONE))
    }

    @Test
    fun autoConnectOnlyWhenIdle() {
        val idle = ConnectionSnapshot()
        assertTrue(shouldAutoConnect(idle, hasRememberedCar = true))
        assertFalse(shouldAutoConnect(idle, hasRememberedCar = true, enabled = false))
        assertTrue(shouldAutoConnect(idle.copy(wireless = WirelessPhase.NOT_FOUND), true))
        assertFalse(shouldAutoConnect(idle, hasRememberedCar = false))
        assertFalse(shouldAutoConnect(idle.copy(link = CarLink.CABLE), true))
        assertFalse(shouldAutoConnect(idle.copy(link = CarLink.WIRELESS, wireless = WirelessPhase.SEARCHING), true))
        assertFalse(shouldAutoConnect(idle.copy(wireless = WirelessPhase.CONNECTING), true))
    }

    @Test
    fun autoConnectNeverBesideACableSession() {
        val cableAfterRetry = ConnectionSnapshot(phase = dev.caraalink.connection.ConnectionPhase.STREAMING)
        assertFalse(shouldAutoConnect(cableAfterRetry, hasRememberedCar = true))
    }

    @Test
    fun retriesTheCarTheServiceWasLookingFor() {
        val picked = dev.caraalink.wireless.RememberedCar("Car B", "02:bb:bb:bb:bb:bb")
        val remembered = dev.caraalink.wireless.RememberedCar("Car A", "02:aa:aa:aa:aa:aa")
        assertEquals(picked, carToRetry(ConnectionSnapshot(target = picked), remembered))
        assertEquals(remembered, carToRetry(ConnectionSnapshot(), remembered))
    }
}
