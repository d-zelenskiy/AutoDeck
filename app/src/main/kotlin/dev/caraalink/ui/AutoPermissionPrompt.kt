package dev.caraalink.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.caraalink.R
import dev.caraalink.carapp.fauto.notify.CarNotificationListener

/**
 * On app open, asks once for all missing runtime permissions and then explains how to enable
 * notification-listener access, which Android only grants from its own settings screen.
 */
@Composable
fun AutoPermissionPrompt(requestNonce: Int = 0, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var missing by remember { mutableStateOf(AppPermissions.missingRuntime(context)) }
    var notificationAccess by remember { mutableStateOf(AppPermissions.notificationAccessGranted(context)) }
    var resumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var autoAsked by rememberSaveable { mutableStateOf(false) }
    var handledNonce by rememberSaveable { mutableIntStateOf(0) }
    var showNotificationDialog by rememberSaveable { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        missing = AppPermissions.missingRuntime(context)
        notificationAccess = AppPermissions.notificationAccessGranted(context)
        if (!notificationAccess) showNotificationDialog = true
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    resumed = true
                    missing = AppPermissions.missingRuntime(context)
                    notificationAccess = AppPermissions.notificationAccessGranted(context)
                    if (notificationAccess) CarNotificationListener.rebind(context)
                }
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumed, missing, requestNonce) {
        if (!resumed) return@LaunchedEffect
        if (requestNonce > handledNonce) {
            handledNonce = requestNonce
            autoAsked = false
        }
        if (autoAsked) return@LaunchedEffect
        autoAsked = true
        if (missing.isNotEmpty()) {
            launcher.launch(missing.toTypedArray())
        } else if (!notificationAccess) {
            showNotificationDialog = true
        }
    }

    content()

    if (showNotificationDialog && !notificationAccess) {
        AlertDialog(
            onDismissRequest = { showNotificationDialog = false },
            title = { Text(stringResource(R.string.permission_notification_access_title)) },
            text = { Text(stringResource(R.string.permission_notification_access_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showNotificationDialog = false
                    AppPermissions.openNotificationAccess(context)
                }) { Text(stringResource(R.string.permission_notification_access_open)) }
            },
            dismissButton = {
                TextButton(onClick = { showNotificationDialog = false }) {
                    Text(stringResource(R.string.permission_later))
                }
            },
        )
    }
}
