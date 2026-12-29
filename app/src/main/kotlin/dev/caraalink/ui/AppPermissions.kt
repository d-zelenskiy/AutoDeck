package dev.caraalink.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import dev.caraalink.R
import dev.caraalink.carapp.fauto.notify.CarNotificationListener

/**
 * One place for the runtime permissions and special accesses the standalone car shell uses:
 * F-Auto's car UI needs calls/contacts/calendar/Bluetooth/notifications in addition to the
 * Android Auto setup permissions, plus notification-listener access for messages and media.
 */
object AppPermissions {
    /** All runtime permissions to ask for in one batch, matching F-Auto's setup list. */
    fun runtimePermissions(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
        add(Manifest.permission.CALL_PHONE)
        add(Manifest.permission.ANSWER_PHONE_CALLS)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.READ_CALENDAR)
    }

    /** Runtime permissions from [runtimePermissions] that are not granted yet. */
    fun missingRuntime(context: Context): List<String> {
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val locationGranted = coarse || fine
        return runtimePermissions().filter { permission ->
            when (permission) {
                // "Approximate" on Android 12+ grants only COARSE: that is a valid choice for the car UI.
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION -> !locationGranted
                else -> context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
            }
        }
    }

    fun allRuntimeGranted(context: Context): Boolean = missingRuntime(context).isEmpty()

    fun notificationsEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Runtime permissions granted and our own notifications are not disabled by the user. */
    fun permissionsGranted(context: Context): Boolean =
        allRuntimeGranted(context) && notificationsEnabled(context)

    fun notificationAccessGranted(context: Context): Boolean =
        CarNotificationListener.accessGranted(context)

    fun allGranted(context: Context): Boolean = permissionsGranted(context) && notificationAccessGranted(context)

    /** Opens the system screen where notification-listener access for AutoDeck is enabled. */
    fun openNotificationAccess(context: Context): Boolean {
        val component = ComponentName(context, CarNotificationListener::class.java)
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()),
                )
            }
            add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        return startFirst(context, intents) || openAppDetails(context)
    }

    fun openAppDetails(context: Context): Boolean = openAppDetails(context, context.packageName)

    /** Opens the system app-details screen for [packageName] (on the phone display). */
    fun openAppDetails(context: Context, packageName: String): Boolean =
        startFirst(
            context,
            listOf(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            ),
        )

    private fun startFirst(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            val launch = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = runCatching {
                context.startActivity(launch)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        Toast.makeText(context, R.string.setup_nothing_to_open, Toast.LENGTH_SHORT).show()
        return false
    }
}
