package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.ExplorerPage
import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.ExplorerApi
import app.gallium.wallet.core.chain.ExplorerTokenTransfer
import app.gallium.wallet.core.chain.ExplorerTx
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.UnavailableCallExplainApi
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.chain.UnavailableInboxApi
import app.gallium.wallet.core.crypto.NoteReader
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Sealer
import java.io.File
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailsNoteTest : DetailsViewModelTestBase() {

    @Test
    fun theNoteOfAReceivedTokenTheNodeForgotIsReadFromTheExplorerAndKept() = test {
        val hash = "0x" + "11".repeat(32)
        val note = byteArrayOf(0x47, 0x4e, 0x01) + ByteArray(125)
        val eurc = network.tokenOf(Asset.EURC)
        val call = Erc20.transfer(owner, BigInteger.ONE) + note
        val explorer = object : ExplorerApi by UnavailableExplorerApi {
            override suspend fun transactions(address: app.gallium.wallet.core.crypto.EvmAddress) = emptyList<ExplorerTx>()

            override suspend fun sentTransactions(address: app.gallium.wallet.core.crypto.EvmAddress) =
                if (address != friend) emptyList() else listOf(
                    ExplorerTx(hash, friend, eurc, TokenAmount.zero(18), call, TokenAmount.zero(18), false, 1_000, null),
                )

            override suspend fun tokenTransfers(address: app.gallium.wallet.core.crypto.EvmAddress) =
                listOf(ExplorerTokenTransfer(hash, friend, owner, eurc, "EURC", 6, BigInteger.ONE, 1_000))

            override suspend fun transactionsPage(address: app.gallium.wallet.core.crypto.EvmAddress, sentOnly: Boolean, cursor: String?) =
                ExplorerPage(if (sentOnly) sentTransactions(address) else transactions(address), next = null)

            override suspend fun tokenTransfersPage(address: app.gallium.wallet.core.crypto.EvmAddress, cursor: String?) =
                ExplorerPage(tokenTransfers(address), next = null)
        }
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val cache = File.createTempFile("history", ".enc").also { it.delete(); it.deleteOnExit() }
        val vault = Vault()
        val repository = ActivityRepository(vault, explorer, network, cache, identity, { 0L }, dispatcher)
        repository.refresh(force = true)
        testScheduler.runCurrent()

        // The node no longer knows the transaction (ChainRpc's default).
        ActivityDetailsViewModel(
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
        testScheduler.advanceUntilIdle()

        assertEquals(Hex.encode(note), repository.find(hash)?.note)
    }
}
