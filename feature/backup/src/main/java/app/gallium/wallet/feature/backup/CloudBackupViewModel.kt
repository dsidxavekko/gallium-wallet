package app.gallium.wallet.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.crypto.SeedPhrase
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupResult
import app.gallium.wallet.core.data.CloudBackup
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

enum class PasswordError { TooShort, Weak, Mismatch }

enum class CloudFailure { Google, Upload }

sealed interface CloudStep {
    /** What this does and what the password is for. */
    data object Intro : CloudStep

    /** The screen asks Google for access to the hidden Drive folder. */
    data object Connecting : CloudStep

    /** Google said yes; the person unlocks the wallet with the PIN or fingerprint. */
    data object Unlock : CloudStep

    data class Password(val error: PasswordError? = null) : CloudStep

    data object Working : CloudStep

    data object Saved : CloudStep

    data class Failed(val reason: CloudFailure) : CloudStep
}

/**
 * "Back up to Google Drive". Order: Google access, then the PIN or fingerprint, then a backup password, then upload.
 * The phrase is held only between the unlock and the end of the upload. The Google token lives in memory only.
 */
@HiltViewModel
class CloudBackupViewModel internal constructor(
    seedVault: SeedVault,
    private val backup: CloudBackup,
    private val markBackedUp: suspend (now: Long) -> Unit,
    private val now: () -> Long,
    io: CoroutineDispatcher,
    /** The decoy wallet is never backed up: its phrase must not reach the person's Google account. */
    private val isDecoy: () -> Boolean = { false },
) : ViewModel() {

    @Inject constructor(seedVault: SeedVault, backup: CloudBackup, settings: AppSettings, profile: ActiveProfile) :
        this(seedVault, backup, settings::markCloudBackedUp, System::currentTimeMillis, Dispatchers.IO, { profile.isDecoy })

    private val _step = MutableStateFlow<CloudStep>(CloudStep.Intro)
    val step: StateFlow<CloudStep> = _step.asStateFlow()

    private var token: String? = null
    private var phrase: SeedPhrase? = null

    val approval = SigningApproval(seedVault, viewModelScope, io) { unlocked ->
        phrase = unlocked
        _step.value = CloudStep.Password()
    }

    fun onContinue() {
        if (isDecoy()) return
        _step.value = CloudStep.Connecting
    }

    fun onGoogleToken(accessToken: String) {
        if (_step.value != CloudStep.Connecting) return
        token = accessToken
        _step.value = CloudStep.Unlock
    }

    fun onGoogleFailed() {
        if (_step.value == CloudStep.Connecting) _step.value = CloudStep.Failed(CloudFailure.Google)
    }

    /** Wipes both arrays. */
    fun onSubmit(password: CharArray, repeat: CharArray) {
        val unlocked = phrase
        val accessToken = token
        val error = when {
            !backup.isLongEnough(password) -> PasswordError.TooShort
            !backup.isStrongEnough(password) -> PasswordError.Weak
            !password.contentEquals(repeat) -> PasswordError.Mismatch
            else -> null
        }
        repeat.fill('0')
        if (unlocked == null || accessToken == null || _step.value !is CloudStep.Password) {
            password.fill('0')
            return
        }
        if (error != null) {
            password.fill('0')
            _step.value = CloudStep.Password(error)
            return
        }
        _step.value = CloudStep.Working
        viewModelScope.launch {
            val result = backup.backUp(unlocked, password, accessToken)
            forget()
            if (result == BackupResult.Saved) markBackedUp(now())
            _step.value = when (result) {
                BackupResult.Saved -> CloudStep.Saved
                BackupResult.NeedsGoogle -> CloudStep.Failed(CloudFailure.Google)
                BackupResult.Failed -> CloudStep.Failed(CloudFailure.Upload)
            }
        }
    }

    fun onTryAgain() {
        forget()
        _step.value = CloudStep.Intro
    }

    /** Back from the PIN pad or a step. Returns false when the screen should close. */
    fun onBack(): Boolean {
        if (approval.state.value is SigningApproval.State.Pin) {
            approval.cancel()
            return true
        }
        return when (_step.value) {
            CloudStep.Working -> true
            CloudStep.Connecting, CloudStep.Unlock, is CloudStep.Password -> {
                onTryAgain()
                true
            }
            else -> false
        }
    }

    private fun forget() {
        phrase = null
        token = null
    }

    override fun onCleared() {
        forget()
        approval.clear()
    }
}
