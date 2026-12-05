package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.chain.ReportReason
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Report this address" in the details: only for the other side of a payment, sent only after the dialog, once. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportViewModelTest : DetailsViewModelTestBase() {

    /** Fails the first [failures] reports; [gate], when set, holds the answer back. */
    private class FakeInbox(override val isAvailable: Boolean = true, private var failures: Int = 0) : InboxApi {
        val reports = mutableListOf<Triple<EvmAddress, Long, ReportReason>>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun reportAddress(address: EvmAddress, chainId: Long, reason: ReportReason) {
            reports += Triple(address, chainId, reason)
            gate?.await()
            if (failures > 0) {
                failures--
                throw ChainException("server down")
            }
        }

        override suspend fun sendFeedback(text: String, appVersion: String?) = error("unused")
    }

    @Test
    fun offeredForPaymentsSentAndReceived() = test {
        for (hash in listOf(sent, received)) {
            assertEquals(hash, ReportUi.Offered, viewModel(hash, inbox = FakeInbox()).report.value)
        }
    }

    @Test
    fun notOfferedForContractCallsOrTheWalletsOwnAddress() = test {
        for (hash in listOf(called, approved, revoked, toSelf)) {
            assertEquals(hash, ReportUi.None, viewModel(hash, inbox = FakeInbox()).report.value)
        }
    }

    @Test
    fun notOfferedWithoutAServer() = test {
        val inbox = FakeInbox(isAvailable = false)
        val vm = viewModel(received, inbox = inbox)
        assertEquals(ReportUi.None, vm.report.value)
        vm.reportAddress(ReportReason.Scam)
        testScheduler.runCurrent()
        assertTrue(inbox.reports.isEmpty())
    }

    @Test
    fun nothingIsSentBeforeTheDialogIsConfirmed() = test {
        val inbox = FakeInbox()
        viewModel(received, inbox = inbox)
        testScheduler.advanceUntilIdle()
        assertTrue(inbox.reports.isEmpty())
    }

    @Test
    fun aConfirmedReportSendsTheAddressTheChainAndTheReason() = test {
        val inbox = FakeInbox().apply { gate = CompletableDeferred() }
        val vm = viewModel(received, inbox = inbox)
        vm.reportAddress(ReportReason.LookAlike)
        testScheduler.runCurrent()
        assertEquals(ReportUi.Sending, vm.report.value)
        assertEquals(listOf(Triple(friend, network.chainId, ReportReason.LookAlike)), inbox.reports)
        inbox.gate!!.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(ReportUi.Done, vm.report.value)
    }

    @Test
    fun aReportedAddressIsNotReportedAgain() = test {
        val inbox = FakeInbox()
        val vm = viewModel(sent, inbox = inbox)
        vm.reportAddress(ReportReason.Impersonation)
        testScheduler.runCurrent()
        vm.reportAddress(ReportReason.Scam)
        testScheduler.runCurrent()
        assertEquals(ReportUi.Done, vm.report.value)
        assertEquals(listOf(Triple(friend, network.chainId, ReportReason.Impersonation)), inbox.reports)
    }

    @Test
    fun aSecondTapWhileSendingSendsNothingMore() = test {
        val inbox = FakeInbox().apply { gate = CompletableDeferred() }
        val vm = viewModel(received, inbox = inbox)
        vm.reportAddress(ReportReason.Scam)
        testScheduler.runCurrent()
        vm.reportAddress(ReportReason.Scam)
        testScheduler.runCurrent()
        assertEquals(1, inbox.reports.size)
    }

    @Test
    fun aFailureKeepsTheReasonAndCanBeRetried() = test {
        val inbox = FakeInbox(failures = 1)
        val vm = viewModel(received, inbox = inbox)
        vm.reportAddress(ReportReason.Scam)
        testScheduler.runCurrent()
        val failed = vm.report.value
        assertEquals(ReportUi.Failed(ReportReason.Scam), failed)
        vm.reportAddress((failed as ReportUi.Failed).reason)
        testScheduler.runCurrent()
        assertEquals(ReportUi.Done, vm.report.value)
        assertEquals(2, inbox.reports.size)
    }

    @Test
    fun circleTokenContractsAreNeverATarget() {
        val net = ArcNetwork.TESTNET
        for (token in listOf(Usdc.ERC20_ADDRESS, net.eurc, net.usyc)) {
            val money = Money(token, Asset.EURC, "EURC", TokenAmount(BigInteger.ONE, 6))
            val activity = Activity("0x01", 0, Activity.Kind.Received(money, token))
            assertNull(token.toString(), ActivityDetailsViewModel.reportTarget(activity, owner, net, available = true))
        }
    }

    @Test
    fun theSenderOfAnUnknownTokenCanBeReported() {
        val fake = EvmAddress("0x742b2D045D430FE718B57046645Ba33295914b69")
        val activity = Activity("0x01", 0, Activity.Kind.Received(Money(fake, null, "USDC", TokenAmount(BigInteger.ONE, 6)), friend))
        assertEquals(friend, ActivityDetailsViewModel.reportTarget(activity, owner, ArcNetwork.TESTNET, available = true))
    }

    @Test
    fun nothingIsOfferedWhileTheWalletsAddressIsUnknown() {
        val activity = Activity("0x01", 0, Activity.Kind.Received(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", null), friend))
        assertNull(ActivityDetailsViewModel.reportTarget(activity, owner = null, network = ArcNetwork.TESTNET, available = true))
    }
}
