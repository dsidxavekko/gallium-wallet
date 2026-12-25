package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.TokenAmount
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
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Sealer
import app.gallium.wallet.core.data.TransactionSender
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The address and amount steps of [SendViewModel] against a funded fake node: the zero address, warnings from scanned
 * codes, amounts finer than a person types, the balance read again before review, and a Send restored after the
 * system closed the app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendAmountTest {

    private val dispatcher = StandardTestDispatcher()
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val network = ArcNetwork.TESTNET.copy(explorerApiAvailable = false)
    private val tempFiles = mutableListOf<File>()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { it.delete() }
    }

    /** A funded node whose USDC balance the test can change between reads. */
    private class Node(network: ArcNetwork) : ChainRpc by FundedRpc(network) {
        var balance = TokenAmount(BigInteger.TEN.pow(20), 18)
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = balance
    }

    private fun viewModel(node: Node = Node(network), saved: SavedStateHandle = SavedStateHandle()): SendViewModel {
        val vault = FakeVault(owner)
        val identity = object : Sealer {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val signer = object : TransactionSigner {
            override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction = error("unused")
        }
        val cache = File.createTempFile("history", ".enc").also(tempFiles::add)
        val vm = SendViewModel(
            savedState = saved,
            seedVault = vault,
            rpc = node,
            balances = AssetBalances(node),
            planner = TransactionPlanner(node),
            previewer = TransactionPreviewer(network, TransactionSimulator(node), TokenReader(node), UnavailableExplorerApi, TokenInspector(network, node, UnavailableExplorerApi)),
            sender = TransactionSender(signer, node) { },
            contactBook = FakeContacts(),
            history = ActivityRepository(vault, UnavailableExplorerApi, network, cache, identity, { 0L }, dispatcher),
            scheduledTransfers = FakeScheduled(),
            noteRecipients = NoteRecipients(node, UnavailableExplorerApi, network),
            paymentNotes = FakeNotes(),
            addressRiskApi = ControlledRiskApi(isAvailable = false),
            profile = ActiveProfile(),
            settings = FakeSettings(),
        )
        dispatcher.scheduler.runCurrent()
        return vm
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) { body() }

    private fun TestScope.toAmount(vm: SendViewModel) {
        vm.onRecipientContinue()
        runCurrent()
        assertTrue(vm.step.value is SendStep.Amount)
    }

    private fun TestScope.toReview(vm: SendViewModel): SendStep.Review {
        vm.onAmountContinue()
        runCurrent()
        return vm.step.value as SendStep.Review
    }

    @Test
    fun theZeroAddressIsBlocked() = test {
        val vm = viewModel()
        vm.onRecipientChanged("0x0000000000000000000000000000000000000000")
        val step = vm.step.value as SendStep.Recipient
        assertEquals(RecipientCheck.ZeroAddress, step.check)
        assertFalse(step.canContinue)
        vm.onRecipientContinue()
        assertTrue(vm.step.value is SendStep.Recipient)
    }

    @Test
    fun aWalletLinkForAnotherCoinIsWarnedAbout() = test {
        val vm = viewModel()
        vm.onScanned("https://link.trustwallet.com/send?asset=c60&address=${alice.checksummed}&amount=1")
        assertEquals(ScanNote.OtherToken, (vm.step.value as SendStep.Recipient).scanNote)
    }


    @Test
    fun aCodeForAnotherNetworkIsStillWarnedAboutOnTheReview() = test {
        val vm = viewModel()
        vm.onScanned("ethereum:${alice.checksummed}@5042")
        assertEquals(ScanNote.OtherNetwork(5042), (vm.step.value as SendStep.Recipient).scanNote)
        // Editing the field without changing the address keeps the warning.
        vm.onRecipientChanged(alice.checksummed)
        assertEquals(ScanNote.OtherNetwork(5042), (vm.step.value as SendStep.Recipient).scanNote)
        toAmount(vm)
        assertEquals(ScanNote.OtherNetwork(5042), (vm.step.value as SendStep.Amount).scanNote)
        vm.onAmountChanged("1")
        assertEquals(ScanNote.OtherNetwork(5042), toReview(vm).scanNote)
        // Back to the address: still there.
        vm.onBack()
        vm.onBack()
        assertEquals(ScanNote.OtherNetwork(5042), (vm.step.value as SendStep.Recipient).scanNote)
        // Another address: the warning was about the code's address only.
        vm.onRecipientChanged(owner.checksummed)
        assertEquals(null, (vm.step.value as SendStep.Recipient).scanNote)
    }

    @Test
    fun anAmountFinerThanAMillionthIsSentExactly() = test {
        val vm = viewModel()
        // 10^6 wei = 0.000000000001 USDC: before, the field showed "0" and Continue said "zero".
        vm.onScanned("ethereum:${alice.checksummed}@${network.chainId}?value=1000000")
        toAmount(vm)
        assertEquals("0.000000000001", (vm.step.value as SendStep.Amount).text)
        val review = toReview(vm)
        assertEquals(BigInteger.valueOf(1_000_000), review.amount.units)
        assertEquals(BigInteger.valueOf(1_000_000), review.quote.value.units)
    }

    @Test
    fun maxShowsEveryDigitThatIsSent() = test {
        val node = Node(network)
        node.balance = TokenAmount(BigInteger.TEN.pow(18) + BigInteger.ONE.shiftLeft(60), 18)
        val vm = viewModel(node)
        vm.onRecipientChanged(alice.checksummed)
        toAmount(vm)
        vm.onMax()
        runCurrent()
        val text = (vm.step.value as SendStep.Amount).text
        val review = toReview(vm)
        // The field names the signed value exactly, and value + most fee is the whole balance.
        assertEquals(TokenAmount.parse(text, 18), review.amount)
        assertEquals(node.balance, review.quote.maxTotal)
    }

    @Test
    fun maxIsMeasuredAgainWhenTheBalanceChangedMeanwhile() = test {
        val node = Node(network)
        val vm = viewModel(node)
        vm.onRecipientChanged(alice.checksummed)
        toAmount(vm)
        vm.onMax()
        runCurrent()
        // A payment from elsewhere left less: "Max" now means less, not a refusal after the PIN.
        node.balance = TokenAmount(BigInteger.TEN.pow(19), 18)
        val review = toReview(vm)
        assertEquals(node.balance, review.quote.maxTotal)
    }

    @Test
    fun aTypedAmountIsCheckedAgainstTheBalanceReadAgain() = test {
        val node = Node(network)
        val vm = viewModel(node)
        vm.onRecipientChanged(alice.checksummed)
        toAmount(vm)
        vm.onAmountChanged("50")
        // The balance fell to 10 USDC after the step opened.
        node.balance = TokenAmount(BigInteger.TEN.pow(19), 18)
        vm.onAmountContinue()
        runCurrent()
        assertEquals(AmountError.MoreThanBalance, (vm.step.value as SendStep.Amount).error)
    }

    @Test
    fun aSendClosedByTheSystemComesBackWithItsAmount() = test {
        val saved = SavedStateHandle()
        val first = viewModel(saved = saved)
        first.onRecipientChanged(alice.checksummed)
        toAmount(first)
        first.onAmountChanged("12.5")
        runCurrent()

        // A new view model over the same saved state, as after process death.
        val second = viewModel(saved = saved)
        val recipient = second.step.value as SendStep.Recipient
        assertEquals(alice.checksummed, recipient.text)
        toAmount(second)
        val amount = second.step.value as SendStep.Amount
        assertEquals("12.5", amount.text)
        assertEquals(Asset.USDC, amount.asset)
        assertEquals(Asset.USDC.parse("12.5"), toReview(second).amount)
    }

    @Test
    fun aSendOpenedFromALinkSaysSo() = test {
        assertFalse(viewModel().fromLink)
        val link = app.gallium.wallet.core.scan.PaymentLink.toArg("ethereum:${alice.checksummed}@${network.chainId}?value=1000000000000000000")
        val vm = viewModel(saved = SavedStateHandle(mapOf(SendViewModel.REQUEST_ARG to link)))
        assertTrue(vm.fromLink)
        assertEquals(alice.checksummed, (vm.step.value as SendStep.Recipient).text)
    }

    @Test
    fun theReviewedPaymentPassesTheLastCheck() = test {
        val vm = viewModel()
        vm.onRecipientChanged(alice.checksummed)
        toAmount(vm)
        vm.onAmountChanged("3")
        toReview(vm)
        runCurrent()
        assertTrue(vm.onApprove())
    }

}
