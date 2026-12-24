package app.gallium.wallet

import app.gallium.wallet.core.data.WalletProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class DecoyPrivacyTest {

    private var cancelled = 0
    private var hidden = 0
    private var realOpen = true
    private var decoy = false
    private val privacy = DecoyPrivacy({ cancelled++ }, { realOpen }, { decoy }, { hidden++ })

    @Test
    fun openingTheDecoyCancelsPostedNotifications() {
        privacy.walletOpened(WalletProfile.REAL)
        assertEquals(0, cancelled)
        privacy.walletOpened(WalletProfile.DECOY)
        assertEquals(1, cancelled)
    }

    @Test
    fun aNewDecoyHidesTheWidgetOnce() {
        privacy.check()
        decoy = true
        privacy.check()
        privacy.check()

        assertEquals(1, hidden)
    }

    @Test
    fun aDecoyThatWasThereAlreadyLeavesTheWidgetAlone() {
        decoy = true
        privacy.check()

        assertEquals(0, hidden)
    }

    @Test
    fun theLockedAppAndTheDecoyItselfSayNothing() {
        decoy = true
        privacy.check()
        // Inside the decoy, "is there a decoy" is answered with no.
        realOpen = false
        decoy = false
        privacy.check()
        realOpen = true
        decoy = true
        privacy.check()

        assertEquals(0, hidden)
    }
}
