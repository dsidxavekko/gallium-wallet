package app.gallium.wallet

import android.content.Intent

/** The activity's decisions about what it was started with, kept apart from it so they can be tested. */
internal object LaunchRules {

    /**
     * True when the activity was opened again from Recents. The system then hands over the intent that started the
     * task long ago, so its payment link or reminder was already dealt with.
     */
    fun replayedFromRecents(flags: Int): Boolean = flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

    /**
     * Whether a tap on a widget button or a reminder is kept. Both belong to the real wallet: in an open decoy they are
     * dropped, but on the lock screen the PIN has yet to say which wallet opens, whichever was open before.
     */
    fun keepsWalletTap(decoyWasOpenLast: Boolean, locked: Boolean): Boolean = locked || !decoyWasOpenLast

    /** Onboarding restored from saved state although its wallet is already stored: it must give way to Home. */
    fun staleOnboarding(startedWithWallet: Boolean, onOnboarding: Boolean): Boolean = startedWithWallet && onOnboarding

    /** Back or Done closes a screen only while it is on top, so a double tap can't close the one underneath too. */
    fun mayClose(onTop: String?, asking: String): Boolean = onTop == asking
}
