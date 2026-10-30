package app.gallium.wallet

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.gallium.wallet.feature.home.HomeScreen

private object Routes {
    const val HOME = "home"
}

/** App navigation graph. Send, Receive, Settings etc. are added here as nested screens. */
@Composable
fun GalliumNavHost() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            // Balance is a placeholder until the wallet and RPC modules exist.
            HomeScreen(
                balanceText = "$0.00",
                onSend = {},
                onReceive = {},
                onSettings = {},
            )
        }
    }
}
