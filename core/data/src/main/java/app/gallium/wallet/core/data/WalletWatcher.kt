package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.AssetBalances
import app.gallium.wallet.core.chain.AllowanceScanner
import app.gallium.wallet.core.chain.ChainException
import app.gallium.wallet.core.chain.ChainRpc
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import javax.inject.Inject

/** What one look at the wallet found. */
data class WatchReport(val received: List<Received>, val suspicious: List<Suspicion>) {
    val isEmpty: Boolean get() = received.isEmpty() && suspicious.isEmpty()

    companion object {
        val NOTHING = WatchReport(emptyList(), emptyList())
    }
}

/**
 * Looks at the wallet in the background and says what arrived ([IncomingMoney]) and what happened that the
 * person may not have done ([SuspiciousActivity]). The phone can't be pushed to (no server in v1), so this is polled.
 *
 * One look reads the chain once, whichever alerts are switched on. If the person used the app since the
 * previous look, balance changes are theirs (a swap, a test transfer to themselves) or already on the
 * Home screen: they are remembered but not reported.
 */
class WalletWatcher internal constructor(
    private val vault: SeedVault,
    private val readBalances: suspend (EvmAddress) -> Map<Asset, TokenAmount>,
    private val readNonce: suspend (EvmAddress) -> BigInteger,
    /** Null where the explorer can't be asked (mainnet for now): permissions are then not watched. */
    private val readPermissions: (suspend (EvmAddress) -> Set<PermissionKey>)?,
    private val balanceStore: IncomingStore,
    private val watchStore: WatchStore,
    private val now: () -> Long,
) {
    @Inject constructor(
        vault: SeedVault,
        balances: AssetBalances,
        rpc: ChainRpc,
        scanner: AllowanceScanner,
        network: ArcNetwork,
        balanceStore: IncomingStore,
        watchStore: WatchStore,
    ) : this(
        vault,
        balances::of,
        rpc::nonce,
        if (network.explorerApiAvailable) permissionReader(scanner) else null,
        balanceStore,
        watchStore,
        System::currentTimeMillis,
    )

    /**
     * Throws [ChainException] when balances or the transaction count can't be read; nothing is saved then.
     * A permission scan that fails only skips the permission check this time.
     */
    suspend fun check(incoming: Boolean = true, suspicious: Boolean = true): WatchReport {
        val owner = vault.address() ?: return WatchReport.NOTHING
        // Read before the chain: a payment sent in between then looks like "the app sent more" (quiet),
        // never like "someone else sent it" (a false alarm).
        val ownSent = watchStore.ownSent()
        val balances = readBalances(owner)
        val nonce = readNonce(owner)
        val permissions = if (suspicious) readPermissions?.let { read -> permissionsOrNull(read, owner) } else null

        val seenBalances = balanceStore.read()
        val seen = watchStore.read()
        val time = now()
        balanceStore.saveBalances(balances, time)
        // Permissions are only kept fresh while that alert is on: after a pause the first look starts over.
        watchStore.save(nonce, ownSent, if (suspicious) permissions ?: seen.permissions else null)

        val appUsed = seenBalances.usedAt > seenBalances.checkedAt
        val received = if (incoming && !appUsed) IncomingMoney.detect(seenBalances.balances, balances) else emptyList()
        val found = if (suspicious) {
            val before = WatchBaseline(seenBalances.balances, seen.nonce, seen.ownSent, seen.permissions)
            SuspiciousActivity.detect(before, WatchLook(balances, nonce, ownSent, permissions), appUsed)
        } else {
            emptyList()
        }
        return WatchReport(received, found)
    }

    suspend fun markAppUsed() = balanceStore.markUsed(now())

    private suspend fun permissionsOrNull(read: suspend (EvmAddress) -> Set<PermissionKey>, owner: EvmAddress): Set<PermissionKey>? =
        try {
            read(owner)
        } catch (_: ChainException) {
            null
        }

    private companion object {
        fun permissionReader(scanner: AllowanceScanner): suspend (EvmAddress) -> Set<PermissionKey> = { owner ->
            // Only Circle's tokens: any contract can emit an Approval naming this wallet, and an alert for it would
            // be a free way to scare the person into "fixing" it on a phishing site.
            scanner.scan(owner).filter { it.official != null }.map { PermissionKey(it.token, it.spender, it.unlimited) }.toSet()
        }
    }
}
