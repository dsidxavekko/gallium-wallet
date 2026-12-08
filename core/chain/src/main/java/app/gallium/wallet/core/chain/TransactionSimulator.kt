package app.gallium.wallet.core.chain

import app.gallium.wallet.core.chain.swap.SwapCalls
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import java.math.BigInteger
import javax.inject.Inject

/** One thing a transaction will do, in terms a person cares about. */
sealed interface TxEffect {
    /** Native USDC leaves the wallet. */
    data class SendsUsdc(val amount: TokenAmount, val to: EvmAddress) : TxEffect

    /** An ERC-20 `transfer` from this wallet. [amount] is in raw token units. */
    data class SendsToken(val token: EvmAddress, val to: EvmAddress, val amount: BigInteger) : TxEffect

    /** `transferFrom`: moves tokens out of [from] (possibly this wallet) using a permission. */
    data class MovesTokenFrom(val token: EvmAddress, val from: EvmAddress, val to: EvmAddress, val amount: BigInteger) : TxEffect

    /** Gives [spender] the right to take up to [amount] of the token (approve, increaseAllowance, permit). */
    data class GrantsAllowance(val token: EvmAddress, val spender: EvmAddress, val amount: BigInteger) : TxEffect {
        val unlimited: Boolean get() = Erc20.isUnlimited(amount)
    }

    /** `approve(spender, 0)`: removes a permission. */
    data class RevokesAllowance(val token: EvmAddress, val spender: EvmAddress) : TxEffect

    /** `setApprovalForAll`: [operator] gets (or loses) control over every item of an NFT collection. */
    data class GrantsAllItems(val contract: EvmAddress, val operator: EvmAddress, val approved: Boolean) : TxEffect

    /** A contract call the wallet can't explain. */
    data class CallsUnknownFunction(val contract: EvmAddress, val selector: String) : TxEffect
}

/** What a dry run against the latest block said. */
sealed interface DryRun {
    data object Succeeds : DryRun

    /** The transaction would fail; [reason] is the contract's own message, if it gave one. */
    data class Fails(val reason: String?) : DryRun

    /** Couldn't ask the network; the effects are still decoded. */
    data object Unchecked : DryRun
}

data class Simulation(val effects: List<TxEffect>, val dryRun: DryRun)

/** Reads call data into [TxEffect]s. Pure: no network. */
object CallDecoder {

    /**
     * [toIsWallet]: [to] is known to have no code. Only then can note-shaped data be a payment note: sent to a contract
     * the same bytes are a call, and its selector is decoded (or shown as unknown) like any other.
     */
    fun decode(to: EvmAddress, value: TokenAmount, data: ByteArray, toIsWallet: Boolean = true): List<TxEffect> {
        val effects = ArrayList<TxEffect>()
        if (!value.isZero) effects += TxEffect.SendsUsdc(value, to)
        // A payment note rides in the data of a plain transfer to a wallet; it is not a call to anything.
        if (toIsWallet && NoteCipher.looksLikeNote(data)) return effects
        val selector = Abi.selector(data) ?: return effects
        val effect = runCatching { decodeCall(to, selector, data) }.getOrNull()
        effects += effect ?: TxEffect.CallsUnknownFunction(to, selector)
        return effects
    }

    private fun decodeCall(to: EvmAddress, selector: String, data: ByteArray): TxEffect? {
        fun address(i: Int) = Abi.address(Abi.argument(data, i))
        fun uint(i: Int) = Abi.uint(Abi.argument(data, i))
        return when (selector) {
            Erc20.TRANSFER -> TxEffect.SendsToken(to, address(0), uint(1))
            Erc20.TRANSFER_FROM -> TxEffect.MovesTokenFrom(to, address(0), address(1), uint(2))
            Erc20.APPROVE -> {
                val amount = uint(1)
                if (amount.signum() == 0) TxEffect.RevokesAllowance(to, address(0)) else TxEffect.GrantsAllowance(to, address(0), amount)
            }
            Erc20.INCREASE_ALLOWANCE -> TxEffect.GrantsAllowance(to, address(0), uint(1))
            // permit(owner, spender, value, deadline, v, r, s)
            Erc20.PERMIT -> TxEffect.GrantsAllowance(to, address(1), uint(2))
            // Permit2.approve(token, spender, amount, expiration): the same "spender may pull this much" as an ERC-20 approve.
            SwapCalls.PERMIT2_APPROVE -> {
                val amount = uint(2)
                if (amount.signum() == 0) TxEffect.RevokesAllowance(address(0), address(1)) else TxEffect.GrantsAllowance(address(0), address(1), amount)
            }
            Erc20.SET_APPROVAL_FOR_ALL -> TxEffect.GrantsAllItems(to, address(0), uint(1).signum() != 0)
            else -> null
        }
    }
}

/**
 * "Simulation" before signing. Arc's RPC has no tracing (`eth_simulateV1` / `debug_traceCall` are not
 * supported), so this decodes what the call asks for and dry-runs it with `eth_call` to see if it would fail.
 */
class TransactionSimulator @Inject constructor(private val rpc: ChainRpc) {

    suspend fun simulate(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): Simulation {
        // Note-shaped data is a note only when it goes to a wallet; if that can't be checked, it is read as a call.
        val toIsWallet = NoteCipher.looksLikeNote(data) && try {
            rpc.code(to).isEmpty()
        } catch (_: ChainException) {
            false
        }
        val effects = CallDecoder.decode(to, value, data, toIsWallet)
        val dryRun = try {
            rpc.call(to, data, from = from, value = value)
            DryRun.Succeeds
        } catch (e: ChainException) {
            if (e.rejectedByNode) DryRun.Fails(e.revertData?.let(Abi::revertReason)?.let { ForeignText.clean(it, ForeignText.MESSAGE_LENGTH) }) else DryRun.Unchecked
        }
        return Simulation(effects, dryRun)
    }
}
