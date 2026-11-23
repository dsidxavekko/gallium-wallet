package app.gallium.wallet

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.gallium.wallet.core.data.WalletProfile

/**
 * Keeps the screens of one wallet apart from the screens of the other. Every time the open wallet changes, a new
 * [Generation] begins: the UI is built again under it, with its own [ViewModelStore], so a ViewModel (and the
 * navigation back stack, which keeps its entries' ViewModels in the same store) of the previous wallet can never be
 * reused by the next one. The old generation is dropped with [release].
 */
class ProfileSession(initial: WalletProfile) {

    /** One run of the UI for one wallet. */
    class Generation internal constructor(val number: Int, val profile: WalletProfile) : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()

        /** True once [release] has cleared the store. */
        var released = false
            private set

        internal fun clear() {
            released = true
            viewModelStore.clear()
        }
    }

    private var current = Generation(0, initial)

    /** The generation for [profile]: the current one, or a new one when the wallet has changed. */
    @Synchronized
    fun generationFor(profile: WalletProfile): Generation {
        if (current.profile != profile) current = Generation(current.number + 1, profile)
        return current
    }

    /** Clears every ViewModel of [generation]; called when its UI has left the composition. */
    fun release(generation: Generation) = generation.clear()
}
