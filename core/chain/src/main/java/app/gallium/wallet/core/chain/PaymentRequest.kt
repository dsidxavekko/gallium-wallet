package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress

/**
 * Builds the EIP-681 link behind a payment request ("please send me $25").
 *
 * - USDC is the native balance on Arc, so it is a plain transfer: `ethereum:<me>@<chain>?value=<18-decimal units>`.
 * - EURC and USYC are ERC-20 tokens: `ethereum:<token>@<chain>/transfer?address=<me>&uint256=<6-decimal units>`.
 *
 * Units are written as plain integers (never `1e18`), so every wallet reads them the same way.
 */
object PaymentRequest {

    /** The link for "pay me, any amount": the address on this network, which the payer's wallet fills into Send. */
    fun addressUri(network: ArcNetwork, recipient: EvmAddress): String = "ethereum:${recipient.checksummed}@${network.chainId}"

    fun uri(network: ArcNetwork, recipient: EvmAddress, asset: Asset, amount: TokenAmount): String {
        require(amount.decimals == asset.decimals) { "Amount is not in ${asset.symbol} units" }
        require(!amount.isZero) { "A request needs an amount" }
        return when (asset) {
            Asset.USDC -> "ethereum:${recipient.checksummed}@${network.chainId}?value=${amount.units}"
            else -> "ethereum:${network.tokenOf(asset).checksummed}@${network.chainId}" +
                "/transfer?address=${recipient.checksummed}&uint256=${amount.units}"
        }
    }
}
