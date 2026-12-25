package app.gallium.wallet.feature.settings

import android.app.KeyguardManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.AppSettings
import app.gallium.wallet.core.data.BackupCheckState
import app.gallium.wallet.core.data.BackupReminder
import app.gallium.wallet.core.data.DecoyWallet
import app.gallium.wallet.core.data.SeedVault
import app.gallium.wallet.core.ui.canUseStrongBiometrics
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One thing that keeps the money safe, most important first. */
enum class SafetyItem { PhraseCheck, ScreenLock, Permissions, DriveCopy, Fingerprint, Alerts }

enum class SafetyStatus {
    Good,

    /** Worth doing something about: a tap leads there. */
    Attention,
    Checking,

    /** Couldn't be found out just now. */
    Unknown,
}

/** What the screen is worked out from. A null means the item doesn't apply here and isn't listed. */
internal data class SafetyFacts(
    val screenLock: Boolean,
    val backup: BackupCheckState?,
    val fingerprint: Boolean?,
    val alerts: Boolean?,
    val permissions: SafetyStatus?,
)

/** The list, from the facts. Pure. */
internal object SafetyCheck {
    fun items(facts: SafetyFacts, now: Long): List<Pair<SafetyItem, SafetyStatus>> = listOfNotNull(
        facts.backup?.let { SafetyItem.PhraseCheck to status(phraseKnown(it, now)) },
        SafetyItem.ScreenLock to status(facts.screenLock),
        facts.permissions?.let { SafetyItem.Permissions to it },
        facts.backup?.let { SafetyItem.DriveCopy to status(it.cloudBackedUpAt != null) },
        facts.fingerprint?.let { SafetyItem.Fingerprint to status(it) },
        facts.alerts?.let { SafetyItem.Alerts to status(it) },
    )

    /** The phrase was checked, and not so long ago that Home would ask again. */
    private fun phraseKnown(backup: BackupCheckState, now: Long): Boolean =
        backup.checkedAt?.let { now - it < BackupReminder.REPEAT_AFTER_DAYS * BackupReminder.DAY_MS } == true

    private fun status(good: Boolean) = if (good) SafetyStatus.Good else SafetyStatus.Attention
}

/**
 * Settings → Safety check: what is in order and what is worth doing. It only looks. In the decoy wallet it lists what that
 * wallet's settings have, so nothing hints at another one.
 */
@HiltViewModel
class SafetyViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: AppSettings,
    private val vault: SeedVault,
    private val decoy: DecoyWallet,
    private val profile: ActiveProfile,
    private val scanner: AllowanceScanner,
    private val network: ArcNetwork,
) : ViewModel() {

    private val _items = MutableStateFlow<List<Pair<SafetyItem, SafetyStatus>>?>(null)

    /** Null until the first look. */
    val items: StateFlow<List<Pair<SafetyItem, SafetyStatus>>?> = _items.asStateFlow()

    private var job: Job? = null

    /** Every time the screen comes to the front: the person may be back from fixing something. */
    fun look() {
        job?.cancel()
        job = viewModelScope.launch {
            val asks = network.explorerApiAvailable
            val facts = facts(if (asks) SafetyStatus.Checking else null)
            _items.value = SafetyCheck.items(facts, System.currentTimeMillis())
            if (asks) _items.value = SafetyCheck.items(facts.copy(permissions = permissions()), System.currentTimeMillis())
        }
    }

    private suspend fun facts(permissions: SafetyStatus?): SafetyFacts {
        val real = !profile.isDecoy
        return withContext(Dispatchers.IO) {
            SafetyFacts(
                screenLock = context.getSystemService(KeyguardManager::class.java).isDeviceSecure,
                backup = if (real) settings.backupCheck.first() else null,
                // Not possible while a decoy exists (a finger can be forced), nor on a phone without a strong sensor.
                fingerprint = if (real && !decoy.hasDecoy() && canUseStrongBiometrics(context)) vault.isBiometricsEnabled() else null,
                alerts = if (real) settings.suspiciousAlerts.first() else null,
                permissions = permissions,
            )
        }
    }

    /** Only unlimited permissions over Circle's money: any other token can claim whatever it likes. */
    private suspend fun permissions(): SafetyStatus = try {
        val report = withContext(Dispatchers.IO) { scanner.scanReport(checkNotNull(vault.address())) }
        when {
            report.allowances.any { it.official != null && it.unlimited } -> SafetyStatus.Attention
            report.circleComplete -> SafetyStatus.Good
            else -> SafetyStatus.Unknown
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SafetyStatus.Unknown
    }
}
