package app.gallium.wallet.feature.history

import app.gallium.wallet.core.ui.receipt.ReceiptCard
import app.gallium.wallet.core.ui.receipt.Receipt
import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlikes
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ActivityState
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import java.math.BigInteger
import java.util.TimeZone
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class HistoryScreenshotTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val xylo = EvmAddress("0x73742278c31a76dBb0D2587d03ef92E6E2141023")
    private val stranger = EvmAddress("0xC5567a5E3370d4DBfB0540025078e283e36A363d")
    private val fake = EvmAddress("0x742b2D045D430FE718B57046645Ba33295914b69")
    private val eurc = ArcNetwork.TESTNET.eurc
    private val fee = TokenAmount(BigInteger("1126475000000000"), 18)
    private val t = 1_793_448_000L // noon UTC, Oct 31 2026

    private fun usdc(cents: Long) = Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger.valueOf(cents * 10_000), 6))

    private val items = listOf(
        Activity("0x01", t, Activity.Kind.Received(usdc(5_000), mom)),
        Activity("0x02", t - 600, Activity.Kind.Sent(Money(eurc, Asset.EURC, "EURC", TokenAmount(BigInteger("25000000"), 6)), anna), fee),
        Activity("0x03", t - 1200, Activity.Kind.Revoked(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", null), xylo), fee),
        Activity("0x04", t - 1800, Activity.Kind.Approved(Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", null), xylo, unlimited = true), fee),
        Activity("0x05", t - 2400, Activity.Kind.Sent(usdc(100), stranger), fee, failed = true),
        Activity("0x06", t - 3000, Activity.Kind.Received(Money(fake, null, "EURC", TokenAmount(BigInteger("5000000"), 6)), stranger)),
    )
    private val state = HistoryUiState(items, names = mapOf(anna to "Anna", mom to "Mom", xylo to "XyloRouter"), contacts = setOf(anna, mom))

    // A twin of Mom's address (same start and end) "sending" a fake USDC: the bait of address poisoning.
    private val momTwin = EvmAddress.fromAnyCase("0x58a5" + "0".repeat(32) + "1b25")
    private val bait = Activity("0x07", t - 60, Activity.Kind.Received(Money(fake, null, "USDC", TokenAmount(BigInteger("500000"), 6)), momTwin))
    private val baitState = HistoryUiState(
        items = listOf(bait) + items,
        names = state.names,
        contacts = state.contacts,
        lookAlikes = mapOf(bait.hash to LookAlikes.compare(momTwin, KnownAddress(mom, KnownAddress.Source.Contact("Mom")))!!),
    )

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @Test fun list() = captureThemes("history_list") { HistoryScreen(state, refreshing = false, onRefresh = {}, onBack = {}, onActivity = {}) }

    // Fees from earlier months too: the "In total" row appears.
    @Test fun listWithOlderFees() = captureThemes("history_list_older_fees") {
        val older = Activity("0x08", t - 40 * 86_400L, Activity.Kind.Sent(usdc(300), anna), fee)
        HistoryScreen(state.copy(items = items + older), refreshing = false, onRefresh = {}, onBack = {}, onActivity = {})
    }

    @Test
    fun busyAndEmpty() = captureThemes("history_busy_empty") {
        HistoryScreen(HistoryUiState(items = emptyList(), problem = ActivityState.Problem.Busy), refreshing = false, onRefresh = {}, onBack = {}, onActivity = {})
    }

    @Test
    fun loading() = captureThemes("history_loading") {
        HistoryScreen(HistoryUiState(), refreshing = false, onRefresh = {}, onBack = {}, onActivity = {})
    }

    @Test fun sentDetails() = captureThemes("history_details_sent") { ActivityDetailsScreen(items[1], state, "https://x", onBack = {}) }

    @Test fun receivedDetailsWithNote() = captureThemes("history_details_note") {
        ActivityDetailsScreen(items[0], state, "https://x", onBack = {}, note = NoteUi.Text("Thanks for dinner! 🍝"))
    }

    @Test fun receivedFromAnotherNetwork() = captureThemes("history_details_from_circle") {
        val money = (items[0].kind as Activity.Kind.Received).money
        ActivityDetailsScreen(items[0].copy(kind = Activity.Kind.Received(money, Activity.NO_CONTRACT)), state, "https://x", onBack = {})
    }

    @Test fun receivedDetailsWithSealedNote() = captureThemes("history_details_note_locked") {
        ActivityDetailsScreen(items[0], state, "https://x", onBack = {}, note = NoteUi.Locked)
    }

    @Test fun receivedDetailsWithHiddenNote() = captureThemes("history_details_note_hidden") {
        ActivityDetailsScreen(items[0], state, "https://x", onBack = {}, note = NoteUi.Hidden(canReveal = true))
    }

    @Test fun receivedDetailsWithWarnedNote() = captureThemes("history_details_note_warned") {
        ActivityDetailsScreen(items[0], state, "https://x", onBack = {}, note = NoteUi.Text("Claim your reward at example.org", warned = true))
    }

    @Test fun listWithAFakeFromALookAlikeAddress() = captureThemes("history_list_look_alike") {
        HistoryScreen(baitState, refreshing = false, onRefresh = {}, onBack = {}, onActivity = {})
    }

    @Test fun detailsOfAFakeFromALookAlikeAddress() = captureThemes("history_details_look_alike") {
        ActivityDetailsScreen(bait, baitState, "https://x", onBack = {})
    }

    @Test fun unknownTokenDetails() = captureThemes("history_details_unknown_token") { ActivityDetailsScreen(items[5], state, "https://x", onBack = {}) }

    @Test fun approvedDetailsExplained() = captureThemes("history_details_explained") {
        ActivityDetailsScreen(
            items[3],
            state,
            "https://x",
            onBack = {},
            explanation = ExplainUi.Explained("You let XyloRouter spend all of your USDC. It can move it at any time until you remove this permission."),
        )
    }

    @Test fun calledDetailsExplainFailed() = captureThemes("history_details_explain_failed") {
        ActivityDetailsScreen(Activity("0x09", t - 900, Activity.Kind.Called(xylo), fee), state, "https://x", onBack = {}, explanation = ExplainUi.Failed)
    }

    @Test fun receivedDetailsReportDialog() = captureThemes("history_details_report_dialog") {
        ActivityDetailsScreen(items[0], state, "https://x", onBack = {}, report = ReportUi.Offered, reportDialogOpen = true)
    }

    @Test fun receivedDetailsReported() = captureThemes("history_details_reported") {
        ActivityDetailsScreen(items[5], state, "https://x", onBack = {}, report = ReportUi.Done)
    }

    @Test fun search() = captureThemes("history_search") {
        HistoryScreen(
            state.copy(older = ActivityState.Older.More), refreshing = false, onRefresh = {}, onBack = null, onActivity = {},
            initialFilter = HistoryFilter("anna", HistoryFilter.Direction.Sent),
        )
    }

    @Test fun receipt() = captureThemes("history_receipt") {
        ReceiptCard(
            Receipt(Asset.EURC, TokenAmount(BigInteger("25000000"), 6), sent = true, person = anna, name = "Anna", timestamp = t, network = "Arc Testnet", explorerUrl = ""),
            withName = true,
        )
    }
}
