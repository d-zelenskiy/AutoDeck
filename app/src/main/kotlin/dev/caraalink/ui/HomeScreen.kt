package dev.caraalink.ui

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.caraalink.R
import dev.caraalink.aa.AndroidAutoServer
import dev.caraalink.connection.CarLink
import dev.caraalink.connection.ConnectionPhase
import dev.caraalink.connection.ConnectionSnapshot
import dev.caraalink.connection.ConnectionStateHolder
import dev.caraalink.connection.WirelessPhase
import dev.caraalink.desktop.Desktop
import dev.caraalink.service.UsbLinkForegroundService
import dev.caraalink.settings.AppSettings
import dev.caraalink.ui.theme.Dash
import dev.caraalink.usb.UsbAccessoryConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SERVER_POLL_MS = 2_000L

/** True while the screen is resumed: polls the head unit server every 2 s. */
@Composable
fun rememberServerRunning(): Boolean {
    var running by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                running = withContext(Dispatchers.IO) { AndroidAutoServer.isRunning() }
                delay(SERVER_POLL_MS)
            }
        }
    }
    return running
}

@Composable
private fun rememberConnection(): ConnectionSnapshot {
    var snapshot by remember { mutableStateOf(ConnectionStateHolder.snapshot) }
    DisposableEffect(Unit) {
        val main = Handler(Looper.getMainLooper())
        val listener: (ConnectionSnapshot) -> Unit = { s -> main.post { snapshot = s } }
        ConnectionStateHolder.addListener(listener)
        onDispose { ConnectionStateHolder.removeListener(listener) }
    }
    return snapshot
}

/** The attached head unit accessory, polled only while the screen is resumed. */
@Composable
private fun rememberCableAccessory(context: Context): UsbAccessory? {
    var accessory by remember { mutableStateOf(UsbAccessoryConnection.headUnitAccessory(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                accessory = UsbAccessoryConnection.headUnitAccessory(context)
                delay(1_000L)
            }
        }
    }
    return accessory
}

/** The wordmark on screens without the settings gear. */
@Composable
fun BrandBar(modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 24.dp, vertical = 18.dp)) {
        Text(
            stringResource(R.string.app_name).uppercase(),
            color = Dash.Teal,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.5.sp,
        )
    }
}

/** Starts the wireless search: the remembered car, or [address] when the driver picked one. */
fun startWireless(context: Context, address: String? = null, name: String? = null) {
    val intent = Intent(context, UsbLinkForegroundService::class.java).setAction(UsbLinkForegroundService.ACTION_START_WIRELESS)
    if (address != null) intent.putExtra(UsbLinkForegroundService.EXTRA_CAR_ADDRESS, address).putExtra(UsbLinkForegroundService.EXTRA_CAR_NAME, name)
    context.startForegroundService(intent)
}

private fun retryWireless(context: Context, connection: ConnectionSnapshot) {
    val car = carToRetry(connection, AppSettings.wirelessCar(context))
    startWireless(context, car?.address, car?.name)
}

private fun stopLink(context: Context) {
    context.startService(Intent(context, UsbLinkForegroundService::class.java).setAction(UsbLinkForegroundService.ACTION_STOP))
}

private fun reconnectCable(context: Context, accessory: UsbAccessory) {
    val intent = Intent(context, UsbLinkForegroundService::class.java)
        .setAction(UsbLinkForegroundService.ACTION_START_SESSION)
        .putExtra(UsbManager.EXTRA_ACCESSORY, accessory)
    context.startForegroundService(intent)
}

@Composable
fun HomeScreen(onOpenSettings: () -> Unit, onOpenNearby: () -> Unit) {
    val context = LocalContext.current
    val serverRunning = rememberServerRunning()
    val connection = rememberConnection()
    val cableAccessory = rememberCableAccessory(context)
    var standaloneDefault by remember { mutableStateOf(AppSettings.standaloneCarApps(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                standaloneDefault = AppSettings.standaloneCarApps(context)
                delay(1_000L)
            }
        }
    }
    val carConnected = connection.phase.isCarConnected()
    val state = homeState(carConnected, connection.wireless)
    val searchName = carToRetry(connection, AppSettings.wirelessCar(context))?.name
    val carName = connection.carName ?: searchName ?: stringResource(R.string.state_connected)
    val activeMode = activeCarMode(connection)
    val startingMode = startingCarMode(standaloneDefault)
    val cableIdle = !carConnected && cableAccessory != null && connection.link == CarLink.NONE &&
        connection.phase == ConnectionPhase.DISCONNECTED && connection.wireless == WirelessPhase.IDLE
    val showAaPrepare = shouldShowAaPrepare(serverRunning, carConnected, standaloneDefault, activeMode)
    var showModeSheet by remember { mutableStateOf(false) }
    var desktopSetup by remember { mutableStateOf<Desktop.Status?>(null) }
    var askMirrorTouch by remember { mutableStateOf(false) }
    val setStandaloneDefault: (Boolean) -> Unit = { value ->
        standaloneDefault = value
        AppSettings.setStandaloneCarApps(context, value)
    }

    val orbMode: OrbMode
    val orbIcon: Painter
    val orbTint: Color
    val overline: String
    val overlineColor: Color
    val title: String
    val body: String
    if (cableIdle) {
        orbMode = OrbMode.IDLE
        orbIcon = painterResource(R.drawable.ic_usb)
        orbTint = Dash.Teal
        overline = stringResource(R.string.home_free_overline)
        overlineColor = Dash.Teal
        title = stringResource(R.string.home_free_title)
        body = stringResource(R.string.home_free_body)
    } else {
        when (state) {
            HomeState.READY -> {
                orbMode = OrbMode.IDLE
                orbIcon = painterResource(R.drawable.ic_car)
                orbTint = Dash.Muted
                overline = stringResource(R.string.ring_ready)
                overlineColor = Dash.Muted
                title = stringResource(R.string.home_ready_title)
                body = stringResource(R.string.home_ready_body)
            }
            HomeState.SEARCHING -> {
                orbMode = OrbMode.SPIN
                orbIcon = painterResource(R.drawable.ic_car)
                orbTint = Dash.Text
                overline = stringResource(R.string.ring_searching)
                overlineColor = Dash.Teal
                title = searchName ?: stringResource(R.string.nearby_your_car)
                body = stringResource(R.string.home_searching_body)
            }
            HomeState.CONNECTING -> {
                orbMode = OrbMode.SPIN
                orbIcon = painterResource(R.drawable.ic_car)
                orbTint = Dash.Text
                overline = stringResource(R.string.ring_connecting)
                overlineColor = Dash.Teal
                title = searchName ?: stringResource(R.string.nearby_your_car)
                body = stringResource(R.string.home_connecting_body)
            }
            HomeState.CONNECTED -> {
                orbMode = OrbMode.FULL
                orbIcon = painterResource(R.drawable.ic_car)
                orbTint = Dash.Text
                overline = if (connection.link == CarLink.CABLE) {
                    stringResource(R.string.home_status_connected_usb)
                } else {
                    stringResource(R.string.ring_connected)
                }
                overlineColor = Dash.Teal
                title = carName
                body = stringResource(R.string.home_connected_body)
            }
            HomeState.NOT_FOUND -> {
                orbMode = OrbMode.IDLE
                orbIcon = painterResource(R.drawable.ic_car)
                orbTint = Dash.Muted
                overline = stringResource(R.string.ring_not_found)
                overlineColor = Dash.Muted
                title = if (connection.wireless == WirelessPhase.FAILED) {
                    stringResource(R.string.home_failed_title, searchName ?: "")
                } else {
                    stringResource(R.string.home_not_found_title)
                }
                body = stringResource(R.string.home_not_found_body)
            }
            HomeState.WIFI_OFF -> {
                orbMode = OrbMode.IDLE
                orbIcon = painterResource(R.drawable.ic_wifi)
                orbTint = Dash.Muted
                overline = stringResource(R.string.ring_wifi_off)
                overlineColor = Dash.Muted
                title = stringResource(R.string.home_wifi_off_title)
                body = stringResource(R.string.home_wifi_off_body)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Dash.Background)
            .systemBarsPadding(),
    ) {
        DashTopBar(onOpenSettings)
        Box(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(20.dp))
                StatusOrb(orbMode, orbIcon, iconTint = orbTint)
                Spacer(Modifier.height(10.dp))
                DashOverline(overline, color = overlineColor)
                Spacer(Modifier.height(12.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Dash.Text,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Dash.Muted,
                    textAlign = TextAlign.Center,
                )
                if (state == HomeState.NOT_FOUND) {
                    connection.suggestion?.let { found ->
                        Spacer(Modifier.height(18.dp))
                        SuggestionTile(found.name) { startWireless(context, found.address, found.name) }
                    }
                }
                Spacer(Modifier.height(22.dp))
                ModeCard(
                    overline = stringResource(if (carConnected) R.string.home_mode_overline_active else R.string.home_mode_overline),
                    mode = if (carConnected) activeMode else startingMode,
                    actionText = if (carConnected) stringResource(R.string.home_mode_change) else null,
                    onClick = { showModeSheet = true },
                )
                if (showAaPrepare) {
                    Spacer(Modifier.height(12.dp))
                    AaPrepareSection(serverRunning)
                }
                if (cableIdle) {
                    Spacer(Modifier.height(18.dp))
                    GlowButton(stringResource(R.string.home_ready_reconnect), {
                        cableAccessory?.let { reconnectCable(context, it) }
                    })
                }
                if (carConnected) {
                    if (!connection.desktop || !connection.mirroring) {
                        Spacer(Modifier.height(18.dp))
                        DashOverline(
                            stringResource(R.string.home_more_modes_overline),
                            color = Dash.Muted,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        )
                        Spacer(Modifier.height(2.dp))
                        if (!connection.desktop) {
                            DesktopAction(false, stringResource(R.string.car_desktop))
                        }
                        if (!connection.mirroring) {
                            MirrorAction(false, stringResource(R.string.car_mirror))
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    TileButton(stringResource(R.string.home_disconnect), { stopLink(context) })
                } else {
                    HomeActions(state, connection, onOpenNearby)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showModeSheet) {
        ModeSheet(
            connected = carConnected,
            activeMode = activeMode,
            standaloneDefault = standaloneDefault,
            serverRunning = serverRunning,
            onDismiss = { showModeSheet = false },
            onDefaultChange = setStandaloneDefault,
            onSelectMode = { mode ->
                showModeSheet = false
                if (!carConnected) {
                    setStandaloneDefault(mode == CarMode.STANDALONE)
                } else {
                    when (mode) {
                        CarMode.ANDROID_AUTO -> if (activeMode != CarMode.ANDROID_AUTO) requestAndroidAuto(context)
                        CarMode.CAR_APPS_DESKTOP -> if (activeMode != CarMode.CAR_APPS_DESKTOP) {
                            startDesktopFromUi(context) { desktopSetup = it }
                        }
                        CarMode.PHONE_SCREEN -> if (activeMode != CarMode.PHONE_SCREEN) {
                            startMirrorFromUi(context) { askMirrorTouch = true }
                        }
                        CarMode.STANDALONE -> if (activeMode != CarMode.STANDALONE) requestCarApps(context)
                    }
                }
            },
        )
    }
    desktopSetup?.let { status ->
        DesktopSetupAlert(status) { desktopSetup = null }
    }
    if (askMirrorTouch) {
        MirrorTouchDialog { askMirrorTouch = false }
    }
}

/** A mode tile: what auto-starts / what is on the car screen now, with an adaptive action row. */
@Composable
private fun ModeCard(overline: String, mode: CarMode, actionText: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 84.dp)
            .clip(shape)
            .background(Dash.Tile)
            .border(1.dp, Dash.TileBorder, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        DashOverline(
            overline,
            color = Dash.Muted,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(4.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 300.dp
            if (stacked) {
                Column {
                    ModeCardTexts(mode)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (actionText != null) {
                            Text(actionText, color = Dash.Teal, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Spacer(Modifier.width(2.dp))
                        }
                        Icon(Icons.AutoMirrored.Rounded.ArrowForwardIos, contentDescription = null, tint = Dash.Teal, modifier = Modifier.size(16.dp))
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { ModeCardTexts(mode) }
                    Spacer(Modifier.width(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (actionText != null) {
                            Text(actionText, color = Dash.Teal, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Spacer(Modifier.width(2.dp))
                        }
                        Icon(Icons.AutoMirrored.Rounded.ArrowForwardIos, contentDescription = null, tint = Dash.Teal, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeCardTexts(mode: CarMode) {
    Text(
        carModeName(mode),
        color = Dash.Text,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(2.dp))
    Text(
        carModeDescription(mode),
        color = Dash.Muted,
        fontSize = 13.sp,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Quiet inline Android Auto prepare row; expands into manual steps only after an attempt still leaves it off. */
@Composable
private fun AaPrepareSection(serverRunning: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    var attempted by remember { mutableStateOf(false) }
    var checkedUp by remember { mutableStateOf(false) }
    LaunchedEffect(serverRunning) {
        if (serverRunning) {
            preparing = false
            attempted = false
            checkedUp = false
        }
    }
    LaunchedEffect(preparing) {
        if (preparing) {
            delay(5_000L)
            preparing = false
        }
    }
    if (checkedUp) return
    val shape = RoundedCornerShape(16.dp)
    if (!attempted || preparing) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(shape)
                .background(Dash.Tile)
                .border(1.dp, Dash.TileBorder, shape)
                .clickable(enabled = !preparing) {
                    preparing = true
                    attempted = true
                    AndroidAutoServer.startServerOrOpenSettings(context)
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (preparing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = Dash.Teal,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.aa_preparing),
                    color = Dash.Muted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            } else {
                val row = stringResource(R.string.aa_prepare_row)
                val action = stringResource(R.string.aa_prepare_action)
                Text(
                    buildAnnotatedString {
                        append(row)
                        append(" — ")
                        withStyle(SpanStyle(color = Dash.Teal, fontWeight = FontWeight.ExtraBold)) { append(action) }
                    },
                    color = Dash.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            }
        }
    } else if (!serverRunning) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Dash.Tile)
                .border(1.dp, Dash.TileBorder, RoundedCornerShape(20.dp))
                .padding(16.dp),
        ) {
            Text(
                stringResource(R.string.aa_manual_title),
                color = Dash.Text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.aa_manual_intro),
                color = Dash.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.aa_manual_step1), color = Dash.Text, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.aa_manual_step2a), color = Dash.Text, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            MenuHint(stringResource(R.string.menu_start_server))
            Spacer(Modifier.height(14.dp))
            GlowButton(stringResource(R.string.aa_manual_check), {
                scope.launch {
                    preparing = true
                    val up = withContext(Dispatchers.IO) { AndroidAutoServer.isRunning() }
                    if (up) checkedUp = true
                    preparing = false
                }
            })
            Spacer(Modifier.height(2.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                DashLink(stringResource(R.string.open_aa)) { AndroidAutoServer.openSettings(context) }
            }
        }
    }
}

/** The main and secondary actions; each state offers its own next step. */
@Composable
private fun HomeActions(state: HomeState, connection: ConnectionSnapshot, onOpenNearby: () -> Unit) {
    val context = LocalContext.current
    when (state) {
        HomeState.READY, HomeState.CONNECTED -> Unit
        HomeState.SEARCHING, HomeState.CONNECTING -> {
            Spacer(Modifier.height(8.dp))
            DashLink(stringResource(R.string.home_use_another_car), onOpenNearby)
        }
        HomeState.NOT_FOUND -> {
            Spacer(Modifier.height(18.dp))
            GlowButton(stringResource(R.string.home_try_again), { retryWireless(context, connection) })
            Spacer(Modifier.height(4.dp))
            DashLink(stringResource(R.string.home_choose_car), onOpenNearby)
        }
        HomeState.WIFI_OFF -> {
            Spacer(Modifier.height(18.dp))
            GlowButton(stringResource(R.string.home_wifi_settings), { context.startActivity(Intent(Settings.Panel.ACTION_WIFI)) })
            Spacer(Modifier.height(4.dp))
            DashLink(stringResource(R.string.home_try_again)) { retryWireless(context, connection) }
        }
    }
}

/** A device with the remembered car's name, one tap away. */
@Composable
private fun SuggestionTile(name: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Dash.Tile)
            .border(1.dp, Dash.Teal.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_car), contentDescription = null, tint = Dash.Teal)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.home_found_nearby, name), color = Dash.Text, style = MaterialTheme.typography.bodyLarge)
    }
}
