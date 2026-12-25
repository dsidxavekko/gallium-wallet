package app.gallium.wallet.alerts

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.gallium.wallet.MainActivity
import app.gallium.wallet.R
import app.gallium.wallet.core.data.Received
import app.gallium.wallet.core.ui.R as CoreUiR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Says money arrived, never how much or from whom: Android shows the full notification on the lock screen when the
 * person's setting is "show all content", so nothing in it may be private. The app shows the amount once opened.
 */
@Singleton
class IncomingMoneyNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    /** True if the app may post notifications now (Android 13+ asks; the person may also mute the channel). */
    fun allowed(): Boolean = canNotify(context, CHANNEL)

    /** True if the person was told (nothing to tell counts as told); false if notifications are off or muted. */
    @SuppressLint("MissingPermission") // checked in allowed()
    fun show(received: List<Received>): Boolean {
        if (received.isEmpty()) return true
        if (!allowed()) return false
        ensureChannel()
        val text = context.getString(R.string.alert_incoming_text)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_HISTORY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_receive)
            .setContentTitle(context.getString(R.string.alert_incoming_title))
            .setContentText(text)
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_receive)
            .setContentTitle(context.getString(R.string.alert_incoming_title))
            .setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.alert_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL = "incoming_money"
        const val NOTIFICATION_ID = 1
    }
}
