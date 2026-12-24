package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.Fiat
import app.gallium.wallet.core.crypto.EvmAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class WidgetBalanceTest {

    private fun holding(usdc: String = "0", eurc: String = "0", usyc: String = "0") = mapOf(
        Asset.USDC to Asset.USDC.parse(usdc)!!,
        Asset.EURC to Asset.EURC.parse(eurc)!!,
        Asset.USYC to Asset.USYC.parse(usyc)!!,
    )

    private val rate = BigDecimal("1.10")

    @Test
    fun onlyTheRealWalletsAddressReachesTheWidget() {
        val active = ActiveProfile()
        val address = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
        assertEquals(address, WidgetBalance.realOwner(active) { address })

        // The decoy is opened while the address is being read: the answer is the decoy's.
        assertNull(WidgetBalance.realOwner(active) { address.also { active.set(WalletProfile.DECOY) } })
        assertNull(WidgetBalance.realOwner(active) { address })
    }

    @Test
    fun dollarsOnlyNeedNoRate() {
        assertEquals("$1,234.56", WidgetBalance.text(holding(usdc = "1234.567"), null, Fiat.USD))
        assertEquals("$0.00", WidgetBalance.text(holding(), null, Fiat.USD))
    }

    @Test
    fun eurosAreAddedAtTheRate() {
        assertEquals("$210.00", WidgetBalance.text(holding(usdc = "100", eurc = "100"), rate, Fiat.USD))
        // 110 dollars are 100 euros.
        assertEquals("€200.00", WidgetBalance.text(holding(usdc = "110", eurc = "100"), rate, Fiat.EUR))
    }

    @Test
    fun theTotalIsRoundedDown() {
        assertEquals("$0.99", WidgetBalance.text(holding(usdc = "0.999999"), null, Fiat.USD))
    }

    @Test
    fun withoutARateOnlyTheCertainPartIsShown() {
        // Never a guess: the dollars alone, not dollars plus unpriced euros.
        assertEquals("$100.00", WidgetBalance.text(holding(usdc = "100", eurc = "50"), null, Fiat.USD))
        // In euros: the euros that are held…
        assertEquals("€50.00", WidgetBalance.text(holding(usdc = "100", eurc = "50"), null, Fiat.EUR))
        // …or, with no euros at all, the dollars in dollars.
        assertEquals("$100.00", WidgetBalance.text(holding(usdc = "100"), null, Fiat.EUR))
    }

    @Test
    fun usycIsNeverCounted() {
        assertEquals("$100.00", WidgetBalance.text(holding(usdc = "100", usyc = "500"), rate, Fiat.USD))
    }

    @Test
    fun inAnotherCurrencyTheTotalIsConverted() {
        assertEquals("2,230.00 Kč", WidgetBalance.text(holding(usdc = "100"), null, Fiat.CZK, BigDecimal("22.30")))
    }

    @Test
    fun inAnotherCurrencyWithoutARateTheDollarsAreShown() {
        assertEquals("$100.00", WidgetBalance.text(holding(usdc = "100"), null, Fiat.CZK, null))
        // Euros held but no euro rate: still the certain dollars, not a guess.
        assertEquals("$100.00", WidgetBalance.text(holding(usdc = "100", eurc = "50"), null, Fiat.CZK, BigDecimal("22.30")))
    }
}
