package app.gallium.wallet.core.chain

/** How far past the latest block the phone's clock is believed: a block can be a few seconds old. */
const val MAX_CHAIN_LAG_SECONDS = 30L

/** How far ahead of the phone's clock the latest block may be before the node's time is not believed at all. */
const val MAX_CHAIN_LEAD_SECONDS = 15 * 60L

/**
 * "Now" for deadlines and permission expiry: the chain's clock, so a wrong clock on the phone can't stretch them.
 * Falls back to the phone's clock when the latest block's time can't be read. A phone clock that is ahead is trusted
 * only up to [MAX_CHAIN_LAG_SECONDS] past the block; one that is behind gives way to the chain (a deadline that is too
 * early only makes a swap fail safely, one that is too late weakens its protection).
 *
 * The block's time comes from a node, so it can't push "now" arbitrarily far either: more than
 * [MAX_CHAIN_LEAD_SECONDS] ahead of the phone throws [ChainException] and nothing is signed. Refused rather than
 * clamped: a clamped time would already be past on the chain, and a swap would fail only after its approvals.
 */
suspend fun ChainRpc.nowSeconds(): Long {
    val device = System.currentTimeMillis() / 1000
    val chain = try {
        latestBlockTime()
    } catch (_: ChainException) {
        null
    } ?: return device
    if (chain - device > MAX_CHAIN_LEAD_SECONDS) throw ChainException("The network's clock is far ahead of this phone's")
    return maxOf(chain, minOf(device, chain + MAX_CHAIN_LAG_SECONDS))
}
