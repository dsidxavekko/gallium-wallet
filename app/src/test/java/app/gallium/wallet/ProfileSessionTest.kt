package app.gallium.wallet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.gallium.wallet.core.data.WalletProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSessionTest {

    private class Screen : ViewModel() {
        var cleared = false

        public override fun onCleared() {
            cleared = true
        }
    }

    private val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = Screen() as T
    }

    private fun screenOf(generation: ProfileSession.Generation) =
        ViewModelProvider.create(generation, factory)[Screen::class.java]

    @Test
    fun theSameProfileKeepsTheSameGeneration() {
        val session = ProfileSession(WalletProfile.REAL)
        val first = session.generationFor(WalletProfile.REAL)
        assertSame(first, session.generationFor(WalletProfile.REAL))
        assertEquals(0, first.number)
    }

    @Test
    fun anotherProfileStartsANewGenerationWithItsOwnViewModels() {
        val session = ProfileSession(WalletProfile.REAL)
        val real = session.generationFor(WalletProfile.REAL)
        val realScreen = screenOf(real)
        val decoy = session.generationFor(WalletProfile.DECOY)
        assertEquals(1, decoy.number)
        assertNotSame(realScreen, screenOf(decoy))
        assertNotSame(real.viewModelStore, decoy.viewModelStore)
    }

    @Test
    fun releasingAGenerationClearsItsViewModels() {
        val session = ProfileSession(WalletProfile.REAL)
        val real = session.generationFor(WalletProfile.REAL)
        val realScreen = screenOf(real)
        val decoy = session.generationFor(WalletProfile.DECOY)
        val decoyScreen = screenOf(decoy)
        assertFalse(real.released)
        session.release(real)
        assertTrue(real.released)
        assertTrue(realScreen.cleared)
        assertFalse(decoyScreen.cleared)
    }

    @Test
    fun switchingBackGivesAFreshGenerationNotTheOldOne() {
        val session = ProfileSession(WalletProfile.REAL)
        val first = session.generationFor(WalletProfile.REAL)
        val firstScreen = screenOf(first)
        session.generationFor(WalletProfile.DECOY)
        val again = session.generationFor(WalletProfile.REAL)
        assertEquals(2, again.number)
        assertNotSame(firstScreen, screenOf(again))
    }
}
