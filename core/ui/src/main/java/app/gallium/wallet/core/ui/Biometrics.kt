package app.gallium.wallet.core.ui

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

/** True when the device has a strong (class 3) fingerprint or face sensor with at least one enrolled. */
fun canUseStrongBiometrics(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

/** Shows the system biometric sheet that unlocks a Keystore [Cipher]. */
fun interface BiometricAuthenticator {
    /**
     * [onSuccess] gets the cipher, now usable for one operation. [onCancel] runs when the user closes
     * the sheet or the sensor gives up (too many tries); a single unrecognised finger just lets them retry.
     * [onUsePin] runs instead when the sheet's own button ("Use PIN") was tapped; null treats it as a cancel.
     */
    fun authenticate(cipher: Cipher, onSuccess: (Cipher) -> Unit, onCancel: () -> Unit, onUsePin: (() -> Unit)?)
}

/**
 * [confirmPayment]: for approving a payment. Face unlock then waits for a tap on "Confirm" instead of approving the
 * moment a face is seen, so glancing at the phone can't send money.
 */
@Composable
fun rememberBiometricAuthenticator(title: String, cancelLabel: String, confirmPayment: Boolean = false): BiometricAuthenticator {
    val activity = LocalActivity.current as FragmentActivity
    return remember(activity, title, cancelLabel, confirmPayment) {
        BiometricAuthenticator { cipher, onSuccess, onCancel, onUsePin ->
            val callback = object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authenticated = result.cryptoObject?.cipher
                    if (authenticated != null) onSuccess(authenticated) else onCancel()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && onUsePin != null) onUsePin() else onCancel()
                }
            }
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setNegativeButtonText(cancelLabel)
                .setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setConfirmationRequired(confirmPayment)
                .build()
            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        }
    }
}
