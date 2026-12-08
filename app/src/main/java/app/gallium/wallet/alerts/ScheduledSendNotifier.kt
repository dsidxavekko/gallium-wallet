package app.gallium.wallet.alerts

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.gallium.wallet.MainActivity
import app.gallium.wallet.R
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.ui.R as CoreUiR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Time to send a payment". Tapping it opens Send with that transfer filled in; nothing is sent until the person
 * confirms. No amount, name or address: Android shows the full notification on the lock screen when the person's
 * setting is "show all content", so nothing in it may be private.
 */
@Singleton
class ScheduledSendNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private fun allowed(): Boolean = canNotify(context, CHANNEL)

    /** False if it could not be shown (notifications off or the channel muted): the reminder is then tried again later. */
    @SuppressLint("MissingPermission") // checked in allowed()
    fun show(transfer: ScheduledTransfer): Boolean {
        if (!allowed()) return false
        ensureChannel()
        val open = PendingIntent.getActivity(
            context,
            0,
            openIntent(context, transfer.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.getString(R.string.scheduled_alert_title)
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_schedule)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.scheduled_alert_text))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_schedule)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.scheduled_alert_text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // Tagged with the full id: two transfers never share a notification, whatever their ids hash to.
        NotificationManagerCompat.from(context).notify(transfer.id, NOTIFICATION_ID, notification)
        return true
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.scheduled_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    internal companion object {
        private const val CHANNEL = "scheduled_send"
        private const val NOTIFICATION_ID = 3

        /**
         * Opens Send for transfer [id]. The identifier makes each transfer's intent its own: Android matches pending
         * intents without their extras, so two reminders sharing one would open the same transfer.
         */
        fun openIntent(context: Context, id: String): Intent =
            Intent(context, MainActivity::class.java)
                .setIdentifier("scheduled/$id")
                .putExtra(MainActivity.EXTRA_SCHEDULED_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
