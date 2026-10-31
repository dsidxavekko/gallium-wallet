package app.gallium.wallet

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.feature.lock.LockScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** A FragmentActivity because BiometricPrompt needs one. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var seedVault: SeedVault
    @Inject lateinit var appLock: AppLock

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Keep the balance out of the Recents thumbnail.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // A cheap file-existence check, fine on the main thread.
        val hasWallet = seedVault.hasWallet()
        setContent {
            GalliumTheme {
                val locked by appLock.locked.collectAsStateWithLifecycle()
                Box(Modifier.fillMaxSize()) {
                    // The app stays composed under the lock so navigation state survives; it is hidden from
                    // accessibility services while locked.
                    Box(if (locked) Modifier.clearAndSetSemantics { } else Modifier) {
                        GalliumNavHost(hasWallet = hasWallet)
                    }
                    if (locked) LockScreen()
                }
            }
        }
    }
}
