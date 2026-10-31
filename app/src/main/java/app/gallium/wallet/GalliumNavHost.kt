package app.gallium.wallet

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.motion.axisOffsetPx
import app.gallium.wallet.core.ui.motion.backEnter
import app.gallium.wallet.core.ui.motion.backExit
import app.gallium.wallet.core.ui.motion.fadeThrough
import app.gallium.wallet.core.ui.motion.forwardEnter
import app.gallium.wallet.core.ui.motion.forwardExit
import app.gallium.wallet.feature.contacts.ContactsRoute
import app.gallium.wallet.feature.history.ActivityDetailsRoute
import app.gallium.wallet.feature.history.ActivityDetailsViewModel
import app.gallium.wallet.feature.history.HistoryRoute
import app.gallium.wallet.feature.home.HomeRoute
import app.gallium.wallet.feature.onboarding.OnboardingScreen
import app.gallium.wallet.feature.receive.ReceiveScreen
import app.gallium.wallet.feature.permissions.PermissionsScreen
import app.gallium.wallet.feature.send.SendScreen
import app.gallium.wallet.feature.send.SendViewModel
import app.gallium.wallet.feature.settings.SettingsRoute
import app.gallium.wallet.feature.tokens.TokenCheckRoute
import app.gallium.wallet.feature.tokens.TokenCheckViewModel
import app.gallium.wallet.feature.tutorial.TutorialRoute

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val RECEIVE = "receive"
    const val SEND = "send?${SendViewModel.ASSET_ARG}={${SendViewModel.ASSET_ARG}}&${SendViewModel.TO_ARG}={${SendViewModel.TO_ARG}}" +
        "&${SendViewModel.AMOUNT_ARG}={${SendViewModel.AMOUNT_ARG}}&${SendViewModel.TUTORIAL_ARG}={${SendViewModel.TUTORIAL_ARG}}"
    const val HISTORY = "history"
    const val ACTIVITY = "activity/{${ActivityDetailsViewModel.HASH_ARG}}"

    fun send(asset: Asset?, to: EvmAddress? = null, amount: String? = null, tutorial: Boolean = false): String {
        val args = listOfNotNull(
            asset?.let { "${SendViewModel.ASSET_ARG}=${it.name}" },
            to?.let { "${SendViewModel.TO_ARG}=${it.checksummed}" },
            amount?.let { "${SendViewModel.AMOUNT_ARG}=$it" },
            "${SendViewModel.TUTORIAL_ARG}=true".takeIf { tutorial },
        )
        return if (args.isEmpty()) "send" else "send?" + args.joinToString("&")
    }

    fun activity(hash: String) = "activity/$hash"
    const val SETTINGS = "settings"
    const val PERMISSIONS = "permissions"
    const val CONTACTS = "contacts"
    const val TUTORIAL = "tutorial"
    const val TOKEN_CHECK = "token-check?${TokenCheckViewModel.TOKEN_ARG}={${TokenCheckViewModel.TOKEN_ARG}}" +
        "&${TokenCheckViewModel.HIDDEN_ARG}={${TokenCheckViewModel.HIDDEN_ARG}}"

    /** [hidden] only from the asset list: the screen then offers Hide / Show. */
    fun tokenCheck(token: EvmAddress? = null, hidden: Boolean? = null): String {
        val args = listOfNotNull(
            token?.let { "${TokenCheckViewModel.TOKEN_ARG}=${it.checksummed}" },
            hidden?.let { "${TokenCheckViewModel.HIDDEN_ARG}=$it" },
        )
        return if (args.isEmpty()) "token-check" else "token-check?" + args.joinToString("&")
    }
}

/** App navigation graph. Send, Receive, Settings etc. are added here as nested screens. */
@Composable
fun GalliumNavHost(hasWallet: Boolean) {
    val navController = rememberNavController()
    val offset = axisOffsetPx()
    NavHost(
        navController = navController,
        startDestination = if (hasWallet) Routes.HOME else Routes.ONBOARDING,
        // Nested screens slide in along the X axis and back out the same way; predictive back scrubs it.
        enterTransition = { forwardEnter(offset) },
        exitTransition = { forwardExit(offset) },
        popEnterTransition = { backEnter(offset) },
        popExitTransition = { backExit(offset) },
    ) {
        composable(
            Routes.ONBOARDING,
            exitTransition = { fadeThrough().initialContentExit },
        ) {
            OnboardingScreen(
                onWalletReady = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                },
            )
        }
        // The wallet is ready: home fades in instead of sliding, it is a new start, not a nested screen.
        composable(
            Routes.HOME,
            enterTransition = {
                if (initialState.destination.route == Routes.ONBOARDING) fadeThrough().targetContentEnter else forwardEnter(offset)
            },
        ) {
            HomeRoute(
                onSend = { asset -> navController.navigate(Routes.send(asset)) { launchSingleTop = true } },
                onReceive = { navController.navigate(Routes.RECEIVE) { launchSingleTop = true } },
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onHistory = { navController.navigate(Routes.HISTORY) { launchSingleTop = true } },
                onActivity = { hash -> navController.navigate(Routes.activity(hash)) { launchSingleTop = true } },
                onTutorial = { navController.navigate(Routes.TUTORIAL) { launchSingleTop = true } },
                onToken = { token, hidden -> navController.navigate(Routes.tokenCheck(token, hidden)) { launchSingleTop = true } },
            )
        }
        composable(Routes.TUTORIAL) {
            TutorialRoute(
                onClose = { navController.popBackStack() },
                onSend = { to, amount -> navController.navigate(Routes.send(Asset.USDC, to, amount, tutorial = true)) { launchSingleTop = true } },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsRoute(
                onBack = { navController.popBackStack() },
                onPermissions = { navController.navigate(Routes.PERMISSIONS) { launchSingleTop = true } },
                onContacts = { navController.navigate(Routes.CONTACTS) { launchSingleTop = true } },
                onTutorial = { navController.navigate(Routes.TUTORIAL) { launchSingleTop = true } },
                onCheckToken = { navController.navigate(Routes.tokenCheck()) { launchSingleTop = true } },
            )
        }
        composable(
            Routes.TOKEN_CHECK,
            arguments = listOf(
                navArgument(TokenCheckViewModel.TOKEN_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(TokenCheckViewModel.HIDDEN_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) {
            TokenCheckRoute(onBack = { navController.popBackStack() })
        }
        composable(Routes.HISTORY) {
            HistoryRoute(
                onBack = { navController.popBackStack() },
                onActivity = { hash -> navController.navigate(Routes.activity(hash)) { launchSingleTop = true } },
            )
        }
        composable(Routes.ACTIVITY, arguments = listOf(navArgument(ActivityDetailsViewModel.HASH_ARG) { type = NavType.StringType })) {
            ActivityDetailsRoute(
                onBack = { navController.popBackStack() },
                onSendAgain = { asset, to -> navController.navigate(Routes.send(asset, to)) { launchSingleTop = true } },
                onCheckToken = { token -> navController.navigate(Routes.tokenCheck(token)) { launchSingleTop = true } },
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
            arguments = listOf(
                navArgument(SendViewModel.ASSET_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.TO_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.AMOUNT_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.TUTORIAL_ARG) { type = NavType.BoolType; defaultValue = false },
            ),
        ) {
            SendScreen(onClose = { navController.popBackStack() })
        }
        composable(Routes.RECEIVE) {
            ReceiveScreen(onBack = { navController.popBackStack() })
        }
    }
}
