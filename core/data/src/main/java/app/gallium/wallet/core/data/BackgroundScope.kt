package app.gallium.wallet.core.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/**
 * A scope for fire-and-forget work outside any screen (saving a file, refreshing a widget).
 *
 * An exception in such work has nobody to show it to; without a handler it would crash the whole app, so a
 * full disk or a Keystore hiccup in the background could take the wallet down. It is dropped instead, and
 * nothing about it is logged: the work is retried by its next trigger.
 */
fun backgroundScope(dispatcher: CoroutineDispatcher): CoroutineScope =
    CoroutineScope(SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, _ -> })
