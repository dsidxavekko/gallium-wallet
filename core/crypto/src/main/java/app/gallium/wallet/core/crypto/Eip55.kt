package app.gallium.wallet.core.crypto

import wallet.core.jni.Hash

/** Checks addresses that people type, paste or scan (EIP-55 mixed-case checksum). */
object Eip55 {

    sealed interface Result {
        /**
         * A usable address. [checksumVerified] is false for all-lowercase or all-uppercase input:
         * those carry no checksum (exchanges often print them so), so a typo there can't be detected.
         */
        data class Valid(val address: EvmAddress, val checksumVerified: Boolean) : Result

        /** Not 0x + 40 hex digits. */
        data object BadFormat : Result

        /** Mixed case that doesn't match the checksum: almost certainly a typo. Sending must be blocked. */
        data object BadChecksum : Result
    }

    private val FORMAT = Regex("^0x[0-9a-fA-F]{40}$")

    fun check(input: String): Result {
        val text = input.trim()
        if (!FORMAT.matches(text)) return Result.BadFormat
        val hex = text.substring(2)
        val checksummed = checksum(hex.lowercase())
        val mixedCase = hex.any { it.isUpperCase() } && hex.any { it.isLowerCase() }
        return when {
            !mixedCase -> Result.Valid(EvmAddress(checksummed), checksumVerified = false)
            checksummed == text -> Result.Valid(EvmAddress(checksummed), checksumVerified = true)
            else -> Result.BadChecksum
        }
    }

    /** "0x" + [lowerHex] with letters uppercased where the keccak256 of the lowercase hex has a nibble ≥ 8. */
    private fun checksum(lowerHex: String): String {
        NativeLibrary.ensureLoaded()
        val hash = Hash.keccak256(lowerHex.encodeToByteArray())
        val out = StringBuilder("0x")
        lowerHex.forEachIndexed { i, c ->
            val byte = hash[i / 2].toInt() and 0xFF
            val nibble = if (i % 2 == 0) byte shr 4 else byte and 0x0F
            out.append(if (c in 'a'..'f' && nibble >= 8) c.uppercaseChar() else c)
        }
        return out.toString()
    }
}
