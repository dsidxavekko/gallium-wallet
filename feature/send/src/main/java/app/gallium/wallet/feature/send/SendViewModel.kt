package app.gallium.wallet.feature.send

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.AddressRiskApi
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.NoteKey
import app.gallium.wallet.core.chain.NoteRecipients
import app.gallium.wallet.core.chain.TestTransfer
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TransactionPlanner
import app.gallium.wallet.core.chain.TransactionPreviewer
import app.gallium.wallet.core.chain.TransferCheck
import app.gallium.wallet.core.crypto.Eip55
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.savingOrNull
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.Repeat
import app.gallium.wallet.core.data.finish
import app.gallium.wallet.core.ui.receipt.Receipt
import app.gallium.wallet.core.data.ActivityRepository
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactBook
import app.gallium.wallet.core.data.PaymentNotes
import app.gallium.wallet.core.data.SaveContact
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.scan.PaymentLink
import app.gallium.wallet.core.scan.PaymentQr
import app.gallium.wallet.core.data.SendFailure
import app.gallium.wallet.core.data.SendResult
import app.gallium.wallet.core.data.SigningApproval
import app.gallium.wallet.core.data.TransactionSender
import app.gallium.wallet.core.data.holdWhilePaying
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Send USDC, EURC or USYC: recipient → amount (and asset) → review (with a simulation) → PIN or biometrics →
 * sign → send → done. The phrase is decrypted only for signing and dropped right after.
 */
@HiltViewModel
class SendViewModel @Inject constructor(
    private val savedState: SavedStateHandle,
    private val seedVault: SeedVault,
    private val rpc: ChainRpc,
    private val balances: AssetBalances,
    private val planner: TransactionPlanner,
    private val previewer: TransactionPreviewer,
    private val sender: TransactionSender,
    private val contactBook: ContactBook,
    private val history: ActivityRepository,
    private val scheduledTransfers: ScheduledTransfers,
    private val noteRecipients: NoteRecipients,
    private val paymentNotes: PaymentNotes,
    private val addressRiskApi: AddressRiskApi,
    private val profile: ActiveProfile,
    private val settings: AppSettings,
) : ViewModel() {

    /** "Send later" saves a reminder that the background worker shows; the decoy wallet has none of those. */
    val scheduleAvailable: Boolean get() = !profile.isDecoy

    /** Saved contacts, recent first; the recipient step lists them under the address field. */
    val contacts: StateFlow<List<Contact>> = contactBook.contacts

    /** The asset Send was opened with (tapped on Home), or USDC. */
    private var asset: Asset = savedState.get<String>(ASSET_ARG)?.let { name -> Asset.entries.firstOrNull { it.name == name } } ?: Asset.USDC

    private val _step = MutableStateFlow<SendStep>(SendStep.Recipient("", RecipientCheck.Empty))
    val step: StateFlow<SendStep> = _step.asStateFlow()

    val networkName: String get() = rpc.network.name

    /** Opened to scan a code: the scanner is up first, and closing it leaves the ordinary first step. */
    val startsWithScanner: Boolean = savedState.get<Boolean>(SCAN_ARG) == true

    /** Opened from an `ethereum:` link in another app (not scanned by the person): the screens say so. */
    val fromLink: Boolean = savedState.get<String>(REQUEST_ARG) != null

    /** Whether this build has a server to ask; without one the recipient step doesn't offer the check. */
    val serverCheckAvailable: Boolean get() = addressRiskApi.isAvailable

    private val _serverCheck = MutableStateFlow<ServerCheck>(ServerCheck.Idle)
    val serverCheck: StateFlow<ServerCheck> = _serverCheck.asStateFlow()
    private var serverCheckJob: Job? = null

    /**
     * Opened from the first-transfer tutorial: each step shows a tip. Only when the recipient is really the own
     * address, since the tips say so.
     */
    val tutorial: Boolean by lazy {
        savedState.get<Boolean>(TUTORIAL_ARG) == true &&
            savedState.get<String>(TO_ARG)?.let { (Eip55.check(it) as? Eip55.Result.Valid)?.address } == owner
    }

    val owner: EvmAddress by lazy { checkNotNull(seedVault.address()) { "No wallet" } }

    private val recipients by lazy { RecipientChecks(owner, contactBook, history) }
    private val drafts = SendDrafts(savedState)

    /** PIN / biometric approval; on success the transaction under review is signed and sent. */
    val approval = SigningApproval(seedVault, viewModelScope) { phrase ->
        // Exactly the review whose button was pressed: if the screen moved on meanwhile (the test transfer got ready),
        // nothing is signed.
        val review = approving?.takeIf { it === _step.value } ?: return@SigningApproval
        approving = null
        _step.value = SendStep.Sending
        val left = departures
        // Only signs: the phrase is dropped right here, and the signed bytes wait out the countdown.
        val signed = sender.sign(phrase, review.quote)
        // The person left the app meanwhile: the signature is dropped, and the review waits for them.
        if (departures != left) {
            _step.value = review
            return@SigningApproval
        }
        if (signed == null) {
            pendingTest = null
            _step.value = SendStep.Failed(SendResult.Failed(SendFailure.NotSent, explorerUrl = null))
            return@SigningApproval
        }
        countdown.start(
            onTick = { left -> _step.value = SendStep.Countdown(review, signed, left) },
            onElapsed = {
                // From here on the payment may go out: if the app is closed, it must not come back as an unsent one.
                drafts.markSent(signed.hash)
                _step.value = SendStep.Sending
                // Past this point the payment may be on its way: closing the screen must not cut short the sending
                // or the bookkeeping after it.
                withContext(NonCancellable) { finish(review, sender.broadcast(signed)) }
            },
        )
    }

    private val countdown = Countdown(viewModelScope)

    /** The review whose "Send" button started PIN / biometrics; see [onApprove]. */
    private var approving: SendStep.Review? = null

    /**
     * The "Send" button: remembers what is being approved. False (and nothing should be asked) while the review
     * isn't ready to sign, or while a [SendStep.Review.big] payment wasn't [confirmed] in its own question.
     */
    fun onApprove(confirmed: Boolean = false): Boolean {
        val review = _step.value as? SendStep.Review ?: return false
        if (review.big && !confirmed) return false
        if (review.quoting || review.preview == null) return false
        // What is signed must be exactly what the screen says: read back from the transaction's own bytes.
        if (!TransferCheck.matches(review.quote, rpc.network, review.asset, review.recipient, review.amount)) return false
        approving = review
        return true
    }

    private suspend fun finish(review: SendStep.Review, result: SendResult) {
        _step.value = when (result) {
            is SendResult.Done -> {
                sentAt = System.currentTimeMillis() / 1_000
                // The money is gone: a storage hiccup in the bookkeeping must not hide "Done" (the person might pay again).
                quietly { contactBook.markUsed(review.recipient) }
                quietly { history.invalidate() }
                // The note on the chain is sealed for the recipient, so the sender keeps the text to read it later.
                review.note?.let { note -> quietly { paymentNotes.save(result.hash, note) } }
                // The reminder this Send was opened for is done. Only for the same payment (or the rest of it after a
                // test transfer): if the person changed the recipient, the token or the amount on the way, the reminder is
                // kept, and the Done screen says so and offers to remove it.
                val whole = restOf ?: review.amount
                var reminderLeft: ScheduledTransfer? = null
                scheduled?.takeIf { !review.isTest }?.let {
                    if (it.isFor(review.recipient, review.asset, whole)) {
                        quietly { finishReminder(it) }
                        scheduled = null
                    } else {
                        reminderLeft = it
                    }
                }
                if (!review.isTest) restOf = null
                val pending = pendingTest.takeIf { review.isTest }
                if (!review.isTest) pendingTest = null
                SendStep.Done(
                    review.amount, review.asset, review.recipient, result, review.recipientName,
                    testSent = pending != null,
                    // "Max" in USDC spent a real fee since, so the rest is measured when it is sent.
                    rest = pending?.takeIf { !(it.wasMax && review.asset == Asset.USDC) }?.let { TestTransfer.rest(it.full, review.amount) },
                    reminderLeft = reminderLeft,
                )
            }
            is SendResult.Failed -> {
                // The node refused it: nothing is out there to check.
                if (result.reason == SendFailure.NotSent) drafts.clearSent()
                pendingTest = null
                SendStep.Failed(result)
            }
        }
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Bookkeeping only; the result shown does not depend on it.
        }
    }

    /** This one is paid; a repeating reminder comes back at its next time. */
    private suspend fun finishReminder(reminder: ScheduledTransfer) =
        scheduledTransfers.finish(reminder, UUID.randomUUID().toString(), System.currentTimeMillis(), ZoneId.systemDefault())

    private fun ScheduledTransfer.isFor(recipient: EvmAddress, token: Asset, sum: TokenAmount): Boolean =
        to == recipient && asset == token && amount == sum

    /** The scheduled transfer this Send was opened for (from its reminder or "Send now"), until it is sent. */
    private var scheduled: ScheduledTransfer? = null

    /** While "the rest" after a test transfer is under review: the whole sum it completes. */
    private var restOf: TokenAmount? = null

    /** "Remove reminder" on Done: the payment went out differently from the reminder, and the person doesn't need it. */
    fun onRemoveReminder() {
        val done = _step.value as? SendStep.Done ?: return
        val reminder = done.reminderLeft ?: return
        viewModelScope.launch {
            savingOrNull { finishReminder(reminder) } ?: return@launch
            if (scheduled?.id == reminder.id) scheduled = null
            _step.update { if (it is SendStep.Done && it.reminderLeft?.id == reminder.id) it.copy(reminderLeft = null) else it }
        }
    }

    /**
     * "Send later": saves the reviewed transfer as a reminder for [at]. Nothing is signed now; at that time the person
     * confirms it in Send like any other payment (fresh fee, checks, PIN or fingerprint, the countdown).
     */
    fun onSchedule(at: Long, remindersOn: Boolean, repeat: Repeat? = null) {
        val review = _step.value as? SendStep.Review ?: return
        if (review.isTest || review.quoting || !scheduleAvailable) return
        viewModelScope.launch {
            val saved = savingOrNull {
                scheduledTransfers.add(
                    ScheduledTransfer(UUID.randomUUID().toString(), rpc.network.chainId, review.asset, review.recipient, review.amount, at, repeat),
                )
            }
            // Not saved: stay on the review, nothing is promised.
            if (saved == null) return@launch
            // Moving a transfer to another time replaces the old reminder. Changed to someone else, another token or
            // another amount, it is a new payment and the old one is still owed.
            val whole = restOf ?: review.amount
            scheduled?.takeIf { it.isFor(review.recipient, review.asset, whole) }
                ?.let { old -> savingOrNull { scheduledTransfers.remove(old.id) } }
            scheduled = null
            pendingTest = null
            _step.value = SendStep.Scheduled(review.amount, review.asset, review.recipient, review.recipientName, at, remindersOn, repeat)
        }
    }

    /**
     * "Cancel" during the countdown (also Back, and leaving the app): the signed bytes are dropped, nothing was sent,
     * and the review is shown again. Does nothing once the countdown has run out.
     */
    fun onCancelCountdown() {
        val current = _step.value as? SendStep.Countdown ?: return
        if (countdown.cancel()) _step.value = current.review
    }

    /** How often the person left the app: signing that was under way at that moment is thrown away. */
    private var departures = 0

    /**
     * The app went to the background (not for a system sheet drawn over it). Nothing that hasn't started going out may
     * do so unseen: a PIN or fingerprint check approves nothing, a signature is dropped, the countdown stops.
     */
    fun onLeftApp() {
        departures++
        approval.cancel()
        onCancelCountdown()
    }

    /** The whole sum while its small test transfer is under way. */
    private data class PendingTest(val full: TokenAmount, val wasMax: Boolean, val note: String? = null)

    private var pendingTest: PendingTest? = null

    /**
     * The exact amount in the field when it came from "Max" or a payment code rather than from typing (it may have more
     * than 6 decimals, which a typed amount can't); cleared when the user edits the text.
     */
    private var exactAmount: TokenAmount? = null

    /** "Max" was chosen: for USDC the fee is measured again (with the note as it is then) when the person continues. */
    private var maxChosen: Boolean = false

    /** The scanned code's warning and the address it is about; it stays with that address only. */
    private var scanWarning: Pair<EvmAddress, ScanNote>? = null

    private fun scanNoteFor(address: EvmAddress?): ScanNote? = scanWarning?.takeIf { address != null && it.first == address }?.second

    private fun scanNoteFor(text: String): ScanNote? = scanNoteFor((Eip55.check(text.trim()) as? Eip55.Result.Valid)?.address)

    /** A Send interrupted by the system closing the app (see [SendDrafts]): filled in again when the person continues. */
    private var restored: SendDraft? = null

    /** Amount from a scanned payment code or the tutorial (in [asset] units), filled in on the amount step. */
    private var scannedAmount: TokenAmount? = null

    // --- Recipient ---

    fun onRecipientChanged(text: String) {
        scannedAmount = null
        resetServerCheck()
        // A warning from a scanned code stays while the field still holds that code's address.
        _step.update { if (it is SendStep.Recipient) recipients.step(text, scanNoteFor(text)) else it }
    }

    /**
     * "Check this address": asks the server. Only the address and the chain ID leave the phone, and only when the
     * person taps the button. The answer is advice: it never blocks sending.
     */
    fun onCheckAddress() {
        val current = _step.value as? SendStep.Recipient ?: return
        if (current.check != RecipientCheck.Ok && current.check != RecipientCheck.Unverified) return
        val address = (Eip55.check(current.text) as? Eip55.Result.Valid)?.address ?: return
        serverCheckJob?.cancel()
        _serverCheck.value = ServerCheck.Checking
        serverCheckJob = viewModelScope.launch {
            _serverCheck.value = try {
                ServerCheck.Done(address, addressRiskApi.check(address, rpc.network.chainId))
            } catch (_: ChainException) {
                ServerCheck.Failed
            }
        }
    }

    private fun resetServerCheck() {
        serverCheckJob?.cancel()
        serverCheckJob = null
        _serverCheck.value = ServerCheck.Idle
    }

    fun onLookAlikeChecked(checked: Boolean) {
        _step.update { if (it is SendStep.Recipient && it.lookAlike != null) it.copy(lookAlikeChecked = checked) else it }
    }

    /** A scanned QR code: address, maybe an amount, and a warning if it was made for another network or token. */
    fun onScanned(text: String) {
        resetServerCheck()
        val payment = PaymentQr.parse(text)
        if (payment == null) {
            _step.update { if (it is SendStep.Recipient) it.copy(scanNote = ScanNote.NotAnAddress) else it }
            return
        }
        // EURC / USYC codes name the token contract; only Circle's own contracts count, look-alikes don't.
        val scannedAsset = if (payment.otherToken) payment.token?.let(::tokenAsset) else Asset.USDC
        val chainId = payment.chainId
        val note = when {
            chainId != null && chainId != rpc.network.chainId -> ScanNote.OtherNetwork(chainId)
            scannedAsset == null -> ScanNote.OtherToken
            else -> null
        }
        scanWarning = note?.let { warning -> (Eip55.check(payment.address) as? Eip55.Result.Valid)?.address?.let { it to warning } }
        _step.update { if (it is SendStep.Recipient) recipients.step(payment.address, note) else it }
        // A plain address names no asset: what the person chose to send stays.
        val namesAsset = payment.otherToken || payment.namesUsdc || payment.amount != null
        if (note == null && scannedAsset != null && namesAsset) asset = scannedAsset
        val amount = when {
            note != null || scannedAsset == null -> null
            scannedAsset == Asset.USDC -> payment.amount
            // A crafted code may carry units beyond uint256: no amount rather than a crash.
            else -> payment.tokenUnits?.takeIf { it.bitLength() <= 256 }?.let { TokenAmount(it, scannedAsset.decimals) }
        }
        scannedAmount = amount?.takeIf { !it.isZero }
    }

    /** A contact tapped under the address field: that address, straight to the amount. */
    fun onContactPicked(contact: Contact) {
        scannedAmount = null
        resetServerCheck()
        _step.update { if (it is SendStep.Recipient) recipients.step(contact.address.checksummed) else it }
        // A saved contact can be a look-alike of another one: then stay here and show the warning.
        onRecipientContinue()
    }

    fun onRecipientContinue() {
        val current = _step.value as? SendStep.Recipient ?: return
        if (!current.canContinue) return
        val to = (Eip55.check(current.text) as Eip55.Result.Valid).address
        // History may have loaded since the text was checked.
        val lookAlike = recipients.lookAlike(to)
        if (lookAlike != null && current.lookAlike == null) {
            _step.value = current.copy(lookAlike = lookAlike)
            return
        }
        maxChosen = false
        val draft = restored?.takeIf { it.to == to }
        restored = null
        if (draft != null) asset = draft.asset
        // A note written before going back to the address stays with that recipient.
        val written = draft?.note ?: keptNote?.takeIf { it.first == to }?.second.orEmpty()
        keptNote = null
        // An amount from a code (or an interrupted Send) is kept exactly, even when it is finer than a person can type.
        val preset = draft?.let { TokenAmount.parse(it.text, it.asset.decimals) } ?: scannedAmount
        exactAmount = preset?.takeIf { Asset.isFinerThanInput(it) }
        val text = draft?.text ?: preset?.let { if (exactAmount != null) Asset.exactText(it) else asset.plainText(it) }.orEmpty()
        _step.update { SendStep.Amount(to = to, text = text, asset = asset, note = written, scanNote = scanNoteFor(to)) }
        loadBalances()
        prepareNote(to)
    }

    private fun tokenAsset(token: String): Asset? {
        val address = (Eip55.check(token) as? Eip55.Result.Valid)?.address ?: return null
        return rpc.network.assetOf(address)?.takeIf { it != Asset.USDC }
    }

    // --- Note ---

    private val noteSeal = NoteSeal()
    private var noteJob: Job? = null

    /** A note left on the amount step by going back to the address, and the recipient it was written for. */
    private var keptNote: Pair<EvmAddress, String>? = null

    /**
     * Sets up the note for a fresh amount step. The key is looked up only when there is a note to seal or the person
     * asks to add one: looking it up tells the explorer who is about to be paid. Not offered for the own address
     * (nothing to tell yourself), the tutorial's fixed steps, or a network without an explorer.
     */
    private fun prepareNote(to: EvmAddress) {
        noteJob?.cancel()
        val note = (_step.value as? SendStep.Amount)?.note.orEmpty()
        val availability = when {
            to == owner || tutorial || !rpc.network.explorerApiAvailable -> NoteAvailability.Unavailable
            noteSeal.hasKeyFor(to) -> NoteAvailability.Ready
            note.isBlank() -> NoteAvailability.Offered
            else -> null
        }
        if (availability == null) loadNoteKey(to) else updateAmount { it.copy(noteAvailability = availability) }
    }

    /** "Add a note": finds the key to write it to. Also tries again after a failed look-up. */
    fun onAddNote() {
        val current = _step.value as? SendStep.Amount ?: return
        if (current.noteAvailability == NoteAvailability.Offered || current.noteAvailability == NoteAvailability.Failed) {
            loadNoteKey(current.to)
        }
    }

    /** The key comes from the recipient's own past transactions: nothing for them to do. */
    private fun loadNoteKey(to: EvmAddress) {
        noteJob?.cancel()
        noteSeal.clear()
        updateAmount { it.copy(noteAvailability = NoteAvailability.Checking) }
        noteJob = viewModelScope.launch {
            val found = noteRecipients.keyOf(to)
            // An answer about someone the person has left must not replace the key of the current recipient.
            if ((_step.value as? SendStep.Amount)?.to != to) return@launch
            if (found is NoteKey.Ready) {
                noteSeal.keep(to, found.key)
            }
            val availability = when (found) {
                is NoteKey.Ready -> NoteAvailability.Ready
                NoteKey.NotYet -> NoteAvailability.NotYet
                NoteKey.Unavailable -> NoteAvailability.Failed
            }
            updateAmount { it.copy(noteAvailability = availability) }
        }
    }

    fun onNoteChanged(text: String) {
        val limited = NoteSeal.limit(text)
        updateAmount { it.copy(note = limited, error = it.error.takeIf { error -> error != AmountError.NoteNotPossible }) }
    }

    // --- Amount ---

    fun onAmountChanged(text: String) {
        exactAmount = null
        maxChosen = false
        updateAmount { it.copy(text = text, error = null) }
    }

    fun onAssetSelected(choice: Asset) {
        val current = _step.value as? SendStep.Amount ?: return
        if (current.quoting || choice == current.asset) return
        asset = choice
        exactAmount = null
        maxChosen = false
        scannedAmount = null
        updateAmount { it.copy(asset = choice, text = "", error = null) }
    }

    fun onMax() {
        val current = _step.value as? SendStep.Amount ?: return
        val balance = current.balance ?: return
        if (current.asset != Asset.USDC) {
            // The fee is paid in USDC, so the whole EURC / USYC balance can go.
            exactAmount = balance
            maxChosen = true
            updateAmount { it.copy(text = current.asset.plainText(balance), error = null) }
            return
        }
        updateAmount { it.copy(quoting = true, error = null) }
        viewModelScope.launch {
            try {
                val max = planner.maxSendable(owner, current.to, balance, noteSeal.data(current.to, current.note.takeIf { current.canNote }) ?: ByteArray(0))
                exactAmount = max
                maxChosen = true
                // Every digit that will move, dust included: the field shows exactly what is sent.
                updateAmount { it.copy(text = Asset.exactText(max), quoting = false, error = if (max.isZero) AmountError.NotEnoughForFee else null) }
            } catch (_: ChainException) {
                updateAmount { it.copy(quoting = false, error = AmountError.Network) }
            }
        }
    }

    fun onAmountContinue() {
        val current = _step.value as? SendStep.Amount ?: return
        if (current.quoting) return
        val balance = current.balance ?: return
        if (current.balances?.get(Asset.USDC) == null) return
        val typed = exactAmount ?: parseAmount(current.asset, current.text)
        val error = when {
            typed == null -> AmountError.NotANumber
            typed.isZero -> AmountError.Zero
            typed > balance -> AmountError.MoreThanBalance
            else -> null
        }
        if (error != null || typed == null) {
            updateAmount { it.copy(error = error) }
            return
        }
        // What was written goes with the payment, or the person hears that it can't before anything is signed.
        if (current.note.isNotBlank() && !current.canNote) {
            if (current.noteAvailability != NoteAvailability.Checking) {
                updateAmount { it.copy(error = AmountError.NoteNotPossible) }
            }
            return
        }
        updateAmount { it.copy(quoting = true, error = null) }
        val wholeUsdc = maxChosen && current.asset == Asset.USDC
        viewModelScope.launch {
            try {
                // The balance may have changed since the step opened (another payment, a fee): judge against the node's now.
                val fresh = balances.of(owner)
                updateAmount { it.copy(balances = fresh) }
                val usdc = fresh[Asset.USDC] ?: Asset.USDC.zero()
                // A note rides in the transfer's data; it makes the transaction a little bigger, so it is sealed before the
                // fee is measured.
                val note = current.note.trim().takeIf { current.canNote && it.isNotEmpty() }
                val sealed = noteSeal.data(current.to, note)
                // "Max" in USDC: everything but the fee, measured now, with the note as it is now.
                val amount = if (wholeUsdc) planner.maxSendable(owner, current.to, usdc, sealed ?: ByteArray(0)) else typed
                val problem = when {
                    wholeUsdc && amount.isZero -> AmountError.NotEnoughForFee
                    amount > (fresh[current.asset] ?: current.asset.zero()) -> AmountError.MoreThanBalance
                    else -> null
                }
                if (problem != null) {
                    updateAmount { it.copy(quoting = false, error = problem) }
                    return@launch
                }
                if (wholeUsdc) {
                    exactAmount = amount
                    updateAmount { it.copy(text = Asset.exactText(amount)) }
                }
                val quote = planner.quoteTransfer(owner, current.to, current.asset, amount, sealed)
                // For USDC the balance covers amount + fee; for EURC / USYC the USDC balance covers the fee.
                if (!quote.isAffordable(usdc)) {
                    val error = if (current.asset == Asset.USDC) AmountError.NotEnoughForFee else AmountError.NoUsdcForFee
                    updateAmount { it.copy(quoting = false, error = error) }
                } else {
                    val testOffer = !tutorial && TestTransfer.offer(current.asset, amount, isKnownRecipient(current.to))
                    showReview(
                        SendStep.Review(
                            quote, current.asset, amount, current.to, contactBook.nameOf(current.to),
                            lookAlike = recipients.lookAlike(current.to), testOffer = testOffer,
                            note = note.takeIf { sealed != null },
                            scanNote = current.scanNote,
                        ),
                    ) { it is SendStep.Amount && it.to == current.to && it.quoting }
                }
            } catch (_: ChainException) {
                updateAmount { it.copy(quoting = false, error = AmountError.Network) }
            }
        }
    }

    private fun isKnownRecipient(to: EvmAddress): Boolean =
        TestTransfer.isKnown(to, owner, contactBook.contacts.value.map { it.address }, history.state.value.items, history.state.value.recipients)

    /** "Send $1 test first": the small amount goes through the same review, PIN and sending as any transfer. */
    fun onSendTestFirst() {
        val review = _step.value as? SendStep.Review ?: return
        if (!review.testOffer || review.isTest || review.quoting) return
        _step.value = review.copy(quoting = true, problem = false)
        viewModelScope.launch {
            try {
                val test = TestTransfer.amount(review.asset)
                val quote = planner.quoteTransfer(owner, review.recipient, review.asset, test)
                val usdc = balances.of(owner)[Asset.USDC] ?: Asset.USDC.zero()
                if (!quote.isAffordable(usdc)) {
                    _step.update { if (it is SendStep.Review && !it.isTest) it.copy(quoting = false, problem = true) else it }
                    return@launch
                }
                pendingTest = PendingTest(review.amount, wasMax = maxChosen, note = review.note)
                val shown = showReview(
                    SendStep.Review(
                        quote, review.asset, test, review.recipient, review.recipientName,
                        lookAlike = review.lookAlike, isTest = true, scanNote = review.scanNote,
                    ),
                ) {
                    it is SendStep.Review && it.quote === review.quote && it.quoting
                }
                // The person left meanwhile: no test is under way, so nothing is waiting for "the rest".
                if (!shown) pendingTest = null
            } catch (_: ChainException) {
                _step.update { if (it is SendStep.Review && it.quote === review.quote) it.copy(quoting = false, problem = true) else it }
            }
        }
    }

    /** After the test arrived: "Send the rest" starts a fresh review (fresh nonce, fee and balance) for what is left. */
    fun onSendRest() {
        val done = _step.value as? SendStep.Done ?: return
        val pending = pendingTest
        if (!done.testSent || pending == null || done.quotingRest) return
        _step.value = done.copy(quotingRest = true, restError = null)
        viewModelScope.launch {
            try {
                val all = balances.of(owner)
                val usdc = all[Asset.USDC] ?: Asset.USDC.zero()
                val rest = if (pending.wasMax && done.asset == Asset.USDC) {
                    planner.maxSendable(owner, done.to, usdc, noteSeal.data(done.to, pending.note) ?: ByteArray(0))
                } else {
                    TestTransfer.rest(pending.full, TestTransfer.amount(done.asset))
                }
                val balance = all[done.asset] ?: done.asset.zero()
                val error = when {
                    rest.isZero -> AmountError.Zero
                    rest > balance -> AmountError.MoreThanBalance
                    else -> null
                }
                if (error != null) {
                    _step.update { if (it is SendStep.Done) it.copy(quotingRest = false, restError = error) else it }
                    return@launch
                }
                // The note waited for the rest: the small test went without it.
                val sealed = noteSeal.data(done.to, pending.note)
                val quote = planner.quoteTransfer(owner, done.to, done.asset, rest, sealed)
                if (!quote.isAffordable(usdc)) {
                    val failure = if (done.asset == Asset.USDC) AmountError.NotEnoughForFee else AmountError.NoUsdcForFee
                    _step.update { if (it is SendStep.Done) it.copy(quotingRest = false, restError = failure) else it }
                    return@launch
                }
                pendingTest = null
                exactAmount = rest
                maxChosen = pending.wasMax
                restOf = pending.full
                val shown = showReview(
                    SendStep.Review(
                        quote, done.asset, rest, done.to, contactBook.nameOf(done.to), lookAlike = recipients.lookAlike(done.to),
                        note = pending.note.takeIf { sealed != null }, scanNote = scanNoteFor(done.to),
                    ),
                ) { it is SendStep.Done && it.quotingRest }
                if (!shown) restOf = null
            } catch (_: ChainException) {
                _step.update { if (it is SendStep.Done) it.copy(quotingRest = false, restError = AmountError.Network) else it }
            }
        }
    }

    /**
     * Shows [review] only if the screen is still where the work started ([stillThere]): a fee that arrives after the
     * person went elsewhere must not pull them back to a payment they left.
     */
    private fun showReview(review: SendStep.Review, stillThere: (SendStep) -> Boolean): Boolean {
        if (!stillThere(_step.value)) return false
        _step.value = review.copy(big = isBig(review))
        viewModelScope.launch {
            // The user's own names win over explorer names: "You send €25 to Anna".
            val names = contactBook.contacts.value.associate { it.address to it.name }
            val preview = previewer.preview(review.quote).let { it.copy(names = it.names + names) }
            _step.update { if (it is SendStep.Review && it.quote === review.quote) it.copy(preview = preview) else it }
        }
        return true
    }

    /** Read before the first review: the amount step is always there first. Null until then, and while it is off. */
    private var bigPayment: Int? = null

    /** The same number for every asset: 500 means $500, €500 or 500 USYC. */
    private fun isBig(review: SendStep.Review): Boolean =
        bigPayment?.let { review.amount.toBigDecimal() >= it.toBigDecimal() } == true

    /** What "Share receipt" shows, once the payment is in a block. The test transfer gets one too: it is a payment. */
    fun receipt(done: SendStep.Done): Receipt? {
        if (!done.result.confirmed || tutorial) return null
        return Receipt(
            asset = done.asset, amount = done.amount, sent = true, person = done.to, name = done.recipientName,
            timestamp = sentAt ?: return null, network = networkName, explorerUrl = done.result.explorerUrl,
        )
    }

    /** When the last payment of this screen was sent, Unix seconds. */
    private var sentAt: Long? = null

    private fun loadBalances() {
        viewModelScope.launch {
            try {
                val all = balances.of(owner)
                updateAmount { it.copy(balances = all) }
            } catch (_: ChainException) {
                updateAmount { it.copy(error = AmountError.Network) }
            }
        }
    }

    private fun updateAmount(change: (SendStep.Amount) -> SendStep.Amount) {
        _step.update { if (it is SendStep.Amount) change(it) else it }
    }

    // --- Done ---

    fun onSaveContact(name: String) {
        val done = _step.value as? SendStep.Done ?: return
        viewModelScope.launch {
            val result = savingOrNull { contactBook.save(name, done.to) } ?: return@launch
            _step.update {
                if (it !is SendStep.Done) return@update it
                if (result == SaveContact.Saved) it.copy(recipientName = contactBook.nameOf(done.to), saveProblem = null) else it.copy(saveProblem = result)
            }
        }
    }

    // --- Navigation ---

    /** System back. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        when (val current = _step.value) {
            is SendStep.Recipient -> return false
            is SendStep.Amount -> {
                // A fee is being measured for this very step: leaving now would let its answer pull the screen back.
                if (!current.quoting) {
                    noteJob?.cancel()
                    keptNote = current.note.takeIf { it.isNotBlank() }?.let { current.to to it }
                    _step.update { recipients.step(current.to.checksummed, current.scanNote) }
                }
            }
            is SendStep.Review -> {
                // Backing out of the test goes back to the whole sum.
                val amount = pendingTest?.full?.takeIf { current.isTest } ?: current.amount
                // The test goes without the note, which waits with the whole sum.
                val note = (if (current.isTest) pendingTest?.note else current.note).orEmpty()
                pendingTest = null
                restOf = null
                // The amount comes back exactly as it was (a "Max" with dust stays "Max").
                exactAmount = amount.takeIf { Asset.isFinerThanInput(it) }
                val text = if (exactAmount != null) Asset.exactText(amount) else current.asset.plainText(amount)
                _step.update { SendStep.Amount(current.recipient, text, current.asset, note = note, scanNote = current.scanNote) }
                loadBalances()
                prepareNote(current.recipient)
            }
            is SendStep.Countdown -> onCancelCountdown()
            SendStep.Sending -> Unit
            is SendStep.Done, is SendStep.Failed, is SendStep.Scheduled -> return false
        }
        return true
    }

    // Last, so every property above is initialized.
    init {
        // A payment from this screen may already be out, or it is otherwise finished: the arguments it was opened with
        // (a link, a reminder, "Send again") are used up and must not fill in the same payment a second time.
        val sent = drafts.sentHash
        if (sent == null && !drafts.finished) {
            // "Send again" from history: the recipient is filled in, still checked like a typed address.
            savedState.get<String>(TO_ARG)?.let(::onRecipientChanged)
            // After the recipient: typing an address clears a preset amount.
            savedState.get<String>(AMOUNT_ARG)?.let { scannedAmount = parseAmount(asset, it)?.takeIf { amount -> !amount.isZero } }
            // An `ethereum:` payment link opened from another app: read like a scanned code (address, asset, amount).
            savedState.get<String>(REQUEST_ARG)?.let(PaymentLink::fromArg)?.let(::onScanned)
            // A reminder was tapped (or "Send now" in the schedule list): fill in what was planned. It is still an
            // ordinary Send: the recipient is checked again, the fee is fresh, and PIN or fingerprint is asked.
            savedState.get<String>(SCHEDULED_ARG)?.let { id ->
                viewModelScope.launch {
                    // A file that can't be read just now leaves the screen empty; the reminder stays saved.
                    val transfer = savingOrNull { scheduledTransfers.get(id) }?.takeIf { it.chainId == rpc.network.chainId }
                        ?: return@launch
                    scheduled = transfer
                    asset = transfer.asset
                    onRecipientChanged(transfer.to.checksummed)
                    scannedAmount = transfer.amount.takeIf { !it.isZero }
                }
            }
        }
        // The system closed the app while this Send was open: the address comes back on the first step (checked again),
        // and the amount, token and note are filled in when the person continues. Never anything signed.
        if (sent == null) {
            drafts.restore()?.let { draft ->
                restored = draft
                scanWarning = draft.scanNote?.let { draft.to to it }
                onRecipientChanged(draft.to.checksummed)
            }
        } else {
            val url = "${rpc.network.explorerUrl}/tx/$sent"
            _step.value = SendStep.Failed(SendResult.Failed(SendFailure.Unknown, url), interrupted = true)
        }
        viewModelScope.launch { _step.collect(drafts::save) }
        viewModelScope.launch { settings.bigPayment.collect { bigPayment = it } }
        viewModelScope.holdWhilePaying(_step.map { it is SendStep.Countdown || it == SendStep.Sending })
        // History is the main source of look-alikes; contacts load a few ms after start. Re-check as they arrive,
        // keeping the tick only if the warning is about the same known address.
        viewModelScope.launch { history.refresh() }
        viewModelScope.launch {
            combine(contactBook.contacts, history.state) { _, _ -> }.collect {
                _step.update { current ->
                    if (current !is SendStep.Recipient) return@update current
                    val fresh = recipients.step(current.text, current.scanNote)
                    fresh.copy(lookAlikeChecked = current.lookAlikeChecked && fresh.lookAlike?.known == current.lookAlike?.known)
                }
            }
        }
    }

    override fun onCleared() = approval.clear()

    companion object {
        /** Navigation argument: the [Asset] name to start with. */
        const val ASSET_ARG = "asset"

        /** Navigation argument: a recipient address to start with. */
        const val TO_ARG = "to"

        /** Navigation argument: an amount to start with, as a person would type it ("1"). */
        const val AMOUNT_ARG = "amount"

        /** Navigation argument: a payment link from another app, packed with `PaymentLink.toArg`. */
        const val REQUEST_ARG = "request"

        /** Navigation argument: true when opened from the first-transfer tutorial. */
        const val TUTORIAL_ARG = "tutorial"

        /** Navigation argument: the id of a scheduled transfer to send now. */
        const val SCHEDULED_ARG = "scheduled"

        /** Navigation argument: true to open with the QR scanner on (the icon's "Scan" shortcut). */
        const val SCAN_ARG = "scan"
    }
}
