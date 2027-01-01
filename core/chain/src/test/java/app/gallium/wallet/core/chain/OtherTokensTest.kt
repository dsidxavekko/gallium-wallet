package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherTokensTest {

    private val moon = EvmAddress("0x6b64b4BE058d33Fc37f45a92Ff7A45DA41DbF12b")
    private val fake = EvmAddress("0x4F3b8005d6b3F4994a791D971bcD153E114D20c2")

    private fun balance(
        token: EvmAddress = moon,
        name: String? = "Moon Token",
        symbol: String? = "MOON",
        decimals: Int? = 18,
        units: BigInteger = BigInteger.TEN.pow(18),
        scam: Boolean = false,
    ) = ExplorerTokenBalance(token, name, symbol, decimals, units, scam)

    @Test
    fun ordinaryTokenIsNotJunk() = assertNull(OtherTokens.junkReason(balance()))

    @Test
    fun junkReasons() {
        assertEquals(JunkReason.ImitatesCircle, OtherTokens.junkReason(balance(token = fake, name = "USD Coin", symbol = "USDC")))
        assertEquals(JunkReason.ScamName, OtherTokens.junkReason(balance(name = "Claim at usdc-gift.xyz")))
        assertEquals(JunkReason.FlaggedByExplorer, OtherTokens.junkReason(balance(scam = true)))
        assertEquals(JunkReason.NoDecimals, OtherTokens.junkReason(balance(decimals = null)))
        assertEquals(JunkReason.Dust, OtherTokens.junkReason(balance(units = BigInteger.ONE)))
    }

    @Test
    fun dustIsUnderATenThousandthOfAToken() {
        assertTrue(OtherTokens.isDust(BigInteger.valueOf(99), 6))
        assertFalse(OtherTokens.isDust(BigInteger.valueOf(100), 6)) // 0.0001
        assertFalse(OtherTokens.isDust(BigInteger.ONE, 2)) // 0.01 of a 2-decimal token is a real amount
    }

    @Test
    fun circleTokensAndEmptyBalancesAreLeftOut() {
        val eurc = balance(token = ArcNetwork.TESTNET.eurc, name = "EURC", symbol = "EURC", decimals = 6)
        val empty = balance(token = fake, units = BigInteger.ZERO)
        val list = OtherTokens.from(listOf(eurc, empty, balance(), balance()), ArcNetwork.TESTNET)
        assertEquals(listOf(moon), list.map { it.token })
        assertEquals(TokenAmount(BigInteger.TEN.pow(18), 18), list.single().amount)
    }

    @Test
    fun namesAreCleanedAndShortened() {
        val token = OtherTokens.from(listOf(balance(name = "Moon\u0000 " + "x".repeat(80), symbol = "MOONMOONMOONMOON")), ArcNetwork.TESTNET).single()
        assertEquals(40, token.name!!.length)
        assertEquals("MOONMOONMOON", token.symbol)
    }

    @Test
    fun userChoiceWinsOverAutomaticJunk() {
        val junk = OtherToken(fake, "USD Coin", "USDC", null, JunkReason.ImitatesCircle)
        val fine = OtherToken(moon, "Moon", "MOON", null, null)
        assertTrue(OtherTokens.isHidden(junk, emptySet(), emptySet()))
        assertFalse(OtherTokens.isHidden(junk, emptySet(), setOf(fake)))
        assertFalse(OtherTokens.isHidden(fine, emptySet(), emptySet()))
        assertTrue(OtherTokens.isHidden(fine, setOf(moon), emptySet()))
    }

    @Test
    fun balanceTexts() {
        fun text(units: Long, decimals: Int?) = OtherTokens.balanceText(
            OtherToken(moon, null, "MOON", decimals?.let { TokenAmount(BigInteger.valueOf(units), it) }, null),
        )
        assertEquals("1,234.5678 MOON", text(1_234_567_891, 6))
        assertEquals("2.50 MOON", text(2_500_000, 6))
        assertEquals("\u200E< 0.0001 MOON", text(99, 6))
        assertNull(text(1, null))
    }
}
