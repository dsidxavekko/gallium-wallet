package app.gallium.wallet.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.HdWalletFactory
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.SeedQuiz
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SigningApproval
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface BackupStep {
    /** What this is and why; the button asks for the PIN or fingerprint. */
    data object Intro : BackupStep

    data class Question(val question: SeedQuiz.Question, val number: Int, val total: Int) : BackupStep

    data object Passed : BackupStep

    data object Failed : BackupStep
}

/**
 * "Do you still have your recovery phrase?" The person unlocks the wallet (PIN or fingerprint), then picks
 * three of its words out of four choices each. The phrase is never shown: this only proves the paper copy exists.
 * The phrase itself is dropped as soon as the questions are built.
 */
@HiltViewModel
class BackupCheckViewModel internal constructor(
    seedVault: SeedVault,
    private val markChecked: suspend (now: Long) -> Unit,
    private val now: () -> Long,
    io: CoroutineDispatcher,
    /** Wordlist words not to be confused with the phrase: the wrong choices. */
    decoys: () -> List<String>,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, settings: AppSettings, walletFactory: HdWalletFactory) :
        this(seedVault, settings::markBackupChecked, System::currentTimeMillis, Dispatchers.IO, { SeedQuiz.decoysFrom(walletFactory) })

    private val _step = MutableStateFlow<BackupStep>(BackupStep.Intro)
    val step: StateFlow<BackupStep> = _step.asStateFlow()

    private var quiz: SeedQuiz? = null
    private var questionIndex = 0

    val approval = SigningApproval(seedVault, viewModelScope, io) { phrase ->
        quiz = SeedQuiz(phrase.words, decoys())
        questionIndex = 0
        showQuestion()
    }

    private fun showQuestion() {
        val current = checkNotNull(quiz)
        _step.value = BackupStep.Question(current.questions[questionIndex], questionIndex + 1, current.questions.size)
    }

    fun onAnswer(word: String) {
        val current = quiz ?: return
        if (word != current.questions[questionIndex].answer) {
            quiz = null
            _step.value = BackupStep.Failed
            return
        }
        questionIndex++
        if (questionIndex < current.questions.size) {
            showQuestion()
        } else {
            quiz = null
            viewModelScope.launch { markChecked(now()) }
            _step.value = BackupStep.Passed
        }
    }

    fun onTryAgain() {
        quiz = null
        _step.value = BackupStep.Intro
    }

    /** Back from the PIN pad or a question. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        return when (_step.value) {
            is BackupStep.Question -> {
                onTryAgain()
                true
            }
            else -> false
        }
    }

    override fun onCleared() {
        quiz = null
        approval.clear()
    }
}
