package dev.caraalink.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.caraalink.R
import dev.caraalink.mirror.MirrorConsentActivity
import dev.caraalink.mirror.MirrorInputService
import dev.caraalink.service.UsbLinkForegroundService

/** Opens Android's accessibility settings, where CarLink touch control is switched on. */
fun openTouchControlSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun stopMirror(context: Context, openAa: Boolean) {
    context.startService(
        Intent(context, UsbLinkForegroundService::class.java)
            .setAction(UsbLinkForegroundService.ACTION_STOP_MIRROR)
            .putExtra(UsbLinkForegroundService.EXTRA_OPEN_AA, openAa),
    )
}

/** Starts phone-screen sharing from the app, asking for touch control first when it is off. */
fun startMirrorFromUi(context: Context, onNeedTouch: () -> Unit) {
    if (MirrorInputService.isEnabled(context)) MirrorConsentActivity.request(context, fromBackground = false)
    else onNeedTouch()
}

@Composable
fun MirrorTouchDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mirror_touch_title)) },
        text = { Text(stringResource(R.string.mirror_touch_body)) },
        confirmButton = {
            TextButton({
                onDismiss()
                openTouchControlSettings(context)
            }) { Text(stringResource(R.string.mirror_touch_open)) }
        },
        dismissButton = {
            TextButton({
                onDismiss()
                MirrorConsentActivity.request(context, fromBackground = false)
            }) { Text(stringResource(R.string.mirror_touch_skip)) }
        },
    )
}

/**
 * Home's phone-screen action while a car is connected: show the phone screen on the car,
 * or go back to Android Auto. Offers to switch touch control on first when it's off.
 */
@Composable
fun MirrorAction(mirroring: Boolean) = MirrorAction(mirroring, stringResource(R.string.mirror_start))

@Composable
fun MirrorAction(mirroring: Boolean, inactiveLabel: String) {
    val context = LocalContext.current
    var askTouch by remember { mutableStateOf(false) }
    if (mirroring) {
        GlowButton(stringResource(R.string.mirror_back_to_aa), { stopMirror(context, openAa = true) })
    } else {
        DashLink(inactiveLabel) {
            startMirrorFromUi(context) { askTouch = true }
        }
    }
    if (askTouch) MirrorTouchDialog { askTouch = false }
}

private fun desktopIntent(context: Context, action: String) =
    Intent(context, UsbLinkForegroundService::class.java).setAction(action)

/** Text for each Wi‑Fi ADB setup step: what's wrong, and the button that fixes it. */
fun desktopSetupText(status: dev.caraalink.desktop.Desktop.Status): Pair<Int, Int> = when (status) {
    dev.caraalink.desktop.Desktop.Status.NEEDS_PAIRING -> R.string.desktop_adb_pair_body to R.string.desktop_adb_connect
    dev.caraalink.desktop.Desktop.Status.DEBUGGING_OFF -> R.string.desktop_adb_off_body to R.string.desktop_adb_open_settings
    dev.caraalink.desktop.Desktop.Status.READY -> R.string.desktop_status_ready to R.string.desktop_start
}

fun desktopStatusLabel(status: dev.caraalink.desktop.Desktop.Status): Int = when (status) {
    dev.caraalink.desktop.Desktop.Status.NEEDS_PAIRING -> R.string.desktop_status_needs_pairing
    dev.caraalink.desktop.Desktop.Status.DEBUGGING_OFF -> R.string.desktop_status_debugging_off
    dev.caraalink.desktop.Desktop.Status.READY -> R.string.desktop_status_ready
}

/** Starts full-screen apps from the app, or reports the setup step blocking it. */
fun startDesktopFromUi(context: Context, onSetupNeeded: (dev.caraalink.desktop.Desktop.Status) -> Unit) {
    val status = dev.caraalink.desktop.Desktop.status(context)
    if (status == dev.caraalink.desktop.Desktop.Status.READY) {
        context.startService(desktopIntent(context, UsbLinkForegroundService.ACTION_START_DESKTOP))
    } else {
        onSetupNeeded(status)
    }
}

@Composable
fun DesktopSetupAlert(status: dev.caraalink.desktop.Desktop.Status, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val (body, fix) = desktopSetupText(status)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.desktop_setup_title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton({
                onDismiss()
                dev.caraalink.desktop.Desktop.fixNextStep(context)
            }) { Text(stringResource(fix)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Home's full-screen apps action: start it, go back to Android Auto, or walk through the setup dialog. */
@Composable
fun DesktopAction(active: Boolean) = DesktopAction(active, stringResource(R.string.desktop_start))

@Composable
fun DesktopAction(active: Boolean, inactiveLabel: String) {
    val context = LocalContext.current
    var setup by remember { mutableStateOf<dev.caraalink.desktop.Desktop.Status?>(null) }
    if (active) {
        GlowButton(stringResource(R.string.mirror_back_to_aa), {
            context.startService(desktopIntent(context, UsbLinkForegroundService.ACTION_STOP_DESKTOP).putExtra(UsbLinkForegroundService.EXTRA_OPEN_AA, true))
        })
    } else {
        DashLink(inactiveLabel) {
            startDesktopFromUi(context) { setup = it }
        }
    }
    setup?.let { status ->
        DesktopSetupAlert(status) { setup = null }
    }
}

private fun carAppsIntent(context: Context, action: String) =
    Intent(context, UsbLinkForegroundService::class.java).setAction(action)

/** Switch the car to Android Auto from any other phone-screen mode. */
fun requestAndroidAuto(context: Context) {
    context.startService(carAppsIntent(context, UsbLinkForegroundService.ACTION_OPEN_AA))
}

/** Start the standalone Car Apps host. */
fun requestCarApps(context: Context) {
    context.startService(carAppsIntent(context, UsbLinkForegroundService.ACTION_START_CARAPPS))
}

/** Home's standalone Car Apps action: host Car App Library apps without starting Android Auto. */
@Composable
fun CarAppsAction(active: Boolean) {
    val context = LocalContext.current
    if (active) {
        GlowButton(stringResource(R.string.mirror_back_to_aa), {
            context.startService(
                carAppsIntent(context, UsbLinkForegroundService.ACTION_STOP_CARAPPS)
                    .putExtra(UsbLinkForegroundService.EXTRA_OPEN_AA, true),
            )
        })
    } else {
        DashLink(stringResource(R.string.carapps_start)) {
            context.startService(carAppsIntent(context, UsbLinkForegroundService.ACTION_START_CARAPPS))
        }
    }
}
