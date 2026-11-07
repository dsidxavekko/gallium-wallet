package app.gallium.wallet.alerts

import android.Manifest
import android.annotation.SuppressLint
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
import app.gallium.wallet.core.data.Received
import app.gallium.wallet.core.ui.R as CoreUiR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Shows "You received $12.50". The amount stays off the lock screen: a locked phone only says money came. */
@Singleton
class IncomingMoneyNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    /** True if the app may post notifications now (Android 13+ asks; the person may also mute the channel). */
    fun allowed(): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission") // checked in allowed()
    fun show(received: List<Received>) {
        if (received.isEmpty() || !allowed()) return
        ensureChannel()
        val amounts = received.joinToString(", ") { AssetFormat.amount(it.asset, it.amount) }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_receive)
            .setContentTitle(context.getString(R.string.alert_incoming_title))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_receive)
            .setContentTitle(context.getString(R.string.alert_incoming_title))
            .setContentText(context.getString(R.string.alert_incoming_text, amounts))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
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
