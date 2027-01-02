package app.gallium.wallet.feature.onboarding

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.CloudBackup
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.data.RestoreResult
import app.gallium.wallet.core.data.SeedQuiz
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.canUseStrongBiometrics
import app.gallium.wallet.core.data.PinBuffer
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.crypto.Cipher
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface OnboardingStep {
    data object Welcome : OnboardingStep

    /**
     * Instead of [Welcome] when an earlier version of the app left a wallet here that this one can't open: it has to be
     * restored from its phrase. [address] is null when it can't be read.
     */
    data class OldWallet(val address: EvmAddress?) : OnboardingStep

    data object Warning : OnboardingStep

    /** [retry] is true after a wrong quiz answer sent the user back to the phrase. */
    data class ShowPhrase(val words: List<String>, val retry: Boolean = false) : OnboardingStep {
        /** No words: a step must never end up in a log or a crash report. */
        override fun toString(): String = "ShowPhrase(words=${words.size}, retry=$retry)"
    }

    data class Verify(val question: SeedQuiz.Question, val number: Int, val total: Int) : OnboardingStep

    /**
     * Import: [invalid] are slots with words outside the wordlist; [badChecksum] when all words are known but don't
     * form a phrase. [canContinue] only when every word, the one being typed too, is known and the phrase is valid.
     */
    data class Import(
        val entry: PhraseEntry,
        val suggestions: List<String>,
        val invalid: Set<Int>,
        val badChecksum: Boolean,
        val canContinue: Boolean = entry.isComplete && invalid.isEmpty() && !badChecksum,
    ) : OnboardingStep

    /** Shows the derived address so the user can compare it with their other wallet. */
    data class ConfirmImport(val address: EvmAddress) : OnboardingStep

    /** First PIN entry. [error] explains why the previous try was refused. */
    data class CreatePin(val entered: Int, val error: PinError? = null) : OnboardingStep
    data class ConfirmPin(val entered: Int) : OnboardingStep

    /** Restore from Google Drive: what it does; the button asks Google for access. */
    data object RestoreIntro : OnboardingStep

    /** The screen is asking Google for access to the hidden Drive folder. */
    data object RestoreConnecting : OnboardingStep

    /** [wrong] is true after the last password did not open the backup. */
    data class RestorePassword(val wrong: Boolean = false) : OnboardingStep

    data object Restoring : OnboardingStep

    data class RestoreFailed(val reason: RestoreFailure) : OnboardingStep

    data object Saving : OnboardingStep

    /** Offered after saving, only on devices with an enrolled strong fingerprint or face sensor. */
    data class EnableBiometrics(val busy: Boolean = false) : OnboardingStep

    data class Done(val imported: Boolean) : OnboardingStep
    data object Error : OnboardingStep
}

enum class PinError { Weak, Mismatch }

enum class RestoreFailure { Google, NoBackup, Damaged, Network }

/**
 * Three flows that end in a saved wallet:
 * - new: welcome → warning → show phrase → quiz → PIN → save → biometrics?
 * - import: welcome → enter phrase → confirm address → PIN → save → biometrics?
 * - restore: welcome → Google access → backup password → confirm address → PIN → save → biometrics?
 * The phrase and PIN live only in this ViewModel until the wallet is saved; then they are wiped here.
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val walletFactory: HdWalletFactory,
    private val seedVault: SeedVault,
    @ApplicationContext private val context: Context,
    private val cloudBackup: CloudBackup,
    /** Holds one flag only ("a new phrase was shown"), never the phrase: these bundles can be written to disk. */
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    /** See [OnboardingStep.OldWallet]. Only its own phrase opens it again; any other wallet needs it erased first. */
    private val oldWallet = seedVault.oldWallet()

    /** Where every flow starts, and where Back leads to. */
    private val firstStep: OnboardingStep = oldWallet?.let { OnboardingStep.OldWallet(it.address) } ?: OnboardingStep.Welcome

    private val _step = MutableStateFlow(firstStep)
    val step: StateFlow<OnboardingStep> = _step.asStateFlow()

    /**
     * True when the app was closed (the process ended) while a new phrase was on screen and before the wallet was
     * saved. That phrase lived only in memory and is gone; the next one will be different, so the person is told to
     * cross out any words they wrote down instead of the app starting over without a word.
     */
    private val _phraseLost = MutableStateFlow(savedState.get<Boolean>(PHRASE_SHOWN) == true)
    val phraseLost: StateFlow<Boolean> = _phraseLost.asStateFlow()

    private val _askReplace = MutableStateFlow(false)

    /** True while the person is asked whether the old wallet may be deleted. */
    val askReplace: StateFlow<Boolean> = _askReplace.asStateFlow()

    /** Agreeing deletes the old wallet and closes the app; it opens again as if just installed. */
    fun onReplaceAnswer(agreed: Boolean) {
        if (!_askReplace.value) return
        _askReplace.value = false
        if (agreed && runCatching { seedVault.eraseOldWallet() }.isFailure) _step.update { OnboardingStep.Error }
    }

    fun onPhraseLostSeen() {
        _phraseLost.value = false
        savedState[PHRASE_SHOWN] = false
    }

    private var phrase: SeedPhrase? = null
    private var quiz: SeedQuiz? = null
    private var questionIndex = 0
    private var importing = false
    private var restored = false
    private var googleToken: String? = null

    /** Kept here because the screen is built again after a rotation or an unlock, on the same step. */
    private var googleAsked = false
    private var entry = PhraseEntry.empty()
    private val pinInput = PinBuffer(PinRules.LENGTH)

    /** The PIN chosen on the first screen; kept until biometrics are set up or skipped. */
    private var chosenPin: CharArray? = null

    // --- New wallet ---

    fun onCreateWallet() {
        if (oldWallet != null) {
            _askReplace.value = true
            return
        }
        importing = false
        restored = false
        _step.update { OnboardingStep.Warning }
    }

    fun onWarningAccepted() {
        val newPhrase = phrase ?: walletFactory.generate(12).also { phrase = it }
        savedState[PHRASE_SHOWN] = true
        _step.update { OnboardingStep.ShowPhrase(newPhrase.words) }
    }

    fun onPhraseWrittenDown() {
        val words = phrase?.words ?: return
        quiz = SeedQuiz(words, SeedQuiz.decoysFrom(walletFactory))
        questionIndex = 0
        showQuestion()
    }

    fun onAnswer(word: String) {
        // A second tap can land on a question that is still animating out, after the quiz has moved on.
        val shown = _step.value as? OnboardingStep.Verify ?: return
        if (word !in shown.question.options) return
        val currentQuiz = quiz ?: return
        val question = currentQuiz.questions.getOrNull(questionIndex) ?: return
        if (word != question.answer) {
            _step.update { OnboardingStep.ShowPhrase(phrase!!.words, retry = true) }
            return
        }
        questionIndex++
        if (questionIndex < currentQuiz.questions.size) showQuestion() else startPin()
    }

    // --- Import ---

    fun onImportWallet() {
        importing = true
        restored = false
        phrase = null
        entry = PhraseEntry.empty()
        publishEntry()
    }

    fun onKey(letter: Char) = updateEntry { it.type(letter) }
    fun onBackspace() = updateEntry { it.backspace() }
    fun onNextWord() = updateEntry { it.next() }
    fun onSuggestion(word: String) = updateEntry { it.fill(word) }
    fun onSlotSelected(index: Int) = updateEntry { it.select(index) }
    fun onWordCount(count: Int) = updateEntry { it.withCount(count) }
    fun onPaste(text: String) = updateEntry { entry ->
        entry.paste(text) { words -> SeedPhrase.parse(words.joinToString(" "))?.let(walletFactory::isValid) == true }
    }

    fun onImportContinue() {
        val current = _step.value as? OnboardingStep.Import ?: return
        if (!current.canContinue) return
        val parsed = SeedPhrase.parse(entry.words.joinToString(" ")) ?: return
        if (!walletFactory.isValid(parsed)) return
        phrase = parsed
        _step.update { OnboardingStep.ConfirmImport(walletFactory.address(parsed)) }
    }

    /** Any phrase but the old wallet's own means another wallet: the old one has to go first, if the person agrees. */
    fun onImportConfirmed() {
        val shown = _step.value as? OnboardingStep.ConfirmImport ?: return
        // Read again: the first time the phone's Keystore may have been busy, which looks like an unknown address.
        if (oldWallet != null && seedVault.oldWallet()?.address != shown.address) _askReplace.value = true else startPin()
    }

    // --- Restore from Google Drive ---

    fun onRestoreFromDrive() {
        importing = true
        restored = false
        phrase = null
        _step.update { OnboardingStep.RestoreIntro }
    }

    fun onRestoreContinue() {
        if (_step.value != OnboardingStep.RestoreIntro) return
        googleAsked = false
        _step.update { OnboardingStep.RestoreConnecting }
    }

    /** True once per visit to [OnboardingStep.RestoreConnecting]: the screen then opens Google's consent without a tap. */
    fun takeGoogleRequest(): Boolean {
        if (_step.value != OnboardingStep.RestoreConnecting || googleAsked) return false
        googleAsked = true
        return true
    }

    fun onGoogleToken(token: String) {
        if (_step.value != OnboardingStep.RestoreConnecting) return
        googleToken = token
        _step.update { OnboardingStep.RestorePassword() }
    }

    fun onGoogleFailed() {
        if (_step.value == OnboardingStep.RestoreConnecting) _step.update { OnboardingStep.RestoreFailed(RestoreFailure.Google) }
    }

    /** Wipes [password]. */
    fun onRestorePassword(password: CharArray) {
        val token = googleToken
        if (token == null || _step.value !is OnboardingStep.RestorePassword) {
            password.fill('\u0000')
            return
        }
        _step.update { OnboardingStep.Restoring }
        viewModelScope.launch {
            when (val result = cloudBackup.restore(password, token)) {
                is RestoreResult.Found -> {
                    googleToken = null
                    // A phrase that opens but is not a valid BIP-39 phrase is a damaged backup, never a wallet.
                    if (walletFactory.isValid(result.phrase)) {
                        phrase = result.phrase
                        restored = true
                        _step.update { OnboardingStep.ConfirmImport(walletFactory.address(result.phrase)) }
                    } else {
                        _step.update { OnboardingStep.RestoreFailed(RestoreFailure.Damaged) }
                    }
                }
                RestoreResult.WrongPassword -> _step.update { OnboardingStep.RestorePassword(wrong = true) }
                RestoreResult.NoBackup -> failRestore(RestoreFailure.NoBackup)
                RestoreResult.Damaged -> failRestore(RestoreFailure.Damaged)
                RestoreResult.NeedsGoogle -> failRestore(RestoreFailure.Google)
                RestoreResult.Failed -> failRestore(RestoreFailure.Network)
            }
        }
    }

    private fun failRestore(reason: RestoreFailure) {
        googleToken = null
        _step.update { OnboardingStep.RestoreFailed(reason) }
    }

    // --- PIN ---

    fun onPinDigit(digit: Char) {
        val current = _step.value
        if (current !is OnboardingStep.CreatePin && current !is OnboardingStep.ConfirmPin) return
        pinInput.append(digit)
        if (!pinInput.isFull) {
            publishPin()
            return
        }
        val typed = pinInput.copy()
        pinInput.clear()
        when (current) {
            is OnboardingStep.CreatePin -> if (PinRules.isWeak(typed)) {
                typed.fill('\u0000')
                _step.update { OnboardingStep.CreatePin(0, PinError.Weak) }
            } else {
                chosenPin = typed
                _step.update { OnboardingStep.ConfirmPin(0) }
            }
            else -> if (typed.contentEquals(chosenPin)) {
                typed.fill('\u0000')
                saveWallet()
            } else {
                typed.fill('\u0000')
                wipePin()
                _step.update { OnboardingStep.CreatePin(0, PinError.Mismatch) }
            }
        }
    }

    fun onPinBackspace() {
        val current = _step.value
        if (current !is OnboardingStep.CreatePin && current !is OnboardingStep.ConfirmPin) return
        pinInput.backspace()
        publishPin()
    }

    // --- Biometrics ---

    /** Cipher for the biometric sheet, or null if the key can't be created (then the step is skipped). */
    fun biometricCipher(): Cipher? =
        runCatching { seedVault.biometricCipherForEnroll() }.getOrNull().also { if (it == null) finish() }

    fun onBiometricAuthenticated(cipher: Cipher) {
        // A copy of its own, as in saveWallet().
        val pin = chosenPin?.copyOf() ?: return finish()
        _step.update { OnboardingStep.EnableBiometrics(busy = true) }
        viewModelScope.launch {
            try {
                // On failure the wallet still works with the PIN; biometrics can be turned on later in Settings.
                withContext(Dispatchers.IO) { runCatching { seedVault.enableBiometrics(cipher, pin) } }
            } finally {
                pin.fill('\u0000')
            }
            finish()
        }
    }

    fun onSkipBiometrics() = finish()

    // --- Shared ---

    /** System back: steps back through the flow. Returns false when there is nothing to go back to. */
    fun onBack(): Boolean {
        when (val current = _step.value) {
            OnboardingStep.Warning, is OnboardingStep.Import -> {
                if (current is OnboardingStep.Import) clearImport()
                _step.update { firstStep }
            }
            is OnboardingStep.ShowPhrase -> _step.update { OnboardingStep.Warning }
            is OnboardingStep.Verify -> _step.update { OnboardingStep.ShowPhrase(phrase!!.words) }
            is OnboardingStep.ConfirmImport -> {
                phrase = null
                if (restored) {
                    restored = false
                    importing = false
                    _step.update { firstStep }
                } else {
                    publishEntry()
                }
            }
            OnboardingStep.RestoreIntro, OnboardingStep.RestoreConnecting, is OnboardingStep.RestorePassword,
            is OnboardingStep.RestoreFailed -> {
                googleToken = null
                importing = false
                _step.update { firstStep }
            }
            OnboardingStep.Restoring -> Unit
            OnboardingStep.Error -> {
                clearImport()
                _step.update { firstStep }
            }
            is OnboardingStep.CreatePin -> {
                pinInput.clear()
                val back = phrase ?: return true
                _step.update {
                    if (importing) OnboardingStep.ConfirmImport(walletFactory.address(back)) else OnboardingStep.ShowPhrase(back.words)
                }
            }
            is OnboardingStep.ConfirmPin -> {
                pinInput.clear()
                wipePin()
                _step.update { OnboardingStep.CreatePin(0) }
            }
            OnboardingStep.Saving, is OnboardingStep.EnableBiometrics -> Unit
            OnboardingStep.Welcome, is OnboardingStep.OldWallet, is OnboardingStep.Done -> return false
        }
        return true
    }

    private fun updateEntry(change: (PhraseEntry) -> PhraseEntry) {
        if (_step.value !is OnboardingStep.Import) return
        entry = change(entry)
        publishEntry()
    }

    private fun publishEntry() {
        val suggestions = walletFactory.suggest(entry.currentWord)
        // The word being typed is flagged only once no word of the list can come out of it any more.
        val deadEnd = entry.currentWord.isNotEmpty() && suggestions.isEmpty() &&
            !walletFactory.isValidWord(entry.currentWord)
        val invalid = entry.invalidPositions(walletFactory::isValidWord) +
            if (deadEnd) setOf(entry.current) else emptySet()
        val allKnown = entry.isComplete && entry.words.all(walletFactory::isValidWord)
        val valid = allKnown &&
            SeedPhrase.parse(entry.words.joinToString(" "))?.let(walletFactory::isValid) == true
        _step.update {
            OnboardingStep.Import(
                entry = entry,
                suggestions = suggestions,
                invalid = invalid,
                badChecksum = allKnown && !valid,
                canContinue = valid && invalid.isEmpty(),
            )
        }
    }

    private fun clearImport() {
        entry = PhraseEntry.empty()
        phrase = null
    }

    private fun showQuestion() {
        val questions = quiz!!.questions
        _step.update { OnboardingStep.Verify(questions[questionIndex], questionIndex + 1, questions.size) }
    }

    private fun startPin() {
        pinInput.clear()
        wipePin()
        _step.update { OnboardingStep.CreatePin(0) }
    }

    private fun publishPin() {
        _step.update {
            when (it) {
                is OnboardingStep.CreatePin -> OnboardingStep.CreatePin(pinInput.size)
                is OnboardingStep.ConfirmPin -> OnboardingStep.ConfirmPin(pinInput.size)
                else -> it
            }
        }
    }

    private fun wipePin() {
        chosenPin?.fill('\u0000')
        chosenPin = null
    }

    private fun finish() {
        wipePin()
        _step.update { OnboardingStep.Done(imported = importing) }
    }

    private fun saveWallet() {
        val toSave = phrase ?: return
        // The vault gets its own copy: clearing this ViewModel (a rotation is enough) wipes chosenPin while the
        // blocking save may still be reading it, and the wallet would be locked with the wiped value.
        val pin = chosenPin?.copyOf() ?: return
        _step.update { OnboardingStep.Saving }
        viewModelScope.launch {
            val ok = try {
                withContext(Dispatchers.IO) {
                    runCatching { seedVault.save(toSave, walletFactory.address(toSave), pin) }.isSuccess
                }
            } finally {
                pin.fill('\u0000')
            }
            if (ok) {
                savedState[PHRASE_SHOWN] = false
                phrase = null
                quiz = null
                entry = PhraseEntry.empty()
                if (canUseStrongBiometrics(context)) {
                    _step.update { OnboardingStep.EnableBiometrics() }
                } else {
                    finish()
                }
            } else {
                wipePin()
                _step.update { OnboardingStep.Error }
            }
        }
    }

    private companion object {
        const val PHRASE_SHOWN = "phrase_shown"
    }

    override fun onCleared() {
        googleToken = null
        pinInput.clear()
        wipePin()
    }
}
