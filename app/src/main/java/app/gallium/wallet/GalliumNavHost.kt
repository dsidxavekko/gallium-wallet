package app.gallium.wallet

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import app.gallium.wallet.feature.settings.ToolsRoute
import app.gallium.wallet.core.ui.R as CoreUiR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.PaymentInProgress
import app.gallium.wallet.core.ui.LocalExplain
import app.gallium.wallet.core.ui.motion.LocalNavAnimatedScope
import app.gallium.wallet.core.ui.motion.LocalSharedTransitionScope
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.SharedKeys
import app.gallium.wallet.core.ui.motion.axisOffsetPx
import app.gallium.wallet.core.ui.motion.backEnter
import app.gallium.wallet.core.ui.motion.backExit
import app.gallium.wallet.core.ui.motion.fadeThrough
import app.gallium.wallet.core.ui.motion.forwardEnter
import app.gallium.wallet.core.ui.motion.forwardExit
import app.gallium.wallet.core.ui.motion.sharedContainerScreen
import app.gallium.wallet.core.ui.motion.sharedElementWith
import app.gallium.wallet.feature.backup.BackupCheckRoute
import app.gallium.wallet.feature.backup.CloudBackupRoute
import app.gallium.wallet.feature.contacts.ContactsRoute
import app.gallium.wallet.feature.access.AccessScreen
import app.gallium.wallet.feature.glossary.GlossaryScreen
import app.gallium.wallet.feature.glossary.GlossaryTerm
import app.gallium.wallet.feature.history.ActivityDetailsRoute
import app.gallium.wallet.feature.history.ActivityDetailsViewModel
import app.gallium.wallet.feature.history.HistoryRoute
import app.gallium.wallet.feature.home.HomeRoute
import app.gallium.wallet.feature.onboarding.OnboardingScreen
import app.gallium.wallet.feature.permissions.PermissionsScreen
import app.gallium.wallet.feature.receive.ReceiveScreen
import app.gallium.wallet.feature.send.ScheduledRoute
import app.gallium.wallet.feature.send.SendScreen
import app.gallium.wallet.core.scan.PaymentLink
import app.gallium.wallet.feature.send.SendViewModel
import app.gallium.wallet.feature.settings.SecurityRoute
import app.gallium.wallet.feature.settings.RecoveryPhraseRoute
import app.gallium.wallet.feature.settings.FeedbackScreen
import app.gallium.wallet.feature.settings.NotesScreen
import app.gallium.wallet.feature.settings.SafetyRoute
import app.gallium.wallet.feature.settings.SettingsRoute
import app.gallium.wallet.feature.split.NewSplitRoute
import app.gallium.wallet.feature.split.SplitBillRoute
import app.gallium.wallet.feature.split.SplitBillViewModel
import app.gallium.wallet.feature.split.SplitListRoute
import app.gallium.wallet.feature.swap.SwapScreen
import app.gallium.wallet.feature.tokens.TokenCheckRoute
import app.gallium.wallet.feature.tokens.TokenCheckViewModel
import app.gallium.wallet.feature.tutorial.TutorialRoute

/** The three top-level destinations of the bottom navigation bar. */
private enum class Tab(val route: String, @DrawableRes val icon: Int, @StringRes val label: Int) {
    HOME(Routes.HOME, CoreUiR.drawable.ic_home, R.string.tab_home),
    HISTORY(Routes.HISTORY, CoreUiR.drawable.ic_history, R.string.tab_history),
    TOOLS(Routes.TOOLS, CoreUiR.drawable.ic_build, R.string.tab_tools),
}

private fun tabOf(route: String?): Tab? = Tab.entries.firstOrNull { it.route == route }

/** Switching tabs keeps each tab's own stack, and Back from any tab goes to Home. */
private fun NavHostController.navigateToTab(tab: Tab) = navigate(tab.route) {
    popUpTo(Routes.HOME) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

/** True when both screens are tabs: the content fades through instead of sliding (M3 for top-level destinations). */
private fun NavBackStackEntry.isTabSwitchWith(other: NavBackStackEntry): Boolean =
    tabOf(destination.route) != null && tabOf(other.destination.route) != null

private object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val RECEIVE = "receive"
    const val SEND = "send?${SendViewModel.ASSET_ARG}={${SendViewModel.ASSET_ARG}}&${SendViewModel.TO_ARG}={${SendViewModel.TO_ARG}}" +
        "&${SendViewModel.AMOUNT_ARG}={${SendViewModel.AMOUNT_ARG}}&${SendViewModel.TUTORIAL_ARG}={${SendViewModel.TUTORIAL_ARG}}" +
        "&${SendViewModel.REQUEST_ARG}={${SendViewModel.REQUEST_ARG}}&${SendViewModel.SCHEDULED_ARG}={${SendViewModel.SCHEDULED_ARG}}" +
        "&${SendViewModel.SCAN_ARG}={${SendViewModel.SCAN_ARG}}"
    const val SWAP = "swap"
    const val HISTORY = "history"
    const val TOOLS = "tools"
    const val ACTIVITY = "activity/{${ActivityDetailsViewModel.HASH_ARG}}"

    fun send(
        asset: Asset?,
        to: EvmAddress? = null,
        amount: String? = null,
        tutorial: Boolean = false,
        request: String? = null,
        scheduled: String? = null,
        scan: Boolean = false,
    ): String {
        val args = listOfNotNull(
            asset?.let { "${SendViewModel.ASSET_ARG}=${it.name}" },
            to?.let { "${SendViewModel.TO_ARG}=${it.checksummed}" },
            amount?.let { "${SendViewModel.AMOUNT_ARG}=$it" },
            "${SendViewModel.TUTORIAL_ARG}=true".takeIf { tutorial },
            request?.let { "${SendViewModel.REQUEST_ARG}=${PaymentLink.toArg(it)}" },
            scheduled?.let { "${SendViewModel.SCHEDULED_ARG}=$it" },
            "${SendViewModel.SCAN_ARG}=true".takeIf { scan },
        )
        return if (args.isEmpty()) "send" else "send?" + args.joinToString("&")
    }

    fun activity(hash: String) = "activity/$hash"
    const val SETTINGS = "settings"
    const val SECURITY = "security"
    const val SAFETY = "safety"
    const val ACCESS = "access"
    const val NOTES = "notes"
    const val FEEDBACK = "feedback"
    const val GLOSSARY = "glossary?${GlossaryTerm.ARG}={${GlossaryTerm.ARG}}"

    /** The glossary; with [term] it opens that term. */
    fun glossary(term: GlossaryTerm? = null) = if (term == null) "glossary" else "glossary?${GlossaryTerm.ARG}=${term.id}"
    const val PERMISSIONS = "permissions"
    const val CONTACTS = "contacts"
    const val SCHEDULED = "scheduled"
    const val BACKUP = "backup"
    const val PHRASE = "phrase"
    const val CLOUD_BACKUP = "cloud-backup"
    const val SPLIT = "split"
    const val SPLIT_NEW = "split/new"
    const val SPLIT_BILL = "split/bill/{${SplitBillViewModel.ID_ARG}}"

    fun splitBill(id: String) = "split/bill/$id"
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

/**
 * App navigation graph. Nested screens slide along the X axis (predictive back scrubs it). Two kinds of
 * screens morph instead: history details (the tapped row flies into the header) and Send / Receive opened
 * from the big Home buttons (the button grows into the screen; going back is the usual slide).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun GalliumNavHost(
    hasWallet: Boolean,
    startedWithWallet: Boolean,
    externalOpens: ExternalOpenGate,
    /** An `ethereum:` payment link waiting to be opened in Send. Composed only while unlocked. */
    paymentLink: String? = null,
    onPaymentLinkOpened: () -> Unit = {},
    /** The id of a scheduled transfer whose reminder was tapped; Send opens with it. */
    scheduledId: String? = null,
    onScheduledOpened: () -> Unit = {},
    /** A screen asked for by a widget button, a notification or an icon shortcut (`MainActivity.OPEN_…`). */
    shortcut: String? = null,
    onShortcutOpened: () -> Unit = {},
) {
    val navController = rememberNavController()
    val offset = axisOffsetPx()
    // The app background sits under every screen: mid-transition both screens are partly faded, and
    // the window background (a wallpaper tone) showed through as a flash.
    SharedTransitionLayout(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
            GalliumNavGraph(navController, hasWallet, offset)
            ExternalScreens(navController, startedWithWallet, externalOpens, paymentLink, onPaymentLinkOpened, scheduledId, onScheduledOpened, shortcut, onShortcutOpened)
        }
    }
}

@Composable
private fun GalliumNavGraph(
    navController: NavHostController,
    hasWallet: Boolean,
    offset: Int,
) {
    // Every "What is this?" link on any screen opens the glossary at its term.
    val explain: (String) -> Unit = { id ->
        GlossaryTerm.byId(id)?.let { term -> navController.navigate(Routes.glossary(term)) { launchSingleTop = true } }
    }
    val openTab: (Tab) -> Unit = { navController.navigateToTab(it) }
    CompositionLocalProvider(LocalExplain provides explain, LocalOpenTab provides openTab) {
    NavHost(
        navController = navController,
        modifier = Modifier.fillMaxSize(),
        startDestination = if (hasWallet) Routes.HOME else Routes.ONBOARDING,
        enterTransition = {
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().targetContentEnter
                targetState.morphsFrom(initialState) -> morphEnter
                else -> forwardEnter(offset)
            }
        },
        exitTransition = {
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().initialContentExit
                targetState.morphsFrom(initialState) -> morphExit
                else -> forwardExit(offset)
            }
        },
        popEnterTransition = {
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().targetContentEnter
                initialState.morphsBackTo(targetState) -> morphEnter
                else -> backEnter
            }
        },
        popExitTransition = {
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().initialContentExit
                initialState.morphsBackTo(targetState) -> morphExit
                else -> backExit
            }
        },
        // The back gesture scrubs the same slide as the back button; the library default shrinks the
        // screen into a card instead.
        predictivePopEnterTransition = { _ ->
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().targetContentEnter
                initialState.morphsBackTo(targetState) -> morphEnter
                else -> backEnter
            }
        },
        predictivePopExitTransition = { _ ->
            when {
                targetState.isTabSwitchWith(initialState) -> fadeThrough().initialContentExit
                initialState.morphsBackTo(targetState) -> morphExit
                else -> backExit
            }
        },
    ) {
        screen(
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
        screen(
            Routes.HOME,
            // Null elsewhere: the host decides (tab fade or the usual slide).
            enterTransition = {
                if (initialState.destination.route == Routes.ONBOARDING) fadeThrough().targetContentEnter else null
            },
        ) {
            HomeRoute(
                onSend = { asset -> navController.navigate(Routes.send(asset)) { launchSingleTop = true } },
                onReceive = { navController.navigate(Routes.RECEIVE) { launchSingleTop = true } },
                onSwap = { navController.navigate(Routes.SWAP) { launchSingleTop = true } },
                onSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onTutorial = { navController.navigate(Routes.TUTORIAL) { launchSingleTop = true } },
                onBackupCheck = { navController.navigate(Routes.BACKUP) { launchSingleTop = true } },
                onNotes = { navController.navigate(Routes.NOTES) { launchSingleTop = true } },
                onCloudBackup = { navController.navigate(Routes.CLOUD_BACKUP) { launchSingleTop = true } },
                onToken = { token, hidden -> navController.navigate(Routes.tokenCheck(token, hidden)) { launchSingleTop = true } },
            )
        }
        screen(Routes.TUTORIAL) { entry ->
            TutorialRoute(
                onClose = { navController.close(entry) },
                onSend = { to, amount -> navController.navigate(Routes.send(Asset.USDC, to, amount, tutorial = true)) { launchSingleTop = true } },
            )
        }
        screen(Routes.SETTINGS) { entry ->
            SettingsRoute(
                onBack = { navController.close(entry) },
                onPermissions = { navController.navigate(Routes.PERMISSIONS) { launchSingleTop = true } },
                onContacts = { navController.navigate(Routes.CONTACTS) { launchSingleTop = true } },
                onBackupCheck = { navController.navigate(Routes.BACKUP) { launchSingleTop = true } },
                onShowPhrase = { navController.navigate(Routes.PHRASE) { launchSingleTop = true } },
                onCloudBackup = { navController.navigate(Routes.CLOUD_BACKUP) { launchSingleTop = true } },
                onSecurity = { navController.navigate(Routes.SECURITY) { launchSingleTop = true } },
                onAccess = { navController.navigate(Routes.ACCESS) { launchSingleTop = true } },
                onNotes = { navController.navigate(Routes.NOTES) { launchSingleTop = true } },
                onFeedback = { navController.navigate(Routes.FEEDBACK) { launchSingleTop = true } },
                onSafety = { navController.navigate(Routes.SAFETY) { launchSingleTop = true } },
            )
        }
        screen(Routes.SAFETY) { entry ->
            SafetyRoute(
                onBack = { navController.close(entry) },
                onPhraseCheck = { navController.navigate(Routes.BACKUP) { launchSingleTop = true } },
                onPermissions = { navController.navigate(Routes.PERMISSIONS) { launchSingleTop = true } },
                onDriveCopy = { navController.navigate(Routes.CLOUD_BACKUP) { launchSingleTop = true } },
                onSecurity = { navController.navigate(Routes.SECURITY) { launchSingleTop = true } },
                // The alert switches are on the settings screen underneath.
                onAlerts = { navController.close(entry) },
            )
        }
        screen(
            Routes.GLOSSARY,
            arguments = listOf(navArgument(GlossaryTerm.ARG) { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            GlossaryScreen(
                onBack = { navController.close(entry) },
                open = GlossaryTerm.byId(entry.arguments?.getString(GlossaryTerm.ARG)),
            )
        }
        screen(Routes.NOTES) { entry ->
            NotesScreen(onClose = { navController.close(entry) })
        }
        screen(Routes.FEEDBACK) { entry ->
            FeedbackScreen(onClose = { navController.close(entry) })
        }
        screen(Routes.ACCESS) { entry ->
            AccessScreen(onBack = { navController.close(entry) })
        }
        screen(Routes.SECURITY) { entry ->
            SecurityRoute(onBack = { navController.close(entry) })
        }
        screen(Routes.SCHEDULED) { entry ->
            ScheduledRoute(
                onBack = { navController.close(entry) },
                onSendNow = { id -> navController.navigate(Routes.send(asset = null, scheduled = id)) { launchSingleTop = true } },
            )
        }
        screen(Routes.BACKUP) { entry ->
            BackupCheckRoute(onClose = { navController.close(entry) })
        }
        screen(Routes.PHRASE) { entry ->
            RecoveryPhraseRoute(onClose = { navController.close(entry) })
        }
        screen(Routes.CLOUD_BACKUP) { entry ->
            CloudBackupRoute(onClose = { navController.close(entry) })
        }
        screen(
            Routes.TOKEN_CHECK,
            arguments = listOf(
                navArgument(TokenCheckViewModel.TOKEN_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(TokenCheckViewModel.HIDDEN_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entry ->
            TokenCheckRoute(onBack = { navController.close(entry) })
        }
        screen(Routes.TOOLS) {
            ToolsRoute(
                onCheckToken = { navController.navigate(Routes.tokenCheck()) { launchSingleTop = true } },
                onTutorial = { navController.navigate(Routes.TUTORIAL) { launchSingleTop = true } },
                onScheduled = { navController.navigate(Routes.SCHEDULED) { launchSingleTop = true } },
                onGlossary = { navController.navigate(Routes.glossary()) { launchSingleTop = true } },
            )
        }
        screen(Routes.HISTORY) {
            HistoryRoute(
                onActivity = { hash -> navController.navigate(Routes.activity(hash)) { launchSingleTop = true } },
            )
        }
        screen(Routes.ACTIVITY, arguments = listOf(navArgument(ActivityDetailsViewModel.HASH_ARG) { type = NavType.StringType })) { entry ->
            ActivityDetailsRoute(
                onBack = { navController.close(entry) },
                // The same details again, now that the history is back in memory (after the process was ended).
                onReopen = {
                    val hash = entry.arguments?.getString(ActivityDetailsViewModel.HASH_ARG)
                    if (hash == null) {
                        navController.close(entry)
                    } else {
                        navController.navigate(Routes.activity(hash)) { popUpTo(Routes.ACTIVITY) { inclusive = true } }
                    }
                },
                onSendAgain = { asset, to -> navController.navigate(Routes.send(asset, to)) { launchSingleTop = true } },
                onCheckToken = { token -> navController.navigate(Routes.tokenCheck(token)) { launchSingleTop = true } },
            )
        }
        screen(Routes.CONTACTS) { entry ->
            ContactsRoute(onBack = { navController.close(entry) })
        }
        screen(Routes.SWAP) { entry ->
            SwapScreen(onClose = { navController.close(entry) })
        }
        screen(Routes.PERMISSIONS) { entry ->
            PermissionsScreen(onClose = { navController.close(entry) })
        }
        screen(
            Routes.SEND,
            arguments = listOf(
                navArgument(SendViewModel.ASSET_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.TO_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.AMOUNT_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.TUTORIAL_ARG) { type = NavType.BoolType; defaultValue = false },
                navArgument(SendViewModel.REQUEST_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.SCHEDULED_ARG) { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument(SendViewModel.SCAN_ARG) { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            HomeButtonContainer(entry, SharedKeys.SEND) { SendScreen(onClose = { navController.close(entry) }) }
        }
        screen(Routes.RECEIVE) { entry ->
            HomeButtonContainer(entry, SharedKeys.RECEIVE) {
                ReceiveScreen(
                    onBack = { navController.close(entry) },
                    onSplit = { navController.navigate(Routes.SPLIT) { launchSingleTop = true } },
                )
            }
        }
        screen(Routes.SPLIT) { entry ->
            SplitListRoute(
                onBack = { navController.close(entry) },
                onNew = { navController.navigate(Routes.SPLIT_NEW) { launchSingleTop = true } },
                onBill = { id -> navController.navigate(Routes.splitBill(id)) { launchSingleTop = true } },
            )
        }
        screen(Routes.SPLIT_NEW) { entry ->
            NewSplitRoute(
                onClose = { navController.close(entry) },
                // The finished bill takes the place of the form: Back from it goes to the list.
                onCreated = { id -> navController.navigate(Routes.splitBill(id)) { popUpTo(Routes.SPLIT_NEW) { inclusive = true } } },
                onContacts = { navController.navigate(Routes.CONTACTS) { launchSingleTop = true } },
            )
        }
        screen(Routes.SPLIT_BILL, arguments = listOf(navArgument(SplitBillViewModel.ID_ARG) { type = NavType.StringType })) { entry ->
            SplitBillRoute(onBack = { navController.close(entry) })
        }
    }
    }
}

/** Opens what waits to be opened from outside the app, and drops an onboarding that is no longer needed. */
@Composable
private fun ExternalScreens(
    navController: NavHostController,
    startedWithWallet: Boolean,
    gate: ExternalOpenGate,
    paymentLink: String?,
    onPaymentLinkOpened: () -> Unit,
    scheduledId: String?,
    onScheduledOpened: () -> Unit,
    shortcut: String?,
    onShortcutOpened: () -> Unit,
) {
    val entry = navController.currentBackStackEntryAsState().value
    val screen = entry?.id
    val paying by PaymentInProgress.busy.collectAsStateWithLifecycle()
    // The process ended after the wallet was saved: the restored back stack would show the welcome screen again.
    val stale = LaunchRules.staleOnboarding(startedWithWallet, entry?.destination?.route == Routes.ONBOARDING)
    LaunchedEffect(stale) {
        if (stale) navController.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
    }
    // Read at the moment of opening: the collected value only says when to look again.
    fun mayOpen() = gate.mayOpen(PaymentInProgress.busy.value, screen)

    LaunchedEffect(paymentLink, paying, screen) {
        if (paymentLink == null || !mayOpen()) return@LaunchedEffect
        navController.navigate(Routes.send(asset = null, request = paymentLink)) { replaceOpenScreens() }
        onPaymentLinkOpened()
    }
    // A reminder opens Send the same way, with the scheduled transfer filled in.
    LaunchedEffect(scheduledId, paying, screen) {
        if (scheduledId == null || !mayOpen()) return@LaunchedEffect
        navController.navigate(Routes.send(asset = null, scheduled = scheduledId)) { replaceOpenScreens() }
        onScheduledOpened()
    }
    // A widget button, a notification or an icon shortcut opens its screen the same way.
    LaunchedEffect(shortcut, paying, screen) {
        if (shortcut == null || !mayOpen()) return@LaunchedEffect
        // Tapping Send, then Receive, then Send again must not pile the screens up: Back always leads home.
        when (shortcut) {
            MainActivity.OPEN_SEND -> navController.navigate(Routes.send(asset = null)) { replaceOpenScreens() }
            MainActivity.OPEN_SCAN -> navController.navigate(Routes.send(asset = null, scan = true)) { replaceOpenScreens() }
            MainActivity.OPEN_RECEIVE -> navController.navigate(Routes.RECEIVE) { replaceOpenScreens() }
            MainActivity.OPEN_HISTORY -> navController.navigate(Routes.HISTORY) { replaceOpenScreens() }
            MainActivity.OPEN_PERMISSIONS -> navController.navigate(Routes.PERMISSIONS) { replaceOpenScreens() }
            MainActivity.OPEN_BILLS -> navController.navigate(Routes.SPLIT) { replaceOpenScreens() }
        }
        onShortcutOpened()
    }
}

/** Back / Done of the screen of [entry]; a second tap while it is sliding away does nothing. */
private fun NavHostController.close(entry: NavBackStackEntry) {
    if (LaunchRules.mayClose(currentBackStackEntry?.id, entry.id)) popBackStack()
}

/**
 * Something from outside the app (a payment link, a reminder, a widget button) opens on top of Home and replaces
 * whatever was open there. Two Send screens never exist at once: a half-finished review underneath could otherwise
 * still hold a PIN pad and a stale quote for the same wallet and nonce.
 */
private fun NavOptionsBuilder.replaceOpenScreens() {
    popUpTo(Routes.HOME)
    launchSingleTop = true
}

/** [composable] that also hands the destination's enter / exit animation to shared elements inside it. */
private fun NavGraphBuilder.screen(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    enterTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition?)? = null,
    exitTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition?)? = null,
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(
    route = route,
    arguments = arguments,
    enterTransition = enterTransition,
    exitTransition = exitTransition,
    // Explicitly the host's: by default a destination's pop transitions copy its push ones.
    popEnterTransition = null,
    popExitTransition = null,
) { entry ->
    // Opaque, so a screen sliding away on back covers the one under it.
    val navScope = this
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        CompositionLocalProvider(LocalNavAnimatedScope provides navScope) {
            val tab = tabOf(route)
            if (tab == null) content(entry) else TabScreen(tab) { content(entry) }
        }
    }
}

/** Switches to a tab; provided by the nav host. */
private val LocalOpenTab = staticCompositionLocalOf<(Tab) -> Unit> { {} }

/**
 * A top-level screen with the navigation bar under it. The bar belongs to the screen, so it slides with it: a bar
 * outside the nav host came up during the back gesture and pushed the screen that was still open.
 */
@Composable
private fun TabScreen(tab: Tab, content: @Composable () -> Unit) {
    val openTab = LocalOpenTab.current
    Column(Modifier.fillMaxSize()) {
        // The bar already covers the system navigation inset: the screen above it must not pad for it again.
        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) { content() }
        // One bar for all tabs: between two of them it stays in place while the screens fade.
        NavigationBar(Modifier.sharedElementWith(TAB_BAR)) {
            Tab.entries.forEach { item ->
                NavigationBarItem(
                    selected = item == tab,
                    onClick = { if (item != tab) openTab(item) },
                    icon = { Icon(painterResource(item.icon), contentDescription = null) },
                    label = { Text(stringResource(item.label)) },
                )
            }
        }
    }
}

private const val TAB_BAR = "tab-bar"

/** Send / Receive opened from the big Home buttons: the screen is the button, grown (container transform). */
@Composable
private fun HomeButtonContainer(entry: NavBackStackEntry, key: String, content: @Composable () -> Unit) {
    val morph = entry.fromHomeButton()
    val container = if (morph) Modifier.sharedContainerScreen(key).background(MaterialTheme.colorScheme.background) else Modifier
    Box(Modifier.fillMaxSize().then(container)) { content() }
}

/** Opened by a Home button rather than an asset row, "Send again" or the tutorial (they pass arguments). */
private fun NavBackStackEntry.fromHomeButton(): Boolean = when (destination.route) {
    Routes.RECEIVE -> true
    Routes.SEND -> arguments.let { args ->
        args == null || (
            args.getString(SendViewModel.ASSET_ARG) == null &&
                args.getString(SendViewModel.TO_ARG) == null &&
                args.getString(SendViewModel.REQUEST_ARG) == null &&
                args.getString(SendViewModel.SCHEDULED_ARG) == null &&
                !args.getBoolean(SendViewModel.SCAN_ARG) &&
                !args.getBoolean(SendViewModel.TUTORIAL_ARG)
            )
    }
    else -> false
}

/** True when going from [from] to this screen morphs (shared elements) instead of sliding. */
private fun NavBackStackEntry.morphsFrom(from: NavBackStackEntry): Boolean {
    val fromRoute = from.destination.route
    return when (destination.route) {
        Routes.ACTIVITY -> fromRoute == Routes.HOME || fromRoute == Routes.HISTORY
        Routes.SEND, Routes.RECEIVE -> fromRoute == Routes.HOME && fromHomeButton()
        else -> false
    }
}

/** The same for going back; a Home button's screen grew out of it, but slides away like the others. */
private fun NavBackStackEntry.morphsBackTo(to: NavBackStackEntry): Boolean =
    destination.route == Routes.ACTIVITY && morphsFrom(to)

private val morphEnter: EnterTransition = fadeIn(tween(Motion.MEDIUM, easing = Motion.EmphasizedDecelerate))
private val morphExit: ExitTransition = fadeOut(tween(Motion.MEDIUM, easing = Motion.EmphasizedAccelerate))
