package app.gallium.wallet.core.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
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
                    val pending = result.pendingIntent
                    when {
                        result.hasResolution() && pending != null ->
                            consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                        result.accessToken != null -> tokenCallback(result.accessToken!!)
                        else -> failedCallback()
                    }
                }
                .addOnFailureListener { failedCallback() }
        }
    }
}
