package app.gallium.wallet.feature.history

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.UnavailableCallExplainApi
import app.gallium.wallet.core.chain.UnavailableInboxApi
import app.gallium.wallet.core.crypto.NoteReader
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Sealer
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The details screen after the app's process was ended: the history is not in memory and is read again. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailsReloadTest : DetailsViewModelTestBase() {

    /** A details screen over a fresh repository that has not loaded anything yet, as after a process restart. */
    private fun TestScope.restored(hash: String): ActivityDetailsViewModel {
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val cache = File.createTempFile("history", ".enc").also { it.delete(); tempFiles += it }
        val vault = Vault()
        val repository = ActivityRepository(vault, Explorer(), network, cache, identity, { NOW }, dispatcher)
        return ActivityDetailsViewModel(
            savedState = SavedStateHandle(mapOf(ActivityDetailsViewModel.HASH_ARG to hash)),
            repository = repository,
            contactBook = Contacts(),
            network = network,
            seedVault = vault,
            noteReader = object : NoteReader {
                override fun read(phrase: SeedPhrase, payload: ByteArray): String? = null
            },
            paymentNotes = Notes(),
            rpc = Rpc(),
            callExplain = UnavailableCallExplainApi,
            inbox = UnavailableInboxApi,
        )
    }

    @Test
    fun aKnownActivityIsFoundAgainSoTheScreenReopens() = test {
        val vm = restored(sent)
        assertNull(vm.activity)
        assertEquals(DetailsLookup.Loading, vm.lookup.value)
        testScheduler.advanceUntilIdle()
        assertEquals(DetailsLookup.Found, vm.lookup.value)
    }

    @Test
    fun anUnknownActivityClosesTheScreenInsteadOfShowingNothing() = test {
        val vm = restored("0x" + "99".repeat(32))
        testScheduler.advanceUntilIdle()
        assertEquals(DetailsLookup.Gone, vm.lookup.value)
    }

    @Test
    fun anActivityInMemoryNeedsNoLookup() = test {
        assertEquals(DetailsLookup.Found, viewModel(sent).lookup.value)
    }

    private companion object {
        /** A clock well past the repository's pause between explorer loads, as in a freshly started process. */
        const val NOW = 1_000_000_000L
    }
}
