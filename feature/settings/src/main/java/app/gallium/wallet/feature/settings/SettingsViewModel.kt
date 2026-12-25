package app.gallium.wallet.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.chain.InboxApi
import app.gallium.wallet.core.chain.NetworkChoice
import app.gallium.wallet.core.data.AccentColor
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.ProfileDataStores
import app.gallium.wallet.core.data.ScheduledTransfers
import app.gallium.wallet.core.data.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: AppSettings,
    private val networkChoice: NetworkChoice,
    val network: ArcNetwork,
    private val profile: ActiveProfile,
    private val inbox: InboxApi,
    scheduled: ScheduledTransfers,
    stores: ProfileDataStores,
) : ViewModel() {

    /** Some change couldn't be stored and lasts only while the wallet stays open: the screen says so. */
    val unsavedChanges: StateFlow<Boolean> = stores.unsaved
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = false)

    /** The decoy wallet has no backups and no scheduled transfers: those entries are hidden while it is open. */
    val isDecoy: Boolean get() = profile.isDecoy

    /** Feedback goes through the Gallium server: hidden without one, and in the decoy wallet like "Receive notes". */
    val feedbackAvailable: Boolean get() = inbox.isAvailable && !profile.isDecoy

    /** The first-transfer tutorial needs free test dollars: only test networks offer it. */
    val tutorialAvailable: Boolean = network.faucetUrl != null

    /** Saves the choice at once. The app builds everything around one network at start, so the caller restarts it. */
    fun saveNetwork(chosen: ArcNetwork) = networkChoice.select(chosen)

    /** Null until the stored value is read, so the switch doesn't flash a wrong choice. */
    val themeMode: StateFlow<ThemeMode?> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    /** Null until read, like [themeMode]. */
    val accentColor: StateFlow<AccentColor?> = settings.accentColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setAccentColor(accent: AccentColor) {
        viewModelScope.launch { settings.setAccentColor(accent) }
    }

    /** Null until read, like [themeMode]. */
    val totalCurrency: StateFlow<Fiat?> = settings.totalCurrency
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setTotalCurrency(currency: Fiat) {
        viewModelScope.launch { settings.setTotalCurrency(currency) }
    }

    /** Null until read, like [themeMode]. */
    val incomingAlerts: StateFlow<Boolean?> = settings.incomingAlerts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setIncomingAlerts(enabled: Boolean) {
        viewModelScope.launch { settings.setIncomingAlerts(enabled) }
    }

    /** The sum from which Send asks once more; null while that is off (or not read yet). */
    val bigPayment: StateFlow<Int?> = settings.bigPayment
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setBigPayment(amount: Int?) {
        viewModelScope.launch { settings.setBigPayment(amount) }
    }

    /** Null until read, like [incomingAlerts]. */
    val suspiciousAlerts: StateFlow<Boolean?> = settings.suspiciousAlerts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setSuspiciousAlerts(enabled: Boolean) {
        viewModelScope.launch { settings.setSuspiciousAlerts(enabled) }
    }

    /** Simple mode still shows scheduled transfers while some are waiting, so they can be found and cancelled. */
    val hasScheduled: StateFlow<Boolean> = scheduled.transfers.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = false)

    /** Null until read, like [themeMode]. */
    val simpleMode: StateFlow<Boolean?> = settings.simpleMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), initialValue = null)

    fun setSimpleMode(enabled: Boolean) {
        viewModelScope.launch { settings.setSimpleMode(enabled) }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
