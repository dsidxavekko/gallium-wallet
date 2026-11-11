package app.gallium.wallet.feature.split

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.BillShare
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.SharePaid
import app.gallium.wallet.core.data.SplitBill
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.SCREENSHOT_CLOCK
import app.gallium.wallet.core.screenshot.captureThemes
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
class SplitScreenshotTest {

    private val me = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val mom = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val contacts = listOf(Contact("Anna", anna), Contact("Bob", bob), Contact("Mom", mom))
    private val now = SCREENSHOT_CLOCK.millis()

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun usd(text: String) = Asset.USDC.parse(text)!!

    private val pizza = SplitBill(
        "pizza", 5042002, Asset.USDC, usd("40"), now - 3_600_000,
        listOf(
            BillShare(anna, "Anna", usd("10"), SharePaid.Transfer("0x" + "ab".repeat(32))),
            BillShare(bob, "Bob", usd("10"), SharePaid.ByHand),
            BillShare(mom, "Mom", usd("10")),
        ),
    )
    private val tickets = SplitBill(
        "tickets", 5042002, Asset.EURC, Asset.EURC.parse("120")!!, now - 3 * 86_400_000L,
        listOf(
            BillShare(anna, "Anna", Asset.EURC.parse("60")!!, SharePaid.ByHand),
            BillShare(bob, "Bob", Asset.EURC.parse("60")!!, SharePaid.ByHand),
        ),
    )

    private fun view(bill: SplitBill) = billView(bill, contacts, ArcNetwork.TESTNET, me)

    @Test
    fun list() = captureThemes("split_list") {
        SplitListScreen(listOf(view(pizza), view(tickets)), onBack = {}, onNew = {}, onBill = {})
    }

    @Test
    fun empty() = captureThemes("split_empty") {
        SplitListScreen(emptyList(), onBack = {}, onNew = {}, onBill = {})
    }

    @Test
    fun amount() = captureThemes("split_amount") {
        NewSplitScreen(NewSplitState(amountText = "40", contacts = contacts))
    }

    @Test
    fun people() = captureThemes("split_people") {
        NewSplitScreen(
            NewSplitState(
                step = NewSplitStep.People,
                amountText = "40",
                contacts = contacts,
                chosen = listOf(anna, bob),
                custom = mapOf(anna to usd("20")),
            ),
        )
    }

    @Test
    fun noContacts() = captureThemes("split_no_contacts") {
        NewSplitScreen(NewSplitState(step = NewSplitStep.People, amountText = "40"))
    }

    @Test
    fun share() = captureThemes("split_share") {
        NewSplitScreen(
            NewSplitState(step = NewSplitStep.Share(anna, "20"), amountText = "40", contacts = contacts, chosen = listOf(anna, bob)),
        )
    }

    @Test
    fun bill() = captureThemes("split_bill") {
        SplitBillScreen(SplitBillUiState(view(pizza), loaded = true, networkName = "Arc Testnet", myAddress = me, automatic = true))
    }

    @Test
    fun billWithoutAutomaticStatus() = captureThemes("split_bill_manual") {
        SplitBillScreen(SplitBillUiState(view(pizza), loaded = true, networkName = "Arc Mainnet", myAddress = me, automatic = false))
    }
}
