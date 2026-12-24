package app.gallium.wallet

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import app.gallium.wallet.core.data.WalletProfile
import java.util.UUID

/**
 * Keeps the screens of one wallet apart from the screens of the other. Every time the open wallet changes, a new
 * [Generation] begins: the UI is built again under it, with its own [ViewModelStore] and its own saved state, so a
 * ViewModel (and the navigation back stack, which keeps its entries' ViewModels in the same store) of the previous
 * wallet can never be reused by the next one.
 *
 * A ViewModel of the activity itself: a rotation must keep the open wallet's screens (a payment being sent, a phrase
 * being written down), so only a change of wallet or the end of the activity releases them.
 */
class ProfileSession(private val saved: SavedStateHandle) : ViewModel() {

    /** One run of the UI for one wallet. */
    class Generation internal constructor(
        /** Random, so no two generations can ever claim each other's saved state. */
        val id: String,
        val profile: WalletProfile,
        /** Whether there was a wallet when these screens began: if so, onboarding has no place in them. */
        val startedWithWallet: Boolean,
    ) : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()

        /** Belongs to the screens, so what it is waiting for is remembered across a rotation. */
        internal val externalOpens = ExternalOpenGate()

        /** True once the store has been cleared. */
        var released = false
            private set

        internal fun clear() {
            released = true
            viewModelStore.clear()
        }
    }

    private var current: Generation? = null
    private val replaced = mutableListOf<Generation>()
    private val dropped = mutableSetOf<String>()

    /**
     * The generation for [profile]: the current one, or a new one when the wallet has changed. After the system ended
     * the process, the saved id is taken up again only by the same wallet; the other one starts from nothing.
     */
    @Synchronized
    fun generationFor(profile: WalletProfile, hasWallet: () -> Boolean): Generation {
        val previous = current
        if (previous != null && previous.profile == profile) return previous
        val savedId = saved.get<String>(KEY_ID)
        val id = savedId?.takeIf { previous == null && saved.get<String>(KEY_PROFILE) == profile.name }
            ?: UUID.randomUUID().toString()
        if (savedId != null && savedId != id) dropped += savedId
        saved[KEY_ID] = id
        saved[KEY_PROFILE] = profile.name
        previous?.let { replaced += it }
        return Generation(id, profile, hasWallet()).also { current = it }
    }

    /** Ids whose saved UI state must be thrown away: another wallet's screens have taken their place. */
    @Synchronized
    fun droppedIds(): List<String> = dropped.toList()

    /** Clears every ViewModel of the generations another has replaced; called once their UI has left the screen. */
    @Synchronized
    fun releaseReplaced() {
        replaced.forEach(Generation::clear)
        replaced.clear()
    }

    public override fun onCleared() {
        releaseReplaced()
        current?.clear()
        current = null
    }

    private companion object {
        const val KEY_ID = "generation_id"
        const val KEY_PROFILE = "generation_profile"
    }
}
