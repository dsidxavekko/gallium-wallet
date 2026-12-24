package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress

/**
 * "Test transfer": before a big amount goes to an address the user has never used, the wallet offers to send
 * one whole unit first, so a typo or a wrong address costs a dollar instead of the whole sum.
 */
object TestTransfer {
    /** The test amount, in whole units of the asset. */
    const val TEST_UNITS = "1"

    /** From this many whole units (inclusive) a test is offered; below it the test would be a big share of the sum. */
    const val THRESHOLD_UNITS = "50"

    /** Exactly one whole unit of [asset] (in the asset's own decimals). */
    fun amount(asset: Asset): TokenAmount = requireNotNull(asset.parse(TEST_UNITS))

    private fun threshold(asset: Asset): TokenAmount = requireNotNull(asset.parse(THRESHOLD_UNITS))

    /** True when a test is worth offering: a new recipient and an amount from the threshold up. */
    fun offer(asset: Asset, amount: TokenAmount, recipientKnown: Boolean): Boolean =
        !recipientKnown && amount >= threshold(asset)

    /** What is left to send after the test went out; zero if the test was the whole amount. */
    fun rest(full: TokenAmount, test: TokenAmount): TokenAmount {
        require(full.decimals == test.decimals) { "Amounts must use the same decimals" }
        return TokenAmount((full.units - test.units).max(java.math.BigInteger.ZERO), full.decimals)
    }

    /**
     * The user knows [recipient] if it is their own address, a saved contact or someone they already sent to.
     * Senders don't count: anyone can send you something, which says nothing about this address being right.
     */
    fun isKnown(
        recipient: EvmAddress,
        own: EvmAddress?,
        contacts: Collection<EvmAddress>,
        history: List<Activity>?,
        /** Addresses sent to in the past, also those no longer in [history]. */
        recipients: Collection<EvmAddress> = emptyList(),
    ): Boolean =
        recipient == own ||
            recipient in contacts ||
            recipient in recipients ||
            history.orEmpty().any { item ->
                val kind = item.kind
                !item.failed && kind is Activity.Kind.Sent && kind.to == recipient
            }
}
