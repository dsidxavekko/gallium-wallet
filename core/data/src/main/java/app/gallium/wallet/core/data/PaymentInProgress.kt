package app.gallium.wallet.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether a payment or a swap is on its way right now. The app then keeps its screen: a payment link or a reminder
 * waits instead of replacing the screen that is about to show what happened. In memory only, one per process.
 */
object PaymentInProgress {

    private val holders = mutableSetOf<Any>()
    private val state = MutableStateFlow(false)

    val busy: StateFlow<Boolean> = state.asStateFlow()

    @Synchronized
    fun set(holder: Any, paying: Boolean) {
        if (paying) holders += holder else holders -= holder
        state.value = holders.isNotEmpty()
    }
}

/** Marks a payment as on its way for as long as [paying] says so; ending this scope takes the mark away. */
fun CoroutineScope.holdWhilePaying(paying: Flow<Boolean>): Job = launch {
    val holder = Any()
    try {
        paying.collect { PaymentInProgress.set(holder, it) }
    } finally {
        PaymentInProgress.set(holder, false)
    }
}
