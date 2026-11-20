package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.DryRun
import app.gallium.wallet.core.chain.FeeSuggestion
import app.gallium.wallet.core.chain.KnownAddress
import app.gallium.wallet.core.chain.LookAlikes
import app.gallium.wallet.core.chain.RiskLevel
import app.gallium.wallet.core.chain.Simulation
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.chain.TxEffect
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SendResult
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import java.math.BigInteger
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class SendScreenshotTest {

    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private fun usdc(text: String) = TokenAmount.parse(text, Usdc.NATIVE_DECIMALS)!!
    private val explorer = "https://testnet.arcscan.app/tx/0x34"

    @Test
    fun recipientWithBadChecksum() = captureThemes("send_recipient_bad_checksum") {
        RecipientStep(
            step = SendStep.Recipient("0x70997970C51812dc3A010C7d01b50e0d17dc79C8", RecipientCheck.BadChecksum),
            onChange = {},
            onScan = {},
            onContinue = {},
        )
    }

    private val contacts = listOf(
        Contact("Anna", to),
        Contact("Mom", EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")),
    )

    @Test
    fun recipientWithContacts() = captureThemes("send_recipient_contacts") {
        RecipientStep(step = SendStep.Recipient("", RecipientCheck.Empty), onChange = {}, onScan = {}, onContinue = {}, contacts = contacts)
    }

    // Same first and last 4 characters as Anna's address.
    private val fakeAnna = EvmAddress.fromAnyCase("0x7099aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa79c8")
    private val lookAlike = LookAlikes.compare(fakeAnna, KnownAddress(to, KnownAddress.Source.Contact("Anna")))!!

    @Test
    fun recipientLookAlike() = captureThemes("send_recipient_look_alike") {
        RecipientStep(
            step = SendStep.Recipient(fakeAnna.checksummed, RecipientCheck.Ok, lookAlike = lookAlike),
            onChange = {},
            onScan = {},
            onContinue = {},
            contacts = contacts,
        )
    }

    private fun serverCheck(name: String, check: ServerCheck) = captureThemes(name) {
        RecipientStep(
            step = SendStep.Recipient(to.checksummed, RecipientCheck.Ok),
            onChange = {},
            onScan = {},
            onContinue = {},
            serverCheck = check,
        )
    }

    @Test
    fun recipientCheckOffer() = serverCheck("send_recipient_check_offer", ServerCheck.Idle)

    @Test
    fun recipientCheckGreen() =
        serverCheck("send_recipient_check_green", ServerCheck.Done(to, AddressRisk(RiskLevel.Green, "This address is in use and nothing looks wrong.")))

    @Test
    fun recipientCheckYellow() =
        serverCheck("send_recipient_check_yellow", ServerCheck.Done(to, AddressRisk(RiskLevel.Yellow, "This address has never been used. If you do send, try a small amount first.")))

    @Test
    fun recipientCheckRed() =
        serverCheck("send_recipient_check_red", ServerCheck.Done(to, AddressRisk(RiskLevel.Red, "This address is on our list of known scams. Do not send money here.")))

    @Test
    fun recipientCheckFailed() = serverCheck("send_recipient_check_failed", ServerCheck.Failed)

    @Test
    fun tutorialAmount() = captureThemes("send_tutorial_amount") {
        AmountStep(
            step = SendStep.Amount(to = owner, text = "1", balances = mapOf(Asset.USDC to usdc("10"))),
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
            hint = "\$1 is filled in. The fee comes out of the same dollars, so you don't need any other coin. Tap Continue.",
        )
    }

    @Test
    fun doneToSomeoneNew() = captureThemes("send_done_new_recipient") {
        DoneStep(SendStep.Done(usdc("25"), Asset.USDC, owner, SendResult.Done("0x34", explorer, confirmed = true)), onClose = {})
    }

    @Test
    fun amount() = captureThemes("send_amount") {
        AmountStep(
            step = SendStep.Amount(to = to, text = "25", balances = mapOf(Asset.USDC to usdc("1284.5"), Asset.EURC to Asset.EURC.zero())),
            recipientName = "Anna",
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun amountWithNote() = captureThemes("send_amount_note") {
        AmountStep(
            step = SendStep.Amount(
                to = to, text = "25", balances = mapOf(Asset.USDC to usdc("1284.5")),
                note = "Pizza last night 🍕", noteAvailability = NoteAvailability.Ready,
            ),
            recipientName = "Anna",
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun amountCanAddNote() = captureThemes("send_amount_add_note") {
        AmountStep(
            step = SendStep.Amount(to = to, text = "25", balances = mapOf(Asset.USDC to usdc("1284.5")), noteAvailability = NoteAvailability.Ready),
            recipientName = "Anna",
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun amountNoteNotYet() = captureThemes("send_amount_note_not_yet") {
        AmountStep(
            step = SendStep.Amount(to = to, text = "25", balances = mapOf(Asset.USDC to usdc("1284.5")), noteAvailability = NoteAvailability.NotYet),
            recipientName = "Anna",
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun reviewWithNote() {
        val quote = reviewQuote(usdc("25"))
        captureThemes("send_review_note") {
            ReviewStep(
                step = SendStep.Review(quote, Asset.USDC, usdc("25"), to, recipientName = "Anna", preview = reviewPreview(quote), note = "Pizza last night 🍕"),
                networkName = "Arc Testnet",
                owner = owner,
                biometrics = true,
                onSend = {},
                onUsePin = {},
            )
        }
    }

    @Test
    fun amountInEuros() = captureThemes("send_amount_eurc") {
        AmountStep(
            step = SendStep.Amount(
                to = to,
                text = "25",
                asset = Asset.EURC,
                balances = mapOf(Asset.USDC to usdc("1284.5"), Asset.EURC to Asset.EURC.parse("250")!!),
            ),
            onAsset = {},
            onChange = {},
            onMax = {},
            onContinue = {},
        )
    }

    @Test
    fun review() {
        val quote = TransactionQuote(
            chainId = 5042002,
            from = owner,
            to = to,
            value = usdc("25"),
            data = ByteArray(0),
            nonce = BigInteger.ONE,
            gasLimit = BigInteger.valueOf(21_000),
            fees = FeeSuggestion(BigInteger.valueOf(20_000_000_000), BigInteger.ONE),
        )
        val preview = TransactionPreview(
            simulation = Simulation(listOf(TxEffect.SendsUsdc(usdc("25"), to)), DryRun.Succeeds),
            fee = quote.expectedFee,
            tokens = emptyMap(),
            names = emptyMap(),
        )
        val review = SendStep.Review(quote, Asset.USDC, usdc("25"), to, recipientName = "Anna", preview = preview.copy(names = mapOf(to to "Anna")))
        captureThemes("send_review") {
            ReviewStep(
                step = review,
                networkName = "Arc Testnet",
                owner = owner,
                biometrics = true,
                onSend = {},
                onUsePin = {},
                onSendLater = {},
            )
        }
        captureThemes("send_countdown") {
            CountdownStep(SendStep.Countdown(review, SignedTransaction(byteArrayOf(0x02), "0x34"), secondsLeft = 5), onCancel = {})
        }
    }

    @Test
    fun done() = captureThemes("send_done") {
        DoneStep(SendStep.Done(Asset.EURC.parse("25")!!, Asset.EURC, to, SendResult.Done("0x34", explorer, confirmed = true), recipientName = "Anna"), onClose = {})
    }

    private fun reviewQuote(value: TokenAmount) = TransactionQuote(
        chainId = 5042002,
        from = owner,
        to = to,
        value = value,
        data = ByteArray(0),
        nonce = BigInteger.ONE,
        gasLimit = BigInteger.valueOf(21_000),
        fees = FeeSuggestion(BigInteger.valueOf(20_000_000_000), BigInteger.ONE),
    )

    private fun reviewPreview(quote: TransactionQuote) = TransactionPreview(
        simulation = Simulation(listOf(TxEffect.SendsUsdc(quote.value, to)), DryRun.Succeeds),
        fee = quote.expectedFee,
        tokens = emptyMap(),
        names = emptyMap(),
    )

    @Test
    fun reviewWithTestOffer() {
        val quote = reviewQuote(usdc("100"))
        captureThemes("send_review_test_offer") {
            ReviewStep(
                step = SendStep.Review(quote, Asset.USDC, usdc("100"), to, preview = reviewPreview(quote), testOffer = true),
                networkName = "Arc Testnet",
                owner = owner,
                biometrics = true,
                onSend = {},
                onUsePin = {},
            )
        }
    }

    @Test
    fun reviewTest() {
        val quote = reviewQuote(usdc("1"))
        captureThemes("send_review_test") {
            ReviewStep(
                step = SendStep.Review(quote, Asset.USDC, usdc("1"), to, preview = reviewPreview(quote), isTest = true),
                networkName = "Arc Testnet",
                owner = owner,
                biometrics = true,
                onSend = {},
                onUsePin = {},
            )
        }
    }

    @Test
    fun doneTest() = captureThemes("send_done_test") {
        DoneStep(
            SendStep.Done(
                usdc("1"), Asset.USDC, to, SendResult.Done("0x34", explorer, confirmed = true),
                testSent = true, rest = usdc("99"),
            ),
            onClose = {},
        )
    }

    @Test
    fun failed() = captureThemes("send_failed") {
        FailedStep(SendStep.Failed(SendResult.Failed(SendFailure.Reverted, explorer)), onClose = {})
    }
}
