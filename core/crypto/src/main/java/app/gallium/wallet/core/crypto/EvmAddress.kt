package app.gallium.wallet.core.crypto

/**
 * A 20-byte EVM address in its EIP-55 checksummed form, e.g. `0x9858EfFD232B4033E47d90003D41EC34EcaEda94`.
 *
 * Outside this module the only ways in are `EvmAddress("0x…")`, which accepts exactly the checksummed spelling and
 * throws for anything else (so a typo or a tampered file can't become an address), and [fromAnyCase] for addresses the
 * app reads from the chain or the explorer. The unchecked constructor is internal: callers here have just computed
 * the checksum themselves.
 */
@JvmInline
value class EvmAddress internal constructor(val checksummed: String) {
    init {
        require(FORMAT.matches(checksummed)) { "Not an EVM address" }
    }

    override fun toString(): String = checksummed

    companion object {
        private val FORMAT = Regex("^0x[0-9a-fA-F]{40}$")

        /** [checksummed] must be `0x` + 40 hex digits spelled exactly as EIP-55 says; otherwise throws. */
        operator fun invoke(checksummed: String): EvmAddress {
            require(FORMAT.matches(checksummed)) { "Not an EVM address" }
            require(Eip55.checksum(checksummed.substring(2).lowercase()) == checksummed) { "Not a checksummed EVM address" }
            return EvmAddress(checksummed)
        }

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
