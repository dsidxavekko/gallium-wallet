package app.gallium.wallet.widget

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetStoreTest {
    private val dir: File = Files.createTempDirectory("widget").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "widget.preferences_pb") }
    private val store = WidgetStore { dataStore }

    @After
    fun cleanUp() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Test
    fun theEyeHidesTheNumberButKeepsIt() = runBlocking {
        store.save(CHAIN, "$12.50", now = 1_000)
        store.toggleHidden()
        // Dots on the widget, not the "not loaded yet" placeholder: the balance is still there.
        assertEquals(WidgetState(balance = "$12.50", updatedAt = 1_000, hidden = true), store.state(CHAIN).first())
        store.toggleHidden()
        assertEquals(WidgetState(balance = "$12.50", updatedAt = 1_000, hidden = false), store.state(CHAIN).first())
    }

    @Test
    fun aBalanceOfTheOtherNetworkIsNotShown() = runBlocking {
        store.save(CHAIN, "$12.50", now = 1_000)
        assertNull(store.state(OTHER_CHAIN).first().balance)
    }

    @Test
    fun removingTheLastWidgetForgetsTheBalanceButNotTheEye() = runBlocking {
        store.save(CHAIN, "$12.50", now = 1_000)
        store.toggleHidden()
        store.forgetBalance()
        assertEquals(WidgetState(balance = null, updatedAt = 0, hidden = true), store.state(CHAIN).first())
    }

    @Test
    fun anOlderDecoyHidesTheNumberOnceAndTheEyeWinsAfterwards() = runBlocking {
        store.hideOnce(true)
        assertEquals(true, store.state(CHAIN).first().hidden)
        store.toggleHidden()
        store.hideOnce(true)
        assertEquals(false, store.state(CHAIN).first().hidden)
    }

    @Test
    fun theMarkIsTheSameWithoutADecoy() = runBlocking {
        store.hideOnce(false)
        assertEquals(false, store.state(CHAIN).first().hidden)
        assertEquals(setOf("asked"), dataStore.data.first().asMap().keys.map { it.name }.toSet())
    }


    @Test
    fun hidingTwiceStaysHiddenUntilTheEye() = runBlocking {
        store.save(CHAIN, "$12.50", now = 1_000)
        store.hide()
        store.hide()
        assertEquals(true, store.state(CHAIN).first().hidden)
        store.toggleHidden()
        assertEquals(false, store.state(CHAIN).first().hidden)
    }

    private companion object {
        const val CHAIN = 5042002L
        const val OTHER_CHAIN = 5042L
    }
}
