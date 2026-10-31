package app.gallium.wallet.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Test

/** Vectors from the EIP-55 specification, cross-checked with ethers.js `getAddress`. */
class Eip55Test {

    private val specVectors = listOf(
        "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
        "0xfB6916095ca1df60bB79Ce92cE3Ea74c37c5d359",
        "0xdbF03B407c01E7cD3CBea99509d93f8DDDC8C6FB",
        "0xD1220A0cf47c7B9Be7A2E6BA89F429762e7b9aDb",
        "0x52908400098527886E0F7030069857D2E4169EE7",
        "0x000000000000000000000000000000000000dEaD",
    )

    @Test
    fun correctChecksumIsVerified() {
        // Some vectors have no letters to check (or are all-uppercase), so they count as unverified.
        assertEquals(
            Eip55.Result.Valid(EvmAddress(specVectors[0]), checksumVerified = true),
            Eip55.check(specVectors[0]),
        )
        assertEquals(
            Eip55.Result.Valid(EvmAddress(specVectors[5]), checksumVerified = true),
            Eip55.check(specVectors[5]),
        )
    }

    @Test
    fun lowercaseInputIsAcceptedAndChecksummed() {
        specVectors.forEach { expected ->
            assertEquals(
                Eip55.Result.Valid(EvmAddress(expected), checksumVerified = false),
                Eip55.check(expected.lowercase()),
            )
        }
    }

    @Test
    fun uppercaseInputIsAcceptedAndChecksummed() {
        val upper = "0x" + specVectors[1].substring(2).uppercase()
        assertEquals(Eip55.Result.Valid(EvmAddress(specVectors[1]), checksumVerified = false), Eip55.check(upper))
    }

    @Test
    fun oneFlippedLetterIsABadChecksum() {
        // "…Ef1BeAed" → "…Ef1BeAeD"
        assertEquals(Eip55.Result.BadChecksum, Eip55.check("0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAeD"))
        assertEquals(Eip55.Result.BadChecksum, Eip55.check("0xfB6916095ca1df60bb79Ce92cE3Ea74c37c5d359"))
    }

    @Test
    fun surroundingSpacesAreIgnored() {
        assertEquals(
            Eip55.Result.Valid(EvmAddress(specVectors[2]), checksumVerified = true),
            Eip55.check("  ${specVectors[2]}\n"),
        )
    }

    @Test
    fun badFormats() {
        listOf(
            "",
            "0x",
            "5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
            "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAe",
            "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAedd",
            "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAeg",
            "0X5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed",
            "vitalik.eth",
        ).forEach { assertEquals(it, Eip55.Result.BadFormat, Eip55.check(it)) }
    }

    @Test
    fun fromAnyCaseNormalizes() {
        assertEquals(EvmAddress(specVectors[3]), EvmAddress.fromAnyCase(specVectors[3].lowercase()))
        assertEquals(EvmAddress(specVectors[3]), EvmAddress.fromAnyCase(specVectors[3]))
    }
}
