package app.gallium.wallet.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.gallium.wallet.MainActivity
import app.gallium.wallet.R
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.shortAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Time to send $50.00 to Anna". Tapping it opens Send with that transfer filled in; nothing is sent until the
 * person confirms. The amount and name stay off the lock screen.
 */
@Singleton
class ScheduledSendNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private fun allowed(): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission") // checked in allowed()
    fun show(transfer: ScheduledTransfer, recipientName: String?) {
        if (!allowed()) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            context,
            // One request code per transfer, so two reminders keep their own extras.
            transfer.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCHEDULED_ID, transfer.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.getString(R.string.scheduled_alert_title)
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_schedule)
            .setContentTitle(title)
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_schedule)
            .setContentTitle(title)
            .setContentText(
                context.getString(
                    R.string.scheduled_alert_text,
                    AssetFormat.amount(transfer.asset, transfer.amount),
                    recipientName ?: shortAddress(transfer.to),
                ),
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(transfer.id.hashCode(), notification)
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.scheduled_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL = "scheduled_send"
    }
}
