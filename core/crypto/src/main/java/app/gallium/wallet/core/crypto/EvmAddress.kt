package app.gallium.wallet.core.crypto

/** A 20-byte EVM address in its EIP-55 checksummed form, e.g. `0x9858EfFD232B4033E47d90003D41EC34EcaEda94`. */
@JvmInline
value class EvmAddress(val checksummed: String) {
    init {
        require(FORMAT.matches(checksummed)) { "Not an EVM address" }
    }

    override fun toString(): String = checksummed

    companion object {
        private val FORMAT = Regex("^0x[0-9a-fA-F]{40}$")

        /**
         * For addresses the app reads from the chain or the explorer (any letter case): returns the
         * checksummed form, so two spellings of one address compare equal. Not for user input — use [Eip55.check].
         */
        fun fromAnyCase(hex: String): EvmAddress {
            require(FORMAT.matches(hex)) { "Not an EVM address" }
            return EvmAddress(Eip55.checksum(hex.substring(2).lowercase()))
        }
    }
}
