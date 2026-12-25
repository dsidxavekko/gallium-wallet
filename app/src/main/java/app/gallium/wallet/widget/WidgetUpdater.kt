package app.gallium.wallet.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.data.ActiveProfile
import app.gallium.wallet.core.data.WidgetBalance
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import app.gallium.wallet.core.data.backgroundScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What the widget's own classes (created by the system, not by Hilt) need from the app. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDependencies {
    fun widgetUpdater(): WidgetUpdater
    fun widgetStore(): WidgetStore
    fun widgetTheme(): WidgetTheme
    fun network(): ArcNetwork
}

internal fun Context.widgetDependencies(): WidgetDependencies =
    EntryPointAccessors.fromApplication(applicationContext, WidgetDependencies::class.java)

/**
 * Keeps the widget's number fresh: a background look every 15 minutes (Android's shortest repeat) while a widget
 * is on the home screen, and one more whenever the person leaves the app. Nothing runs when no widget is placed.
 */
@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val balance: WidgetBalance,
    private val store: WidgetStore,
    private val network: ArcNetwork,
    private val profile: ActiveProfile,
) {
    private val scope = backgroundScope(Dispatchers.Default)

    /** Reads the balance and redraws every widget. Offline, the last number stays with its time. */
    suspend fun refresh() {
        // The balance of the decoy wallet must never reach the home screen.
        if (profile.isDecoy || !anyPlaced()) return
        try {
            balance.load()?.let { store.save(network.chainId, it, System.currentTimeMillis()) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A network or storage problem: keep what was shown; the time next to it tells how old it is.
        }
        BalanceWidget().updateAll(context)
    }

    /** Fire-and-forget [refresh], for places that can't wait (the app going to the background). */
    fun refreshSoon() {
        scope.launch { refresh() }
    }

    /** Puts dots in place of the number on every widget, until the person taps the eye. */
    fun hideBalance() {
        scope.launch {
            store.hide()
            BalanceWidget().updateAll(context)
        }
    }

    /** [hideBalance], but only if [hide] and only the first time this is ever asked: see [WidgetStore.hideOnce]. */
    fun hideBalanceOnce(hide: Boolean) {
        scope.launch {
            store.hideOnce(hide)
            if (hide) BalanceWidget().updateAll(context)
        }
    }

    /** The first widget was placed. */
    fun start() {
        val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        refreshSoon()
    }

    /** The last widget was removed. */
    fun stop() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        scope.launch { store.forgetBalance() }
    }

    private suspend fun anyPlaced(): Boolean =
        GlanceAppWidgetManager(context).getGlanceIds(BalanceWidget::class.java).isNotEmpty()

    private companion object {
        const val WORK_NAME = "widget_refresh"
        const val INTERVAL_MINUTES = 15L
    }
}

/** One background refresh of the widget. */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        applicationContext.widgetDependencies().widgetUpdater().refresh()
        return Result.success()
    }
}
