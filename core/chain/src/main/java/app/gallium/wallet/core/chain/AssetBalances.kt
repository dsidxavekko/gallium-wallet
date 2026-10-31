package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Reads what the wallet holds of every [Asset]: native USDC, and EURC / USYC through `balanceOf`. */
class AssetBalances @Inject constructor(private val rpc: ChainRpc) {

    /** All assets, in [Asset] order. Throws [ChainException] if any balance can't be read. */
    suspend fun of(owner: EvmAddress): Map<Asset, TokenAmount> = coroutineScope {
        Asset.entries
            .map { asset -> async { asset to balance(owner, asset) } }
            .awaitAll()
            .toMap()
    }

    suspend fun balance(owner: EvmAddress, asset: Asset): TokenAmount = when (asset) {
        Asset.USDC -> rpc.nativeBalance(owner)
        else -> {
            val word = rpc.call(rpc.network.tokenOf(asset), Erc20.balanceOf(owner))
            if (word.size < Abi.WORD) throw ChainException("Bad balanceOf reply from ${asset.symbol}")
            TokenAmount(Abi.uint(word.copyOf(Abi.WORD)), asset.decimals)
        }
    }
}
