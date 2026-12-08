package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.SigningApproval
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface PhraseStep {
    /** Nobody may be watching; the button asks for the PIN or fingerprint. */
    data object Warning : PhraseStep

    data class Words(val words: List<String>) : PhraseStep {
        /** Never print the words (logs, crash reports). */
        override fun toString(): String = "Words(words=${words.size})"
    }
}

/**
 * Settings → "Show recovery phrase": a warning first, then the PIN or fingerprint, then the words. Only in the real
 * wallet. The words live in this ViewModel only while they are on screen, and are dropped when the person leaves.
 */
@HiltViewModel
class RecoveryPhraseViewModel internal constructor(
    seedVault: SeedVault,
    private val active: ActiveProfile,
    io: CoroutineDispatcher,
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, active: ActiveProfile) : this(seedVault, active, Dispatchers.IO)

    private val _step = MutableStateFlow<PhraseStep>(PhraseStep.Warning)
    val step: StateFlow<PhraseStep> = _step.asStateFlow()

    val approval = SigningApproval(seedVault, viewModelScope, io) { phrase ->
        // The decoy never offers this screen; if it is reached anyway, show nothing.
        if (!active.isDecoy) _step.value = PhraseStep.Words(phrase.words)
    }

    /** Leaves the words (the app went to the background, or the person is done): back to the warning. */
    fun hide() {
        approval.cancel()
        _step.value = PhraseStep.Warning
    }

    /** Back from the PIN pad or the words. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        return false
    }

    override fun onCleared() {
        _step.value = PhraseStep.Warning
        approval.clear()
    }
}
