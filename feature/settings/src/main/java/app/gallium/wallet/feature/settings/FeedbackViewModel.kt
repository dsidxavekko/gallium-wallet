package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.crypto.HdWalletFactory
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class FeedbackStep { Editing, Sending, Sent }

data class FeedbackState(
    val text: String = "",
    val step: FeedbackStep = FeedbackStep.Editing,
    /** The last attempt didn't reach the server. The text stays, so it can be sent again. */
    val failed: Boolean = false,
    /** The text looks like a recovery phrase or a private key: it is never sent. */
    val looksSecret: Boolean = false,
) {
    val canSend: Boolean get() = step == FeedbackStep.Editing && text.isNotBlank() && !looksSecret
}

/**
 * Settings → "Send feedback": free text to the app's publisher through the Gallium server. Only the trimmed text and
 * the app's version name are sent, and only when the person taps Send. Text that looks like a recovery phrase or a
 * private key is held back ([SecretText]).
 */
@HiltViewModel
class FeedbackViewModel @Inject constructor(
    private val inbox: InboxApi,
    private val words: HdWalletFactory,
) : ViewModel() {

    private val _state = MutableStateFlow(FeedbackState())
    val state: StateFlow<FeedbackState> = _state.asStateFlow()

    fun onTextChange(text: String) {
        val capped = text.take(InboxApi.FEEDBACK_MAX)
        _state.update {
            if (it.step != FeedbackStep.Editing) {
                it
            } else {
                it.copy(text = capped, failed = false, looksSecret = SecretText.looksSecret(capped, words::isValidWord))
            }
        }
    }

    /** Sends the text with [appVersion] (the installed version name, or null if unknown). */
    fun onSend(appVersion: String?) {
        val current = _state.value
        if (!current.canSend) return
        // Checked again right before sending, whatever the screen showed.
        if (SecretText.looksSecret(current.text, words::isValidWord)) {
            _state.value = current.copy(looksSecret = true)
            return
        }
        _state.value = current.copy(step = FeedbackStep.Sending, failed = false)
        viewModelScope.launch {
            _state.value = try {
                inbox.sendFeedback(current.text.trim(), appVersion)
                _state.value.copy(step = FeedbackStep.Sent)
            } catch (_: ChainException) {
                _state.value.copy(step = FeedbackStep.Editing, failed = true)
            } catch (_: IllegalArgumentException) {
                _state.value.copy(step = FeedbackStep.Editing, failed = true)
            }
        }
    }
}
