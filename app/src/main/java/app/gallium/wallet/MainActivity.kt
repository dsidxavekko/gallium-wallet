package app.gallium.wallet

import android.app.UiModeManager
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.fragment.app.FragmentActivity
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

    private val profileSession by lazy { ProfileSession(activeProfile.current) }

    /** An `ethereum:` payment link waiting for the app to be unlocked; Send opens with it, then it is cleared. */
    private val paymentLink = MutableStateFlow<String?>(null)

    /** The id of a scheduled transfer whose reminder was tapped, waiting for the app to be unlocked. */
    private val scheduledId = MutableStateFlow<String?>(null)

    /** A widget shortcut ([OPEN_SEND] / [OPEN_RECEIVE]) waiting for the app to be unlocked. */
    private val shortcut = MutableStateFlow<String?>(null)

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
        // Not again after the system recreates the activity: the link was handled the first time. What was still
        // waiting for the PIN (a rotation on the lock screen, say) comes back from the saved state instead.
        if (savedInstanceState == null) {
            readPaymentLink(intent)
            readScheduledId(intent)
            readShortcut(intent)
        } else {
            restorePending(savedInstanceState)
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
                val link by paymentLink.collectAsStateWithLifecycle()
                val reminder by scheduledId.collectAsStateWithLifecycle()
                val open by shortcut.collectAsStateWithLifecycle()
                val focusManager = LocalFocusManager.current
                val profile by activeProfile.flow.collectAsStateWithLifecycle()
                // The wallet changed (the other PIN was typed): a new UI generation, with new ViewModels and a new
                // back stack, so nothing of the previous wallet is shown or reused. Same wallet: nothing changes.
                val generation = remember(profile) { profileSession.generationFor(profile) }
                // Widget buttons and reminders belong to the real wallet only.
                LaunchedEffect(profile) {
                    if (profile != WalletProfile.REAL) {
                        scheduledId.value = null
                        shortcut.value = null
                    }
                }
                LaunchedEffect(locked) { if (locked) focusManager.clearFocus(force = true) }
                Box(Modifier.fillMaxSize()) {
                    // The app stays composed under the lock so navigation state survives. While locked it is
                    // hidden from accessibility services and takes no keys: the lock's own window has the focus,
                    // this is a second line of defence.
                    Box(
                        if (locked) {
                            Modifier.clearAndSetSemantics { }.onPreviewKeyEvent { true }
                        } else {
                            Modifier
                        },
                    ) {
                        key(generation.number) {
                            DisposableEffect(generation) { onDispose { profileSession.release(generation) } }
                            CompositionLocalProvider(LocalViewModelStoreOwner provides generation) {
                                GalliumNavHost(
                                    // Asked again for every UI generation: a wallet made in this very session (onboarding)
                                    // must not send the next generation back to the welcome screen.
                                    // A cheap file-existence check, fine on the main thread.
                                    hasWallet = remember(generation.number) { seedVault.hasWallet() },
                                    paymentLink = link,
                                    locked = locked,
                                    onPaymentLinkOpened = { paymentLink.value = null },
                                    scheduledId = reminder.takeIf { profile == WalletProfile.REAL },
                                    onScheduledOpened = { scheduledId.value = null },
                                    shortcut = open.takeIf { profile == WalletProfile.REAL },
                                    onShortcutOpened = { shortcut.value = null },
                                )
                            }
                        }
                    }
                    LockOverlay(locked)
                }
            }
        }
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
    }

    /** Re-checked on the way back in, the same way as when it first arrived. */
    private fun restorePending(state: Bundle) {
        if (!seedVault.hasWallet()) return
        state.getString(STATE_PAYMENT_LINK)?.let(PaymentLink::accept)?.let { paymentLink.value = it }
        if (activeProfile.isDecoy) return
        state.getString(STATE_SCHEDULED_ID)?.takeIf { SCHEDULED_ID.matches(it) }?.let { scheduledId.value = it }
        state.getString(STATE_SHORTCUT)?.takeIf { it == OPEN_SEND || it == OPEN_RECEIVE }?.let { shortcut.value = it }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readPaymentLink(intent)
        readScheduledId(intent)
        readShortcut(intent)
    }

    /** A tapped Send / Receive button of the home-screen widget. Only the two known screens, and only when there is a wallet. */
    private fun readShortcut(intent: Intent?) {
        if (!seedVault.hasWallet() || activeProfile.isDecoy) return
        when (IntentReading.action(intent)) {
            ACTION_OPEN_SEND -> shortcut.value = OPEN_SEND
            ACTION_OPEN_RECEIVE -> shortcut.value = OPEN_RECEIVE
        }
    }

    /** A tapped "time to send" reminder. Only a well-formed id, and only when there is a wallet; Send looks it up. */
    private fun readScheduledId(intent: Intent?) {
        if (!seedVault.hasWallet() || activeProfile.isDecoy) return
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

        private val SCHEDULED_ID = Regex("^[A-Za-z0-9-]{1,64}$")

        private const val STATE_PAYMENT_LINK = "pending_payment_link"
        private const val STATE_SCHEDULED_ID = "pending_scheduled_id"
        private const val STATE_SHORTCUT = "pending_shortcut"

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
