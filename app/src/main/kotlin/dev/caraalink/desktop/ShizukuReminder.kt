package dev.caraalink.desktop

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.caraalink.MainActivity
import dev.caraalink.R
import dev.caraalink.settings.AppSettings

/**
 * Wireless debugging turns off when the phone restarts, which the car doesn't have Wi-Fi for.
 * Right after a restart, while the driver is likely still at home, remind them to turn it on.
 * Only for drivers who have used car apps.
 */
class ShizukuReminder : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!AppSettings.usedCarApps(context)) return
        if (!DirectAdb.paired(context)) return
        notify(context)
    }

    companion object {
        private const val CHANNEL_ID = "car_apps"
        private const val NOTIFICATION_ID = 7

        fun notify(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.settings_desktop), NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_bridge)
                .setContentTitle(context.getString(R.string.shizuku_reminder_title))
                .setContentText(context.getString(R.string.shizuku_reminder_body))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.shizuku_reminder_body)))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(NOTIFICATION_ID, n) }
        }
    }
}
