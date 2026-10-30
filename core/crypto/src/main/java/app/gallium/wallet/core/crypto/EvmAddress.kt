package app.gallium.wallet.core.crypto

/** A 20-byte EVM address in its EIP-55 checksummed form, e.g. `0x9858EfFD232B4033E47d90003D41EC34EcaEda94`. */
@JvmInline
value class EvmAddress(val checksummed: String) {
    init {
        require(FORMAT.matches(checksummed)) { "Not an EVM address" }
    }

    override fun toString(): String = checksummed

    private companion object {
        val FORMAT = Regex("^0x[0-9a-fA-F]{40}$")
    }
}
