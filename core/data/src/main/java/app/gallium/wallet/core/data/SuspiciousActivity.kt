package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/**
 * A permission one app holds over one token. The amount is not part of it, but whether it is unlimited is:
 * a small permission growing into an unlimited one is news.
 */
data class PermissionKey(val token: EvmAddress, val spender: EvmAddress, val unlimited: Boolean)

/** Something that happened to the wallet which the person may not have done. */
sealed interface Suspicion {
    /** The wallet sent a transaction that this app didn't send: someone else holds the recovery phrase, or another wallet app does. */
    data object UnknownTransaction : Suspicion

    /** A balance went down although the wallet sent nothing: an app used a permission to take it. */
    data class MoneyLeft(val asset: Asset, val amount: TokenAmount) : Suspicion

    /** An app was given a permission it didn't have at the previous look. */
    data class NewPermission(val token: EvmAddress, val spender: EvmAddress, val unlimited: Boolean) : Suspicion
}

/** What was seen at the previous look. Any part is null if it wasn't known then (first look, or the explorer was down). */
data class WatchBaseline(
    val balances: Map<Asset, TokenAmount>?,
    /** The wallet's transaction count (including pending ones). */
    val nonce: BigInteger?,
    /** How many payments this app had sent by then (see [OwnTransactions]). */
    val ownSent: Long,
    val permissions: Set<PermissionKey>?,
)

/** What is seen now. [permissions] is null when they couldn't be read (mainnet explorer closed, or it is busy). */
data class WatchLook(
    val balances: Map<Asset, TokenAmount>,
    val nonce: BigInteger,
    val ownSent: Long,
    val permissions: Set<PermissionKey>?,
)

/**
 * Tells what changed in the wallet without the person doing it. Pure, so every rule is easy to test.
 *
 * The app counts what it sends itself ([OwnTransactions]). The chain counts everything the wallet sent.
 * If the chain's count grew more than the app's, something else is using the recovery phrase.
 *
 * Changes made while the person was in the app ([appUsed]) are not reported for balances and permissions:
 * a swap approves Permit2, a test transfer changes balances. The unknown-transaction rule ignores [appUsed],
 * since the app's own count already covers its own payments.
 */
object SuspiciousActivity {
    /** One cent / one cent of a euro / 0.01 USYC, like [IncomingMoney.MIN_AMOUNT]. */
    const val MIN_AMOUNT = "0.01"

    /** [before] is null on the very first look: nothing to compare with, so nothing is reported. Worst first. */
    fun detect(before: WatchBaseline?, now: WatchLook, appUsed: Boolean): List<Suspicion> {
        if (before == null) return emptyList()
        val found = mutableListOf<Suspicion>()

        val grew = before.nonce?.let { now.nonce - it }
        val own = BigInteger.valueOf((now.ownSent - before.ownSent).coerceAtLeast(0))
        if (grew != null && grew > own) found += Suspicion.UnknownTransaction

        // A balance can only fall without a transaction of the wallet's own if an app used a permission.
        val oldBalances = before.balances
        if (grew != null && grew.signum() == 0 && !appUsed && oldBalances != null) {
            for (asset in Asset.entries) {
                val was = oldBalances[asset]?.units ?: continue
                val isNow = now.balances[asset]?.units ?: continue
                val left = was - isNow
                if (left >= checkNotNull(asset.parse(MIN_AMOUNT)).units) {
                    found += Suspicion.MoneyLeft(asset, TokenAmount(left, asset.decimals))
                }
            }
        }

        val oldPermissions = before.permissions
        val newPermissions = now.permissions
        if (!appUsed && oldPermissions != null && newPermissions != null) {
            newPermissions.filter { it !in oldPermissions }
                .sortedWith(compareByDescending<PermissionKey> { it.unlimited }.thenBy { it.token.checksummed }.thenBy { it.spender.checksummed })
                .forEach { found += Suspicion.NewPermission(it.token, it.spender, it.unlimited) }
        }
        return found
    }
}
