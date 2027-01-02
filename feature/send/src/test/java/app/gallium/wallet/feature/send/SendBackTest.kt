package app.gallium.wallet.feature.send

import android.content.ComponentName
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.TokenInspector
import app.gallium.wallet.core.chain.TokenReader
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransactionSimulator
import app.gallium.wallet.core.chain.UnavailableExplorerApi
import app.gallium.wallet.core.crypto.Eip1559Transaction
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.crypto.TransactionSigner
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.TransactionSender
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.ui.theme.GalliumTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Who handles Back in Send: on the first step the nav host does, so the screen follows the finger; on every later step
 * Send does, so a payment in progress is never closed by it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = PHONE)
class SendBackTest {

    // The Compose rule starts an activity (a fragment one, for the biometric prompt), which a library module's test manifest does not declare.
    @get:Rule(order = 0)
    val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app.packageName, FragmentActivity::class.java.name))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<FragmentActivity>()

    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = false)

    private fun viewModel(): SendViewModel {
        val rpc = FundedRpc(network)
        val vault = FakeVault(owner)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction = error("unused")
        }
        val cache = File.createTempFile("history", ".enc").also { it.deleteOnExit() }
        val vm = SendViewModel(
            savedState = SavedStateHandle(),
            seedVault = vault,
            rpc = rpc,
            balances = AssetBalances(rpc),
            planner = TransactionPlanner(rpc),
            previewer = TransactionPreviewer(network, TransactionSimulator(rpc), TokenReader(rpc), UnavailableExplorerApi, TokenInspector(network, rpc, UnavailableExplorerApi)),
            sender = TransactionSender(signer, rpc) { },
            contactBook = FakeContacts(),
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, Dispatchers.Unconfined),
            scheduledTransfers = FakeScheduled(),
            noteRecipients = NoteRecipients(rpc, UnavailableExplorerApi, network),
            paymentNotes = FakeNotes(),
            addressRiskApi = ControlledRiskApi(isAvailable = false),
            settings = FakeSettings(),
        )
        return vm
    }

    @Test
    fun onlyTheFirstStepLeavesBackToTheNavHost() {
        val vm = viewModel()
        var closed = 0
        lateinit var back: OnBackPressedDispatcher
        compose.setContent {
            val owner = checkNotNull(LocalOnBackPressedDispatcherOwner.current)
            SideEffect { back = owner.onBackPressedDispatcher }
            GalliumTheme { SendScreen(onClose = { closed++ }, viewModel = vm) }
        }
        compose.waitForIdle()
        assertFalse("the first step leaves Back alone", back.hasEnabledCallbacks())

        compose.runOnIdle {
            vm.onRecipientChanged(alice.checksummed)
            vm.onRecipientContinue()
        }
        compose.waitUntil { vm.step.value is SendStep.Amount }
        compose.waitForIdle()
        assertTrue("the amount step handles Back", back.hasEnabledCallbacks())

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(alice.checksummed, (vm.step.value as SendStep.Recipient).let { it.text })
        assertEquals("Send stays open", 0, closed)
        assertFalse("back on the first step", back.hasEnabledCallbacks())
    }
}
