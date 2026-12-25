package app.gallium.wallet

import android.app.UiModeManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.data.ThemeMode
import app.gallium.wallet.core.data.WalletProfile
import app.gallium.wallet.core.scan.PaymentLink
import android.nfc.NfcAdapter
import app.gallium.wallet.core.ui.SecureFlag
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.feature.lock.LockOverlay
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A FragmentActivity because BiometricPrompt needs one. */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var seedVault: SeedVault
    @Inject lateinit var appLock: AppLock
    @Inject lateinit var settings: AppSettings
    @Inject lateinit var activeProfile: ActiveProfile

    @Inject lateinit var decoyPrivacy: DecoyPrivacy

    private val profileSession: ProfileSession by viewModels {
        viewModelFactory { initializer { ProfileSession(createSavedStateHandle()) } }
    }

    /** An `ethereum:` payment link waiting for the app to be unlocked; Send opens with it, then it is cleared. */
    private val paymentLink = MutableStateFlow<String?>(null)

    /** The id of a scheduled transfer whose reminder was tapped, waiting for the app to be unlocked. */
    private val scheduledId = MutableStateFlow<String?>(null)

    /** The screen a widget button or a notification asked for ([WALLET_TAPS]), waiting for the app to be unlocked. */
    private val shortcut = MutableStateFlow<String?>(null)

    /**
     * The screen a shortcut of the app's icon asked for ([ICON_SHORTCUTS]), waiting likewise. The icon says nothing about
     * a wallet, so like a payment link it opens in whichever wallet the PIN unlocks: the decoy must not stand out.
     */
    private val iconShortcut = MutableStateFlow<String?>(null)

    /** Set when the saved theme took too long to read: the app is drawn with the default theme instead. */
    private val themeFallback = MutableStateFlow(false)

    /** Set once the saved theme is known; until then the system splash screen stays up. */
    @Volatile private var themeReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        keepSplashUntil { themeReady }
        // Keep the balance out of the Recents thumbnail. Before Android 13 see onPause / onResume.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // No other app's overlay can sit over the wallet and trick a tap (tapjacking).
        window.setHideOverlayWindows(true)
        // Not again after the system recreates the activity or replays its intent from Recents: the link was handled
        // the first time. What was still waiting for the PIN (a rotation on the lock screen, say) comes back from the
        // saved state instead.
        if (savedInstanceState != null) {
            restorePending(savedInstanceState)
        } else if (!LaunchRules.replayedFromRecents(intent?.flags ?: 0)) {
            readPaymentLink(intent)
            readScheduledId(intent)
            readShortcut(intent)
        }
        // The splash must never stay forever: if the saved theme cannot be read, the defaults are used.
        lifecycleScope.launch {
            delay(SPLASH_TIMEOUT_MILLIS)
            themeFallback.value = true
        }
        setContent {
            val themeMode by settings.themeMode.collectAsStateWithLifecycle(initialValue = null)
            val accentColor by settings.accentColor.collectAsStateWithLifecycle(initialValue = null)
            val fallback by themeFallback.collectAsStateWithLifecycle()
            val mode = themeMode ?: ThemeMode.SYSTEM.takeIf { fallback } ?: return@setContent
            val accent = accentColor ?: AccentColor.WALLPAPER.takeIf { fallback } ?: return@setContent
            SideEffect { themeReady = true }

            val dark = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK, ThemeMode.BLACK -> true
            }
            // Tell the system which theme the app uses, so the next launch's splash screen matches it.
            LaunchedEffect(mode) { rememberNightMode(mode) }
            // Status and navigation bar icons follow the app's theme, not the system's. Re-applied after a
            // uiMode change too: the window resets the bar appearance when the night mode switches.
            val uiMode = LocalConfiguration.current.uiMode
            DisposableEffect(dark, uiMode) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                // No system scrim behind 3-button navigation: the window resolves its color once at
                // startup, so after an in-app theme switch it kept the old (light) scrim. The app's own
                // background shows through instead, and the icons follow the theme above.
                window.isNavigationBarContrastEnforced = false
                onDispose { }
            }

            GalliumTheme(darkTheme = dark, pureBlack = mode == ThemeMode.BLACK, accentSeed = accent.seed?.toInt()) {
                val locked by appLock.locked.collectAsStateWithLifecycle()
                val opening by appLock.opening.collectAsStateWithLifecycle()
                val link by paymentLink.collectAsStateWithLifecycle()
                val reminder by scheduledId.collectAsStateWithLifecycle()
                val open by shortcut.collectAsStateWithLifecycle()
                val fromIcon by iconShortcut.collectAsStateWithLifecycle()
                val focusManager = LocalFocusManager.current
                val profile by activeProfile.flow.collectAsStateWithLifecycle()
                val saveable = rememberSaveableStateHolder()
                LaunchedEffect(locked) { if (locked) focusManager.clearFocus(force = true) }
                LaunchedEffect(locked, profile) {
                    // Widget buttons and reminders belong to the real wallet: the decoy's PIN drops them.
                    if (!appLock.locked.value && activeProfile.isDecoy) {
                        scheduledId.value = null
                        shortcut.value = null
                    }
                    decoyPrivacy.check()
                }
                Box(Modifier.fillMaxSize()) {
                    // Nothing of the wallet is composed while it is locked: a dialog whose data arrives late would
                    // otherwise open in a window above the lock. The back stack and the ViewModels are kept, so the
                    // screens come back as they were. Once the PIN has proved right they are built behind the lock, so
                    // the time it takes to open says nothing the time of a refusal doesn't.
                    if (!locked || opening) {
                        // The wallet changed (the other PIN was typed): a new UI generation, with new ViewModels and a
                        // new back stack, so nothing of the previous wallet is shown or reused. Read directly: the
                        // collected value may still be the previous wallet's when the lock opens.
                        val generation = profileSession.generationFor(activeProfile.current) { seedVault.hasWallet() }
                        // Before anything of this wallet is on screen.
                        remember(generation.id) { decoyPrivacy.also { it.walletOpened(generation.profile) } }
                        // Runs after the previous screens have left the composition.
                        SideEffect {
                            profileSession.releaseReplaced()
                            profileSession.droppedIds().forEach(saveable::removeState)
                        }
                        key(generation.id) {
                            // While the lock is still up, what is behind it is hidden from accessibility services and
                            // takes no keys.
                            Box(if (locked) Modifier.clearAndSetSemantics { }.onPreviewKeyEvent { true } else Modifier) {
                                saveable.SaveableStateProvider(generation.id) {
                                    CompositionLocalProvider(LocalViewModelStoreOwner provides generation) {
                                        GalliumNavHost(
                                            // Asked again whenever the screens are built: a wallet made in this very
                                            // session (onboarding) must not lead back to the welcome screen.
                                            // A cheap file-existence check, fine on the main thread.
                                            hasWallet = remember { seedVault.hasWallet() },
                                            startedWithWallet = generation.startedWithWallet,
                                            externalOpens = generation.externalOpens,
                                            paymentLink = link,
                                            onPaymentLinkOpened = { paymentLink.value = null },
                                            scheduledId = reminder.takeIf { generation.profile == WalletProfile.REAL },
                                            onScheduledOpened = { scheduledId.value = null },
                                            shortcut = open.takeIf { generation.profile == WalletProfile.REAL } ?: fromIcon,
                                            onShortcutOpened = {
                                                shortcut.value = null
                                                iconShortcut.value = null
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    LockOverlay(locked)
                }
            }
        }
    }

    /** A decoy created a moment ago is noticed at the next touch, or when the app is left. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        decoyPrivacy.check()
    }

    override fun onStop() {
        decoyPrivacy.check()
        super.onStop()
    }

    /**
     * Android 12 / 12L have no setRecentsScreenshotEnabled: the Recents thumbnail is taken as the app leaves the
     * screen, so the window is made secure for that moment and freed again on return.
     */
    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !securedForRecents) {
            SecureFlag.acquire(window)
            securedForRecents = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (securedForRecents) {
            SecureFlag.release(window)
            securedForRecents = false
        }
    }

    private var securedForRecents = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Only what is still waiting for the PIN; each value was already checked when it arrived.
        paymentLink.value?.let { outState.putString(STATE_PAYMENT_LINK, it) }
        scheduledId.value?.let { outState.putString(STATE_SCHEDULED_ID, it) }
        shortcut.value?.let { outState.putString(STATE_SHORTCUT, it) }
        iconShortcut.value?.let { outState.putString(STATE_ICON_SHORTCUT, it) }
    }

    /** Re-checked on the way back in, the same way as when it first arrived. */
    private fun restorePending(state: Bundle) {
        if (!seedVault.hasWallet()) return
        state.getString(STATE_PAYMENT_LINK)?.let(PaymentLink::accept)?.let { paymentLink.value = it }
        state.getString(STATE_ICON_SHORTCUT)?.takeIf { it in ICON_SHORTCUTS.values }?.let { iconShortcut.value = it }
        if (!keepsWalletTaps()) return
        state.getString(STATE_SCHEDULED_ID)?.takeIf { SCHEDULED_ID.matches(it) }?.let { scheduledId.value = it }
        state.getString(STATE_SHORTCUT)?.takeIf { it in WALLET_TAPS.values }?.let { shortcut.value = it }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readPaymentLink(intent)
        readScheduledId(intent)
        readShortcut(intent)
    }

    private fun keepsWalletTaps() = LaunchRules.keepsWalletTap(activeProfile.isDecoy, appLock.locked.value)

    /** A tapped widget button, notification or icon shortcut. Only the known screens, and only when there is a wallet. */
    private fun readShortcut(intent: Intent?) {
        if (!seedVault.hasWallet()) return
        val action = IntentReading.action(intent)
        ICON_SHORTCUTS[action]?.let { iconShortcut.value = it }
        if (keepsWalletTaps()) WALLET_TAPS[action]?.let { shortcut.value = it }
    }

    /** A tapped "time to send" reminder. Only a well-formed id, and only when there is a wallet; Send looks it up. */
    private fun readScheduledId(intent: Intent?) {
        if (!seedVault.hasWallet() || !keepsWalletTaps()) return
        IntentReading.stringExtra(intent, EXTRA_SCHEDULED_ID)
            ?.takeIf { SCHEDULED_ID.matches(it) }
            ?.let { scheduledId.value = it }
    }

    /**
     * Only a readable `ethereum:` link, and only when there is a wallet to pay from. Unlike widget buttons and
     * reminders (which belong to the real wallet), a link is not tied to a wallet: it opens in whichever wallet the
     * PIN unlocks, the decoy included, so the decoy behaves like a real wallet. Send still asks for that wallet's PIN.
     */
    private fun readPaymentLink(intent: Intent?) {
        val action = IntentReading.action(intent)
        val opensLink = action == Intent.ACTION_VIEW || action == NfcAdapter.ACTION_NDEF_DISCOVERED
        if (!opensLink || !seedVault.hasWallet()) return
        PaymentLink.accept(IntentReading.data(intent))?.let { paymentLink.value = it }
    }

    companion object {
        /** Extra on the reminder's intent: which scheduled transfer to open in Send. */
        const val EXTRA_SCHEDULED_ID = "app.gallium.wallet.scheduled_id"

        /**
         * Actions of the widget's Send / Receive buttons: which screen to open after unlocking. The screen is told
         * by the action, not by an extra: extras don't make two pending intents different, so the system may hand
         * one button the other's.
         */
        const val ACTION_OPEN_SEND = "app.gallium.wallet.widget.OPEN_SEND"
        const val ACTION_OPEN_RECEIVE = "app.gallium.wallet.widget.OPEN_RECEIVE"
        const val OPEN_SEND = "send"
        const val OPEN_RECEIVE = "receive"
        const val OPEN_SCAN = "scan"

        /** The same for a tapped notification: the screen that shows what it was about. */
        const val ACTION_OPEN_HISTORY = "app.gallium.wallet.alert.OPEN_HISTORY"
        const val ACTION_OPEN_PERMISSIONS = "app.gallium.wallet.alert.OPEN_PERMISSIONS"
        const val ACTION_OPEN_BILLS = "app.gallium.wallet.alert.OPEN_BILLS"
        const val OPEN_HISTORY = "history"
        const val OPEN_PERMISSIONS = "permissions"
        const val OPEN_BILLS = "bills"

        /** Taps that belong to the real wallet, by intent action. */
        private val WALLET_TAPS = mapOf(
            ACTION_OPEN_SEND to OPEN_SEND,
            ACTION_OPEN_RECEIVE to OPEN_RECEIVE,
            ACTION_OPEN_HISTORY to OPEN_HISTORY,
            ACTION_OPEN_PERMISSIONS to OPEN_PERMISSIONS,
            ACTION_OPEN_BILLS to OPEN_BILLS,
        )

        /** Shortcuts of the app's icon, by intent action (res/xml/shortcuts.xml). */
        private val ICON_SHORTCUTS = mapOf(
            "app.gallium.wallet.shortcut.SEND" to OPEN_SEND,
            "app.gallium.wallet.shortcut.RECEIVE" to OPEN_RECEIVE,
            "app.gallium.wallet.shortcut.SCAN" to OPEN_SCAN,
        )

        private val SCHEDULED_ID = Regex("^[A-Za-z0-9-]{1,64}$")

        private const val STATE_PAYMENT_LINK = "pending_payment_link"
        private const val STATE_SCHEDULED_ID = "pending_scheduled_id"
        private const val STATE_SHORTCUT = "pending_shortcut"
        private const val STATE_ICON_SHORTCUT = "pending_icon_shortcut"

        /** After this long without the saved theme the app draws with the defaults rather than keep the splash. */
        private const val SPLASH_TIMEOUT_MILLIS = 3_000L
    }

    private fun rememberNightMode(mode: ThemeMode) {
        val nightMode = when (mode) {
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK, ThemeMode.BLACK -> UiModeManager.MODE_NIGHT_YES
        }
        getSystemService(UiModeManager::class.java).setApplicationNightMode(nightMode)
    }

    /** Holds the first frame (and so the system splash screen, API 31+) until [ready] is true. */
    private fun keepSplashUntil(ready: () -> Boolean) {
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (!ready()) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}
