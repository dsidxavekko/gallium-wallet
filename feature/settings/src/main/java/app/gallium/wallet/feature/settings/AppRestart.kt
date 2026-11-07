package app.gallium.wallet.feature.settings

import android.content.Context
import android.content.Intent

/**
 * Starts the app again in a new process. Everything network-bound (the node connection, the explorer, the history
 * cache) is built once per process for the network chosen at start, so switching networks needs a fresh one.
 */
internal fun restartApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
    context.startActivity(Intent.makeRestartActivityTask(launch))
    Runtime.getRuntime().exit(0)
}
