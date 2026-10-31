package app.gallium.wallet

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.feature.contacts.ContactsRoute
import app.gallium.wallet.feature.home.HomeRoute
import app.gallium.wallet.feature.onboarding.OnboardingScreen
import app.gallium.wallet.feature.receive.ReceiveScreen
import app.gallium.wallet.feature.permissions.PermissionsScreen
import app.gallium.wallet.feature.send.SendScreen
import app.gallium.wallet.feature.send.SendViewModel
import app.gallium.wallet.feature.settings.SettingsRoute

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val RECEIVE = "receive"
    const val SEND = "send?${SendViewModel.ASSET_ARG}={${SendViewModel.ASSET_ARG}}"

    fun send(asset: Asset?) = if (asset == null) "send" else "send?${SendViewModel.ASSET_ARG}=${asset.name}"
    const val SETTINGS = "settings"
    const val PERMISSIONS = "permissions"
    const val CONTACTS = "contacts"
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
                onSend = { asset -> navController.navigate(Routes.send(asset)) { launchSingleTop = true } },
                onReceive = { navController.navigate(Routes.RECEIVE) { launchSingleTop = true } },
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsRoute(
                onBack = { navController.popBackStack() },
                onPermissions = { navController.navigate(Routes.PERMISSIONS) { launchSingleTop = true } },
                onContacts = { navController.navigate(Routes.CONTACTS) { launchSingleTop = true } },
            )
        }
        composable(Routes.CONTACTS) {
            ContactsRoute(onBack = { navController.popBackStack() })
        }
        composable(Routes.PERMISSIONS) {
            PermissionsScreen(onClose = { navController.popBackStack() })
        }
        composable(
            Routes.SEND,
            arguments = listOf(navArgument(SendViewModel.ASSET_ARG) { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) {
            SendScreen(onClose = { navController.popBackStack() })
        }
        composable(Routes.RECEIVE) {
            ReceiveScreen(onBack = { navController.popBackStack() })
        }
    }
}
