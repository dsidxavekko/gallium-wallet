package app.gallium.wallet.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.SeedVault
import dagger.hilt.android.lifecycle.HiltViewModel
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
    data class ShowPhrase(val words: List<String>, val retry: Boolean = false) : OnboardingStep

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

    data object Saving : OnboardingStep
    data class Done(val imported: Boolean) : OnboardingStep
    data object Error : OnboardingStep
}

/**
 * Two flows that end in a saved wallet:
 * - new: welcome → warning → show phrase → quiz → save
 * - import: welcome → enter phrase → confirm address → save
 * The phrase lives only in this ViewModel until it is saved; then it is encrypted and the copy here is dropped.
 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val walletFactory: HdWalletFactory,
    private val seedVault: SeedVault,
) : ViewModel() {

    private val _step = MutableStateFlow<OnboardingStep>(OnboardingStep.Welcome)
    val step: StateFlow<OnboardingStep> = _step.asStateFlow()

    private var phrase: SeedPhrase? = null
    private var quiz: SeedQuiz? = null
    private var questionIndex = 0
    private var importing = false
    private var entry = PhraseEntry.empty()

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
        quiz = SeedQuiz(words)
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
        if (questionIndex < currentQuiz.questions.size) showQuestion() else saveWallet()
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

    fun onImportConfirmed() = saveWallet()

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
            OnboardingStep.Saving -> Unit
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

    private fun saveWallet() {
        val toSave = phrase ?: return
        _step.update { OnboardingStep.Saving }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { seedVault.save(toSave, walletFactory.address(toSave)) }.isSuccess
            }
            if (ok) {
                val wasImport = importing
                phrase = null
                quiz = null
                entry = PhraseEntry.empty()
                _step.update { OnboardingStep.Done(imported = wasImport) }
            } else {
                _step.update { OnboardingStep.Error }
            }
        }
    }
}
