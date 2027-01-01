package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.AddressRisk
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.LookAlike
import app.gallium.wallet.core.chain.TestTransfer
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPreview
import app.gallium.wallet.core.chain.TransactionQuote
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.SignedTransaction
import app.gallium.wallet.core.data.Repeat
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.SendResult

/** What the address field currently says about its text. */
enum class RecipientCheck {
    /** Nothing typed yet. */
    Empty,

    /** Not an address at all. */
    BadFormat,

    /** Mixed case with a wrong checksum: a typo. Sending is blocked. */
    BadChecksum,

    /** Valid, but all one case, so a typo can't be detected. Allowed, with a "double-check" note. */
    Unverified,

    /** The user's own address. Allowed, with a note. */
    Own,

    /** 0x000…000: nobody holds its key, so money sent there is gone for good. Sending is blocked. */
    ZeroAddress,

    Ok,
}

/** The server's extra opinion on the address in the field. It only ever applies to [address]; typing something else clears it. */
sealed interface ServerCheck {
    data object Idle : ServerCheck

    data object Checking : ServerCheck

    data class Done(val address: EvmAddress, val risk: AddressRisk) : ServerCheck

    /** The server couldn't be reached, or its answer made no sense. Sending is still allowed. */
    data object Failed : ServerCheck
}

/** A warning about a scanned code, shown under the address. */
sealed interface ScanNote {
    /** The code names another network; the address works on Arc, but the recipient may expect funds elsewhere. */
    data class OtherNetwork(val chainId: Long) : ScanNote

    /** The code asks for a token that isn't USDC, EURC or USYC. The address is filled in; no amount. */
    data object OtherToken : ScanNote

    /** Nothing in the code looked like an address. */
    data object NotAnAddress : ScanNote
}

enum class AmountError {
    NotANumber,
    Zero,
    MoreThanBalance,

    /** USDC: the amount plus the fee is more than the balance. */
    NotEnoughForFee,

    /** A note was written but can't go with this payment: the person removes it before going on. */
    NoteNotPossible,

    /** EURC / USYC: the fee is paid in USDC, and there isn't enough of it. */
    NoUsdcForFee,
    Network,
}

/** Whether a note can go with this payment: asked only once the person wants to write one. */
enum class NoteAvailability {
    /** Not asked yet: the step offers "Add a note". */
    Offered,

    /** Looking up the recipient's key. */
    Checking,

    /** The recipient's key is known: a note can be added. */
    Ready,

    /** The recipient has never signed a transaction, so there is no key to write to yet. */
    NotYet,

    /** Not possible here (own address, the tutorial, mainnet without an explorer): the field is simply not offered. */
    Unavailable,

    /** The look-up didn't work (no connection): it can be tried again. */
    Failed,
}

sealed interface SendStep {
    /**
     * [lookAlike]: the address only looks like one the user knows (address poisoning). Continuing then needs
     * [lookAlikeChecked]: the user ticked "I checked every character".
     */
    data class Recipient(
        val text: String,
        val check: RecipientCheck,
        val scanNote: ScanNote? = null,
        val lookAlike: LookAlike? = null,
        val lookAlikeChecked: Boolean = false,
    ) : SendStep {
        val canContinue: Boolean
            get() = check in setOf(RecipientCheck.Ok, RecipientCheck.Unverified, RecipientCheck.Own) && (lookAlike == null || lookAlikeChecked)
    }

    /**
     * [balances] is null while loading. [choices] are the assets to pick from: USDC, plus EURC / USYC when
     * the wallet holds some (or when [asset] is one of them).
     */
    data class Amount(
        val to: EvmAddress,
        val text: String,
        val asset: Asset = Asset.USDC,
        val balances: Map<Asset, TokenAmount>? = null,
        val error: AmountError? = null,
        val quoting: Boolean = false,
        /** What the person wrote to go with the payment (USDC only); the recipient alone can read it. */
        val note: String = "",
        val noteAvailability: NoteAvailability = NoteAvailability.Unavailable,
        /** A warning from the scanned code (another network or token), kept until the payment is signed. */
        val scanNote: ScanNote? = null,
    ) : SendStep {
        /** The note can be written (any asset: it rides in the transfer's data). */
        val canNote: Boolean get() = noteAvailability == NoteAvailability.Ready
        val balance: TokenAmount? get() = balances?.get(asset)
        val choices: List<Asset>
            get() = Asset.entries.filter { it == Asset.USDC || it == asset || balances?.get(it)?.isZero == false }
    }

    /**
     * [amount] is what the recipient gets, in [asset]; for EURC / USYC the quote itself carries no USDC.
     * [preview] arrives a moment after the quote (the dry run talks to the network).
     */
    data class Review(
        val quote: TransactionQuote,
        val asset: Asset,
        val amount: TokenAmount,
        val recipient: EvmAddress,
        val recipientName: String? = null,
        val preview: TransactionPreview? = null,
        /** Shown again here: the last look before signing. */
        val lookAlike: LookAlike? = null,
        /** A new recipient and a big amount: offer to send a small test first ([TestTransfer]). */
        val testOffer: Boolean = false,
        /** This review is the small test transfer; [amount] is the test amount, not the whole sum. */
        val isTest: Boolean = false,
        /** Preparing the test transfer (a network round trip). */
        val quoting: Boolean = false,
        /** The test transfer couldn't be prepared: no connection, or not enough USDC for the fee. */
        val problem: Boolean = false,
        /** The note that travels with this transfer, encrypted for the recipient; shown here in plain text. */
        val note: String? = null,
        /** The scanned code's warning, shown again: the last look before signing. */
        val scanNote: ScanNote? = null,
        /** At least as much as the person asked to be warned about: "Send" asks once more. */
        val big: Boolean = false,
    ) : SendStep

    /**
     * Signed but not sent yet: [secondsLeft] to cancel. The signed transaction lives only in memory,
     * and it is dropped as soon as the person cancels.
     */
    data class Countdown(val review: Review, val signed: SignedTransaction, val secondsLeft: Int) : SendStep

    data object Sending : SendStep

    /** [recipientName] is the contact name, if saved; [saveProblem] is why the last "Save as contact" didn't work. */
    data class Done(
        val amount: TokenAmount,
        val asset: Asset,
        val to: EvmAddress,
        val result: SendResult.Done,
        val recipientName: String? = null,
        val saveProblem: SaveContact? = null,
        /** This was the test transfer: the rest of the sum is still to send. */
        val testSent: Boolean = false,
        /** What "Send the rest" will send, if known now; null for USDC "Max", which is measured again at that moment. */
        val rest: TokenAmount? = null,
        /** Preparing the rest (a network round trip). */
        val quotingRest: Boolean = false,
        val restError: AmountError? = null,
        /**
         * The reminder this Send was opened for, still saved because what was sent differs from it (another amount,
         * recipient or token). Shown so the person can remove it and not pay twice by mistake.
         */
        val reminderLeft: ScheduledTransfer? = null,
    ) : SendStep

    /** [interrupted]: the app was closed while this payment was being sent, so how it ended isn't known. */
    data class Failed(val result: SendResult.Failed, val interrupted: Boolean = false) : SendStep

    /**
     * "Send later" was chosen: a reminder is saved for [at] (epoch milliseconds). Nothing is signed or sent.
     * [remindersOn] is false when notifications are off, so the person has to open the app to send it.
     */
    data class Scheduled(
        val amount: TokenAmount,
        val asset: Asset,
        val to: EvmAddress,
        val recipientName: String?,
        val at: Long,
        val remindersOn: Boolean,
        val repeat: Repeat? = null,
    ) : SendStep
}
