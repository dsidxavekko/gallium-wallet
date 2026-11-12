package app.gallium.wallet.feature.onboarding

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.PinRules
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
    data object Warning : OnboardingStep

    /** [retry] is true after a wrong quiz answer sent the user back to the phrase. */
    data class ShowPhrase(val words: List<String>, val retry: Boolean = false) : OnboardingStep {
        /** No words: a step must never end up in a log or a crash report. */
        override fun toString(): String = "ShowPhrase(words=${words.size}, retry=$retry)"
    }

    data class Verify(val question: SeedQuiz.Question, val number: Int, val total: Int) : OnboardingStep

    /** Import: [invalid] are slots with words outside the wordlist; [badChecksum] when all words are known but don't form a phrase. */
    data class Import(
        val entry: PhraseEntry,
        val suggestions: List<String>,
        val invalid: Set<Int>,
        val badChecksum: Boolean,
    ) : OnboardingStep {
        val canContinue: Boolean get() = entry.isComplete && invalid.isEmpty() && !badChecksum
    }

    /** Shows the derived address so the user can compare it with their other wallet. */
    data class ConfirmImport(val address: EvmAddress) : OnboardingStep

    /** First PIN entry. [error] explains why the previous try was refused. */
    data class CreatePin(val entered: Int, val error: PinError? = null) : OnboardingStep
    data class ConfirmPin(val entered: Int) : OnboardingStep

    data object Saving : OnboardingStep

    /** Offered after saving, only on devices with an enrolled strong fingerprint or face sensor. */
    data class EnableBiometrics(val busy: Boolean = false) : OnboardingStep

    data class Done(val imported: Boolean) : OnboardingStep
    data object Error : OnboardingStep
}

enum class PinError { Weak, Mismatch }

/**
 * Two flows that end in a saved wallet:
 * - new: welcome → warning → show phrase → quiz → PIN → save → biometrics?
 * - import: welcome → enter phrase → confirm address → PIN → save → biometrics?
 * The phrase and PIN live only in this ViewModel until the wallet is saved; then they are wiped here.
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val walletFactory: HdWalletFactory,
    private val seedVault: SeedVault,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _step = MutableStateFlow<OnboardingStep>(OnboardingStep.Welcome)
    val step: StateFlow<OnboardingStep> = _step.asStateFlow()

    private var phrase: SeedPhrase? = null
    private var quiz: SeedQuiz? = null
    private var questionIndex = 0
    private var importing = false
    private var entry = PhraseEntry.empty()
    private val pinInput = PinBuffer(PinRules.LENGTH)

    /** The PIN chosen on the first screen; kept until biometrics are set up or skipped. */
    private var chosenPin: CharArray? = null

    // --- New wallet ---

    fun onCreateWallet() {
        importing = false
        _step.update { OnboardingStep.Warning }
    }

    fun onWarningAccepted() {
        val newPhrase = phrase ?: walletFactory.generate(12).also { phrase = it }
        _step.update { OnboardingStep.ShowPhrase(newPhrase.words) }
    }

    fun onPhraseWrittenDown() {
        val words = phrase?.words ?: return
        quiz = SeedQuiz(words, SeedQuiz.decoysFrom(walletFactory))
        questionIndex = 0
        showQuestion()
    }

    fun onAnswer(word: String) {
        val currentQuiz = quiz ?: return
        val question = currentQuiz.questions[questionIndex]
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
    fun onPaste(text: String) = updateEntry { it.paste(text) }

    fun onImportContinue() {
        val current = _step.value as? OnboardingStep.Import ?: return
        if (!current.canContinue) return
        val parsed = SeedPhrase.parse(entry.words.joinToString(" ")) ?: return
        phrase = parsed
        _step.update { OnboardingStep.ConfirmImport(walletFactory.address(parsed)) }
    }

    fun onImportConfirmed() = startPin()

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
                typed.fill('0')
                _step.update { OnboardingStep.CreatePin(0, PinError.Weak) }
            } else {
                chosenPin = typed
                _step.update { OnboardingStep.ConfirmPin(0) }
            }
            else -> if (typed.contentEquals(chosenPin)) {
                typed.fill('0')
                saveWallet()
            } else {
                typed.fill('0')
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
        val pin = chosenPin ?: return finish()
        _step.update { OnboardingStep.EnableBiometrics(busy = true) }
        viewModelScope.launch {
            // On failure the wallet still works with the PIN; biometrics can be turned on later in Settings.
            withContext(Dispatchers.IO) { runCatching { seedVault.enableBiometrics(cipher, pin) } }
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
                _step.update { OnboardingStep.Welcome }
            }
            is OnboardingStep.ShowPhrase -> _step.update { OnboardingStep.Warning }
            is OnboardingStep.Verify -> _step.update { OnboardingStep.ShowPhrase(phrase!!.words) }
            is OnboardingStep.ConfirmImport -> {
                phrase = null
                publishEntry()
            }
            OnboardingStep.Error -> {
                clearImport()
                _step.update { OnboardingStep.Welcome }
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
            OnboardingStep.Welcome, is OnboardingStep.Done -> return false
        }
        return true
    }

    private fun updateEntry(change: (PhraseEntry) -> PhraseEntry) {
        if (_step.value !is OnboardingStep.Import) return
        entry = change(entry)
        publishEntry()
    }

    private fun publishEntry() {
        val invalid = entry.invalidPositions(walletFactory::isValidWord)
        val allKnown = entry.isComplete && entry.words.all(walletFactory::isValidWord)
        val badChecksum = allKnown &&
            SeedPhrase.parse(entry.words.joinToString(" "))?.let { !walletFactory.isValid(it) } ?: true
        _step.update {
            OnboardingStep.Import(
                entry = entry,
                suggestions = walletFactory.suggest(entry.currentWord),
                invalid = invalid,
                badChecksum = badChecksum,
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
        chosenPin?.fill('0')
        chosenPin = null
    }

    private fun finish() {
        wipePin()
        _step.update { OnboardingStep.Done(imported = importing) }
    }

    private fun saveWallet() {
        val toSave = phrase ?: return
        val pin = chosenPin ?: return
        _step.update { OnboardingStep.Saving }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { seedVault.save(toSave, walletFactory.address(toSave), pin) }.isSuccess
            }
            if (ok) {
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

    override fun onCleared() {
        pinInput.clear()
        wipePin()
    }
}
