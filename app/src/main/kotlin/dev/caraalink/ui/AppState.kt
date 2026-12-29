package dev.caraalink.ui

import dev.caraalink.connection.CarLink
import dev.caraalink.connection.ConnectionSnapshot
import dev.caraalink.connection.WirelessPhase
import dev.caraalink.wireless.RememberedCar
import dev.caraalink.connection.ConnectionPhase

enum class HomeState { READY, CONNECTED, SEARCHING, CONNECTING, NOT_FOUND, WIFI_OFF }

/** What the car screen can show. Desktop and Phone screen launch manually; the other two can auto-start. */
enum class CarMode { ANDROID_AUTO, CAR_APPS_DESKTOP, PHONE_SCREEN, STANDALONE }

/** Connection Home state; the Android Auto server is only a Home detail when AA is selected/on screen. */
fun homeState(carConnected: Boolean, wireless: WirelessPhase = WirelessPhase.IDLE): HomeState = when {
    carConnected -> HomeState.CONNECTED
    wireless == WirelessPhase.SEARCHING || wireless == WirelessPhase.RECONNECTING -> HomeState.SEARCHING
    wireless == WirelessPhase.CONNECTING -> HomeState.CONNECTING
    wireless == WirelessPhase.NOT_FOUND || wireless == WirelessPhase.FAILED -> HomeState.NOT_FOUND
    wireless == WirelessPhase.WIFI_OFF -> HomeState.WIFI_OFF
    else -> HomeState.READY
}

/** The mode AutoDeck launches when the car connects: standalone Auto apps when true, Android Auto otherwise. */
fun startingCarMode(standaloneCarApps: Boolean): CarMode =
    if (standaloneCarApps) CarMode.STANDALONE else CarMode.ANDROID_AUTO

/** What is actually on the car screen right now, derived from the link snapshot. */
fun activeCarMode(snapshot: ConnectionSnapshot): CarMode = when {
    snapshot.mirroring -> CarMode.PHONE_SCREEN
    snapshot.desktop -> CarMode.CAR_APPS_DESKTOP
    snapshot.carApps -> CarMode.STANDALONE
    else -> CarMode.ANDROID_AUTO
}

/** The quiet Android Auto prepare row appears only when AA is the selected auto-start mode or is on screen. */
fun shouldShowAaPrepare(
    serverRunning: Boolean,
    carConnected: Boolean,
    standaloneCarApps: Boolean,
    activeMode: CarMode,
): Boolean = !serverRunning && if (carConnected) activeMode == CarMode.ANDROID_AUTO else !standaloneCarApps

/** The car the last search was for, so Try again doesn't silently switch to the remembered one. */
fun carToRetry(snapshot: ConnectionSnapshot, remembered: RememberedCar?): RememberedCar? = snapshot.target ?: remembered

/** Opening the app connects to the remembered car, unless disabled or a cable/wireless attempt is already running. */
fun shouldAutoConnect(snapshot: ConnectionSnapshot, hasRememberedCar: Boolean, enabled: Boolean = true): Boolean =
    enabled && hasRememberedCar && snapshot.link == CarLink.NONE && !snapshot.phase.isCarConnected() && snapshot.wireless in setOf(
        WirelessPhase.IDLE, WirelessPhase.NOT_FOUND, WirelessPhase.FAILED, WirelessPhase.WIFI_OFF,
    )

fun ConnectionPhase.isCarConnected(): Boolean =
    this == ConnectionPhase.ATTACHED || this == ConnectionPhase.STREAMING || this == ConnectionPhase.RECONNECTING

data class SetupProgress(
    val permissionsGranted: Boolean,
    val devModeConfirmed: Boolean,
    val serverRunning: Boolean,
    val carConnectedOnce: Boolean,
    val aaRequired: Boolean = true,
)

/**
 * First unfinished step, 1..4, or 5 when all are done. A running server proves developer mode is on.
 * Steps 2/3 (Android Auto dev mode/server) are skipped when Android Auto is not required.
 */
fun SetupProgress.currentStep(): Int = when {
    !permissionsGranted -> 1
    aaRequired && !(devModeConfirmed || serverRunning) -> 2
    aaRequired && !serverRunning -> 3
    !carConnectedOnce -> 4
    else -> 5
}
