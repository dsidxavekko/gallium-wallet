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
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.Suspicion
import app.gallium.wallet.core.ui.R as CoreUiR
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Warns about something the person may not have done: what kind of thing, never an amount. Android shows the full
 * notification on the lock screen when the person's setting is "show all content", so nothing in it may be private;
 * a locked phone with "hide sensitive content" only says "possible problem".
 */
@Singleton
class SuspiciousActivityNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val network: ArcNetwork,
) {

    /** True if the app may post notifications now (Android 13+ asks; the person may also mute the channel). */
    fun allowed(): Boolean = canNotify(context, CHANNEL)

    /** True if the person was told (nothing to tell counts as told); false if notifications are off or muted. */
    @SuppressLint("MissingPermission") // checked in allowed()
    fun show(found: List<Suspicion>): Boolean {
        if (found.isEmpty()) return true
        if (!allowed()) return false
        ensureChannel()
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).setAction(screenFor(found.first())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_warning)
            .setContentTitle(context.getString(R.string.alert_suspicious_public_title))
            .build()
        val details = found.joinToString("\n") { line(it) }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(CoreUiR.drawable.ic_warning)
            .setContentTitle(context.getString(title(found.first())))
            .setContentText(line(found.first()))
            .setStyle(NotificationCompat.BigTextStyle().bigText(details))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    /** The first one is the worst, so it names the notification. */
    private fun title(suspicion: Suspicion): Int = when (suspicion) {
        Suspicion.UnknownTransaction -> R.string.alert_suspicious_unknown_title
        is Suspicion.MoneyLeft -> R.string.alert_suspicious_money_title
        is Suspicion.NewPermission -> R.string.alert_suspicious_permission_title
    }

    /** Where a tap leads: to the list that shows what happened. */
    private fun screenFor(suspicion: Suspicion): String = when (suspicion) {
        Suspicion.UnknownTransaction, is Suspicion.MoneyLeft -> MainActivity.ACTION_OPEN_HISTORY
        is Suspicion.NewPermission -> MainActivity.ACTION_OPEN_PERMISSIONS
    }

    private fun line(suspicion: Suspicion): String = when (suspicion) {
        Suspicion.UnknownTransaction -> context.getString(R.string.alert_suspicious_unknown_text)
        is Suspicion.MoneyLeft -> context.getString(R.string.alert_suspicious_money_text)
        is Suspicion.NewPermission -> {
            val token = network.assetOf(suspicion.token)?.symbol ?: context.getString(R.string.alert_suspicious_token_other)
            context.getString(
                if (suspicion.unlimited) R.string.alert_suspicious_permission_all else R.string.alert_suspicious_permission_some,
                token,
            )
        }
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL,
            context.getString(R.string.alert_suspicious_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private companion object {
        const val CHANNEL = "suspicious_activity"
        const val NOTIFICATION_ID = 2
    }
}
