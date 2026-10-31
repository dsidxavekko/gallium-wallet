package app.gallium.wallet

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.gallium.wallet.feature.home.HomeRoute
import app.gallium.wallet.feature.onboarding.OnboardingScreen
import app.gallium.wallet.feature.receive.ReceiveScreen
import app.gallium.wallet.feature.send.SendScreen

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val RECEIVE = "receive"
    const val SEND = "send"
}

/** App navigation graph. Send, Receive, Settings etc. are added here as nested screens. */
@Composable
fun GalliumNavHost(hasWallet: Boolean) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = if (hasWallet) Routes.HOME else Routes.ONBOARDING,
    ) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onWalletReady = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                },
            )
        }
        composable(Routes.HOME) {
            HomeRoute(
                onSend = { navController.navigate(Routes.SEND) { launchSingleTop = true } },
                onReceive = { navController.navigate(Routes.RECEIVE) { launchSingleTop = true } },
                onSettings = {},
            )
        }
        composable(Routes.SEND) {
            SendScreen(onClose = { navController.popBackStack() })
        }
        composable(Routes.RECEIVE) {
            ReceiveScreen(onBack = { navController.popBackStack() })
        }
    }
}
