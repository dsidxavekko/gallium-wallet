package app.gallium.wallet

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchRulesTest {

    @Test
    fun anIntentReplayedFromRecentsIsRecognised() {
        assertTrue(LaunchRules.replayedFromRecents(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY or Intent.FLAG_ACTIVITY_NEW_TASK))
        assertFalse(LaunchRules.replayedFromRecents(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun aTapOnTheLockScreenIsKeptEvenIfTheDecoyWasOpenLast() {
        assertTrue(LaunchRules.keepsWalletTap(decoyWasOpenLast = true, locked = true))
        assertTrue(LaunchRules.keepsWalletTap(decoyWasOpenLast = false, locked = false))
        assertFalse(LaunchRules.keepsWalletTap(decoyWasOpenLast = true, locked = false))
    }

    @Test
    fun onboardingGivesWayOnlyIfItsWalletWasAlreadyThere() {
        assertTrue(LaunchRules.staleOnboarding(startedWithWallet = true, onOnboarding = true))
        // The wallet was saved a moment ago and onboarding still has a step to show.
        assertFalse(LaunchRules.staleOnboarding(startedWithWallet = false, onOnboarding = true))
        assertFalse(LaunchRules.staleOnboarding(startedWithWallet = true, onOnboarding = false))
    }

    @Test
    fun aSecondTapDoesNotCloseTheScreenUnderneath() {
        assertTrue(LaunchRules.mayClose(onTop = "backup", asking = "backup"))
        assertFalse(LaunchRules.mayClose(onTop = "settings", asking = "backup"))
    }
}
