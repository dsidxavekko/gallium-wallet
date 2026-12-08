package app.gallium.wallet.alerts

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * True if a notification on [channel] would reach the person now: the permission is granted (Android 13+ asks),
 * notifications are on for the app, and the channel is not muted. A channel not created yet counts as on.
 */
internal fun canNotify(context: Context, channel: String): Boolean {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val manager = NotificationManagerCompat.from(context)
    if (!granted || !manager.areNotificationsEnabled()) return false
    return manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
}
