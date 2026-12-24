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

    /** Drive already holds a backup this password does not open for this wallet: replace it or leave it. */
    data object Replace : CloudStep

    data object Saved : CloudStep

    data class Failed(val reason: CloudFailure) : CloudStep
}

/**
 * "Back up to Google Drive". Order: Google access, then the PIN or fingerprint, then a backup password, then upload.
 * The phrase is held only between the unlock and the end of the upload, and is dropped when the app goes to the
 * background before that. The Google token lives in memory only.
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

    /** Kept only while [CloudStep.Replace] asks, so the password is not typed a third time. */
    private var heldPassword: CharArray? = null

    private var stopped = false

    // The screen is built again after a rotation or an unlock, on the same step: what it has asked for is kept here.
    private var googleAsked = false
    private var unlockAsked = false

    val approval = SigningApproval(seedVault, viewModelScope, io) { unlocked ->
        phrase = unlocked
        _step.value = CloudStep.Password()
    }

    fun onContinue() {
        if (isDecoy()) return
        googleAsked = false
        _step.value = CloudStep.Connecting
    }

    fun onGoogleToken(accessToken: String) {
        if (_step.value != CloudStep.Connecting) return
        token = accessToken
        unlockAsked = false
        _step.value = CloudStep.Unlock
    }

    /** True once per visit to [CloudStep.Connecting]: the screen then opens Google's consent without a tap. */
    fun takeGoogleRequest(): Boolean {
        if (_step.value != CloudStep.Connecting || googleAsked) return false
        googleAsked = true
        return true
    }

    /** True once per visit to [CloudStep.Unlock]: the screen then asks for the fingerprint or PIN without a tap. */
    fun takeUnlockRequest(): Boolean {
        if (_step.value != CloudStep.Unlock || unlockAsked) return false
        unlockAsked = true
        return true
    }

    fun onGoogleFailed() {
        if (_step.value == CloudStep.Connecting) _step.value = CloudStep.Failed(CloudFailure.Google)
    }

    /** Wipes both arrays. */
    fun onSubmit(password: CharArray, repeat: CharArray) {
        val error = when {
            !backup.isLongEnough(password) -> PasswordError.TooShort
            !backup.isStrongEnough(password) -> PasswordError.Weak
            !password.contentEquals(repeat) -> PasswordError.Mismatch
            else -> null
        }
        repeat.fill('0')
        if (phrase == null || token == null || _step.value !is CloudStep.Password) {
            password.fill('0')
            return
        }
        if (error != null) {
            password.fill('0')
            _step.value = CloudStep.Password(error)
            return
        }
        upload(password, replace = false)
    }

    /** The person chose to delete the backup that is there and put this wallet's in its place. */
    fun onReplace() {
        if (_step.value != CloudStep.Replace) return
        val password = heldPassword ?: return
        heldPassword = null
        upload(password, replace = true)
    }

    /** Takes ownership of [password]. */
    private fun upload(password: CharArray, replace: Boolean) {
        val unlocked = phrase ?: return
        val accessToken = token ?: return
        _step.value = CloudStep.Working
        viewModelScope.launch {
            var held = false
            try {
                val result = backup.backUp(unlocked, password.copyOf(), accessToken, replace)
                // Nobody is there to answer the question: don't keep the phrase waiting in the background for it.
                if (result == BackupResult.OtherBackup && !stopped) {
                    heldPassword = password
                    held = true
                    _step.value = CloudStep.Replace
                    return@launch
                }
                forget()
                if (result == BackupResult.Saved) markBackedUp(now())
                _step.value = when (result) {
                    BackupResult.Saved -> CloudStep.Saved
                    BackupResult.OtherBackup -> CloudStep.Intro
                    BackupResult.NeedsGoogle -> CloudStep.Failed(CloudFailure.Google)
                    BackupResult.Failed -> CloudStep.Failed(CloudFailure.Upload)
                }
            } finally {
                if (!held) password.fill('0')
            }
        }
    }

    /**
     * The app went to the background: the PIN pad closes and a phrase that is only waiting for the person is dropped.
     * An upload that is running finishes.
     */
    fun onStop() {
        stopped = true
        approval.cancel()
        if (_step.value is CloudStep.Password || _step.value == CloudStep.Replace) onTryAgain()
    }

    fun onStart() {
        stopped = false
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
            CloudStep.Connecting, CloudStep.Unlock, is CloudStep.Password, CloudStep.Replace -> {
                onTryAgain()
                true
            }
            else -> false
        }
    }

    private fun forget() {
        phrase = null
        token = null
        heldPassword?.fill('0')
        heldPassword = null
    }

    override fun onCleared() {
        forget()
        approval.clear()
    }
}
