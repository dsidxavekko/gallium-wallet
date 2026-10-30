package app.gallium.wallet.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    data object Saving : OnboardingStep
    data object Done : OnboardingStep
    data object Error : OnboardingStep
}

/**
 * New wallet flow: welcome → warning → show phrase → quiz → save.
 * The phrase lives only in this ViewModel until the quiz is passed; then it is encrypted and stored.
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

    fun onCreateWallet() = _step.update { OnboardingStep.Warning }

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

    /** System back: steps back through the flow. Returns false when there is nothing to go back to. */
    fun onBack(): Boolean {
        val previous = when (val current = _step.value) {
            OnboardingStep.Warning -> OnboardingStep.Welcome
            is OnboardingStep.ShowPhrase -> OnboardingStep.Warning
            is OnboardingStep.Verify -> OnboardingStep.ShowPhrase(phrase!!.words)
            OnboardingStep.Error -> OnboardingStep.Welcome
            else -> return current != OnboardingStep.Welcome && current != OnboardingStep.Done
        }
        _step.update { previous }
        return true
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
                phrase = null
                quiz = null
                _step.update { OnboardingStep.Done }
            } else {
                _step.update { OnboardingStep.Error }
            }
        }
    }
}
