package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress

/**
 * The last check before a transfer is signed: the transaction itself, read back from its own bytes, must do exactly
 * what the screen says — [amount] of [asset] to [recipient], and nothing else. The screen and the quote are built
 * from the same values today; this keeps a future slip from showing one payment and signing another.
 */
object TransferCheck {
    fun matches(quote: TransactionQuote, network: ArcNetwork, asset: Asset, recipient: EvmAddress, amount: TokenAmount): Boolean {
        if (amount.decimals != asset.decimals || amount.isZero) return false
        return when (asset) {
            // Native: the value goes straight to the recipient; the data can only be a payment note.
            Asset.USDC -> quote.to == recipient &&
                CallDecoder.decode(quote.to, quote.value, quote.data, toIsWallet = true) == listOf(TxEffect.SendsUsdc(amount, recipient))
            // A token: no USDC moves, and the one call is Circle's own token's `transfer` (a note may follow its arguments).
            else -> quote.to == network.tokenOf(asset) && quote.value.isZero &&
                CallDecoder.decode(quote.to, quote.value, quote.data, toIsWallet = false) ==
                listOf(TxEffect.SendsToken(quote.to, recipient, amount.units))
        }
    }
}
