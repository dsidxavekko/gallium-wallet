package app.gallium.wallet

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.theme.GalliumTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var seedVault: SeedVault

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A cheap file-existence check, fine on the main thread.
        val hasWallet = seedVault.hasWallet()
        setContent {
            GalliumTheme {
                GalliumNavHost(hasWallet = hasWallet)
            }
        }
    }
}
