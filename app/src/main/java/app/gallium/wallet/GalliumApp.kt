package app.gallium.wallet

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.gallium.wallet.alerts.IncomingAlertScheduler
import app.gallium.wallet.alerts.ScheduledSendScheduler
import app.gallium.wallet.core.data.AppLock
import app.gallium.wallet.widget.WidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class GalliumApp : Application() {

    @Inject lateinit var appLock: AppLock
    @Inject lateinit var incomingAlerts: IncomingAlertScheduler
    @Inject lateinit var scheduledSends: ScheduledSendScheduler
    @Inject lateinit var widget: WidgetUpdater

    override fun onCreate() {
        super.onCreate()
        // Whole-app foreground/background, not per screen: rotating or opening the biometric sheet doesn't count.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                appLock.onForeground()
                incomingAlerts.appUsed()
            }

            override fun onStop(owner: LifecycleOwner) {
                appLock.onBackground()
                incomingAlerts.appUsed()
                // Whatever was sent or received in the app shows on the home-screen widget right away.
                widget.refreshSoon()
            }
        })
        incomingAlerts.start()
        scheduledSends.start()
    }
}
