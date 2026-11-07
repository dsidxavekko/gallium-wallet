package app.gallium.wallet.core.chain

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Which Arc network the wallet uses: testnet (test money) until the person picks mainnet in Settings.
 * The choice is read once, when the app starts, and everything else is built around that one network,
 * so a change takes effect after the app restarts.
 */
@Singleton
class NetworkChoice @Inject constructor(@ApplicationContext context: Context) {

    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The saved network; testnet if nothing (or something unknown) is saved. */
    fun selected(): ArcNetwork = ArcNetwork.byChainId(prefs.getLong(CHAIN_ID, ArcNetwork.TESTNET.chainId)) ?: ArcNetwork.TESTNET

    /** Written at once (not in the background): the app is about to restart. */
    fun select(network: ArcNetwork) {
        prefs.edit().putLong(CHAIN_ID, network.chainId).commit()
    }

    private companion object {
        const val FILE = "network"
        const val CHAIN_ID = "chain_id"
    }
}
