package app.gallium.wallet.core.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope

private const val DRIVE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"

/** Asks Google for a short-lived token for the hidden app folder in the person's Drive. Nothing else is requested. */
fun interface GoogleDriveAccess {
    fun request()
}

@Composable
fun rememberGoogleDriveAccess(onToken: (String) -> Unit, onFailed: () -> Unit): GoogleDriveAccess {
    val context = LocalContext.current
    val tokenCallback by rememberUpdatedState(onToken)
    val failedCallback by rememberUpdatedState(onFailed)
    val client = remember(context) { Identity.getAuthorizationClient(context) }
    // Google answers whenever it likes, also after this screen is gone and its launcher can no longer be used.
    val gate = remember { ReplyGate() }
    DisposableEffect(gate) {
        gate.open()
        onDispose { gate.close() }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            failedCallback()
            return@rememberLauncherForActivityResult
        }
        val token = runCatching { client.getAuthorizationResultFromIntent(result.data).accessToken }.getOrNull()
        if (token == null) failedCallback() else tokenCallback(token)
    }

    return remember(client, consent) {
        GoogleDriveAccess {
            val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_APPDATA))).build()
            client.authorize(request)
                .addOnSuccessListener { result ->
                    gate.deliver(onError = { failedCallback() }) {
                        val pending = result.pendingIntent
                        val token = result.accessToken
                        when {
                            result.hasResolution() && pending != null ->
                                consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                            token != null -> tokenCallback(token)
                            else -> failedCallback()
                        }
                    }
                }
                .addOnFailureListener { gate.deliver(onError = {}) { failedCallback() } }
        }
    }
}

/** Lets a late reply through only while the screen that asked is still there, and never lets it throw. */
internal class ReplyGate {
    private var closed = false

    fun open() {
        closed = false
    }

    fun close() {
        closed = true
    }

    fun deliver(onError: () -> Unit, reply: () -> Unit) {
        if (closed) return
        try {
            reply()
        } catch (_: RuntimeException) {
            onError()
        }
    }
}
