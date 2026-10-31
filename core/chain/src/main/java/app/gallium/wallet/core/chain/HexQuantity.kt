package app.gallium.wallet.core.chain

import java.math.BigInteger

/** JSON-RPC quantities: "0x" + hex digits, e.g. "0x4cef52". */
object HexQuantity {
    private val FORMAT = Regex("^0x[0-9a-fA-F]{1,64}$")

    fun parse(text: String): BigInteger {
        require(FORMAT.matches(text)) { "Not a hex quantity" }
        return BigInteger(text.substring(2), 16)
    }

    fun format(value: BigInteger): String {
        require(value.signum() >= 0) { "Quantity can't be negative" }
        return "0x" + value.toString(16)
    }
}
