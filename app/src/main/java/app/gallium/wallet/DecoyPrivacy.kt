package app.gallium.wallet

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.WalletProfile
import app.gallium.wallet.widget.WidgetUpdater
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps what is outside the app from showing the real wallet to someone looking at the decoy.
 *
 * Nothing about it is written down: that a decoy was created is noticed only as a change seen within this run of the
 * app, and the only things left behind are the widget's ordinary hide switch and a mark that every install gets, with
 * or without a decoy ([hideWidgetOnce], for a decoy made before the widget was hidden by itself).
 */
@Singleton
class DecoyPrivacy internal constructor(
    private val cancelNotifications: () -> Unit,
    private val realWalletOpen: () -> Boolean,
    private val decoyExists: () -> Boolean,
    private val hideWidget: () -> Unit,
    private val hideWidgetOnce: (Boolean) -> Unit,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        active: ActiveProfile,
        lock: AppLock,
        wallet: DecoyWallet,
        widget: WidgetUpdater,
    ) : this(
        { NotificationManagerCompat.from(context).cancelAll() },
        { !lock.locked.value && !active.isDecoy },
        wallet::hasDecoy,
        widget::hideBalance,
        widget::hideBalanceOnce,
    )

    private var existed: Boolean? = null

    /** Called before the screens of [profile] are shown. Notifications already posted are about the real wallet. */
    fun walletOpened(profile: WalletProfile) {
        if (profile == WalletProfile.DECOY) cancelNotifications()
    }

    /**
     * Looks whether a decoy has just been created, and if so hides the balance on the widget, once: the person can
     * show it again with the eye. The first look of a run also passes on whether there is a decoy already, which counts
     * once per install. Cheap enough to call on every touch. Only the open real wallet can tell.
     */
    fun check() {
        if (!realWalletOpen()) return
        val exists = decoyExists()
        when (existed) {
            null -> hideWidgetOnce(exists)
            false -> if (exists) hideWidget()
            true -> Unit
        }
        existed = exists
    }
}
