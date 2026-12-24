package app.gallium.wallet

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.data.WalletProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSessionTest {

    private val saved = SavedStateHandle()
    private val session = ProfileSession(saved)

    private fun ProfileSession.open(profile: WalletProfile) = generationFor(profile) { true }

    @Test
    fun theSameWalletKeepsItsScreens() {
        val first = session.open(WalletProfile.REAL)
        // A rotation or a lock: the screens are built again for the same wallet.
        assertSame(first, session.open(WalletProfile.REAL))
        session.releaseReplaced()

        assertFalse(first.released)
    }

    @Test
    fun aChangeOfWalletBeginsAFreshGenerationAndReleasesThePreviousOne() {
        val real = session.open(WalletProfile.REAL)
        val decoy = session.open(WalletProfile.DECOY)

        assertNotSame(real.viewModelStore, decoy.viewModelStore)
        assertNotEquals(real.id, decoy.id)
        // Not before its screens have left.
        assertFalse(real.released)
        session.releaseReplaced()
        assertTrue(real.released)
        assertFalse(decoy.released)
        assertTrue(real.id in session.droppedIds())
    }

    @Test
    fun goingBackNeverReusesAnEarlierGeneration() {
        val first = session.open(WalletProfile.REAL)
        session.open(WalletProfile.DECOY)
        val again = session.open(WalletProfile.REAL)

        assertNotSame(first, again)
        assertNotEquals(first.id, again.id)
    }

    @Test
    fun theEndOfTheActivityReleasesEverything() {
        val real = session.open(WalletProfile.REAL)
        val decoy = session.open(WalletProfile.DECOY)

        // What the activity's store does when the activity is finished for good.
        session.onCleared()

        assertTrue(real.released)
        assertTrue(decoy.released)
    }

    @Test
    fun afterTheProcessEndedTheSameWalletTakesUpItsSavedState() {
        val before = session.open(WalletProfile.REAL)

        val restored = ProfileSession(saved)
        val after = restored.open(WalletProfile.REAL)

        assertEquals(before.id, after.id)
        assertEquals(emptyList<String>(), restored.droppedIds())
    }

    @Test
    fun afterTheProcessEndedTheOtherWalletNeverClaimsTheSavedState() {
        for ((left, opened) in listOf(WalletProfile.REAL to WalletProfile.DECOY, WalletProfile.DECOY to WalletProfile.REAL)) {
            val handle = SavedStateHandle()
            val before = ProfileSession(handle).open(left)

            val restored = ProfileSession(handle)
            val after = restored.open(opened)

            assertNotEquals(before.id, after.id)
            assertEquals(listOf(before.id), restored.droppedIds())
        }
    }

    @Test
    fun whetherThereWasAWalletIsRememberedFromTheStartOfTheScreens() {
        val onboarding = session.generationFor(WalletProfile.REAL) { false }
        // The wallet is saved during onboarding; a rotation must not change the answer.
        assertSame(onboarding, session.generationFor(WalletProfile.REAL) { true })
        assertFalse(onboarding.startedWithWallet)
    }
}
