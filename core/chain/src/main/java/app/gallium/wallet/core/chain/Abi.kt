package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger

/**
 * The small part of the Solidity ABI the wallet needs: static calls with address/uint arguments,
 * and decoding of uint, address and string results. Every function here is covered by ethers.js vectors.
 */
object Abi {
    const val WORD = 32
    val MAX_UINT256: BigInteger = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE

    fun call(selector: String, vararg words: ByteArray): ByteArray {
        val head = Hex.decode(selector)
        require(head.size == 4) { "Selector must be 4 bytes" }
        return words.fold(head) { acc, word -> acc + word }
    }

    fun word(address: EvmAddress): ByteArray = ByteArray(12) + Hex.decode(address.checksummed.lowercase())

    fun word(value: BigInteger): ByteArray {
        require(value.signum() >= 0 && value.bitLength() <= 256) { "Not a uint256" }
        val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(WORD - bytes.size) + bytes
    }

    fun word(flag: Boolean): ByteArray = word(if (flag) BigInteger.ONE else BigInteger.ZERO)

    /** Selector of [data] as "0x12345678", or null when the call has no data (a plain transfer). */
    fun selector(data: ByteArray): String? = if (data.size >= 4) Hex.encode(data.copyOfRange(0, 4)) else null

    /** The [index]-th 32-byte argument after the selector. */
    fun argument(data: ByteArray, index: Int): ByteArray {
        val start = 4 + index * WORD
        require(data.size >= start + WORD) { "Call data too short" }
        return data.copyOfRange(start, start + WORD)
    }

    fun uint(word: ByteArray): BigInteger {
        require(word.size == WORD) { "Not a 32-byte word" }
        return BigInteger(1, word)
    }

    fun address(word: ByteArray): EvmAddress {
        require(word.size == WORD && word.take(12).all { it == 0.toByte() }) { "Not an address word" }
        return EvmAddress.fromAnyCase(Hex.encode(word.copyOfRange(12, WORD)))
    }

    /**
     * A `string` return value; also accepts the old `bytes32` form some tokens use for their symbol.
     * The data comes from contracts nobody vets, so offsets and lengths are checked against the data
     * before they are used: a hostile value gives null, never a crash or text from the wrong place.
     */
    fun string(result: ByteArray): String? {
        if (result.size == WORD) return result.takeWhile { it != 0.toByte() }.toByteArray().decodeToString().ifBlank { null }
        if (result.size < 2 * WORD) return null
        val offset = smallInt(result.copyOfRange(0, WORD), max = result.size - WORD) ?: return null
        val length = smallInt(result.copyOfRange(offset, offset + WORD), max = result.size - offset - WORD) ?: return null
        return result.copyOfRange(offset + WORD, offset + WORD + length).decodeToString()
    }

    /** The word as an Int in 0..[max], or null if it is larger (a plain `toInt()` would silently cut off the high bits). */
    private fun smallInt(word: ByteArray, max: Int): Int? = uint(word).takeIf { it <= BigInteger.valueOf(max.toLong()) }?.toInt()

    /** Revert reason from `Error(string)` data, or null for other errors. */
    fun revertReason(data: ByteArray): String? {
        if (selector(data) != ERROR_SELECTOR) return null
        return string(data.copyOfRange(4, data.size))
    }

    private const val ERROR_SELECTOR = "0x08c379a0"
}

/** ERC-20 calls the wallet makes. */
object Erc20 {
    const val TRANSFER = "0xa9059cbb"
    const val APPROVE = "0x095ea7b3"
    const val ALLOWANCE = "0xdd62ed3e"
    const val INCREASE_ALLOWANCE = "0x39509351"
    const val TRANSFER_FROM = "0x23b872dd"
    const val PERMIT = "0xd505accf"
    const val SYMBOL = "0x95d89b41"
    const val DECIMALS = "0x313ce567"
    const val BALANCE_OF = "0x70a08231"

    /** ERC-721/1155 "operator for all my items". */
    const val SET_APPROVAL_FOR_ALL = "0xa22cb465"

    /** keccak256("Approval(address,address,uint256)") — the event behind approve() and permit(). */
    const val APPROVAL_TOPIC = "0x8c5be1e5ebec7d5bd14f71427d1e84f3dd0314c0f7b2291e5b200ac8c7c3b925"

    fun approve(spender: EvmAddress, amount: BigInteger) = Abi.call(APPROVE, Abi.word(spender), Abi.word(amount))

    fun allowance(owner: EvmAddress, spender: EvmAddress) = Abi.call(ALLOWANCE, Abi.word(owner), Abi.word(spender))

    fun transfer(to: EvmAddress, amount: BigInteger) = Abi.call(TRANSFER, Abi.word(to), Abi.word(amount))

    fun balanceOf(owner: EvmAddress) = Abi.call(BALANCE_OF, Abi.word(owner))

    /** Approvals this large are "unlimited" in practice (many dApps use MAX_UINT256 or 2^255+). */
    fun isUnlimited(amount: BigInteger): Boolean = amount.bitLength() >= 255
}
