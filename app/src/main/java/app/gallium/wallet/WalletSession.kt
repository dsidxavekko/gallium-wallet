package app.gallium.wallet

import androidx.lifecycle.ViewModel

/**
 * What the wallet's screens need to remember for as long as the activity lives, across rotations and locks.
 * [startedWithWallet]: whether there was a wallet when they began; if so, onboarding has no place in them.
 */
internal class WalletSession(val startedWithWallet: Boolean) : ViewModel() {
    val externalOpens = ExternalOpenGate()
}
