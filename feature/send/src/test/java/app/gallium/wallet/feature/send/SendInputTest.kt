package app.gallium.wallet.feature.send

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendInputTest {

    @Test
    fun parsesDollarsIntoNativeUsdc() {
        assertEquals(BigInteger("12500000000000000000"), parseAmount(Asset.USDC, "12.5")!!.units)
        assertEquals(BigInteger("12500000000000000000"), parseAmount(Asset.USDC, "$12.50")!!.units)
        assertEquals(BigInteger("12500000000000000000"), parseAmount(Asset.USDC, "12,5")!!.units)
        assertEquals(BigInteger("1000000000000"), parseAmount(Asset.USDC, "0.000001")!!.units)
        assertEquals(18, parseAmount(Asset.USDC, "1")!!.decimals)
    }

    @Test
    fun rejectsWhatIsntAnAmount() {
        listOf("", "$", "abc", "1.2.3", "-5", "0.0000001", "1e3", "1 000").forEach { assertNull(it, parseAmount(Asset.USDC, it)) }
    }

    @Test
    fun maxAmountTextRoundsDown() {
        val native = TokenAmount(BigInteger("31029068167721765050"), 18)
        assertEquals("31.029068", Asset.USDC.plainText(native))
        assertEquals("2", Asset.USDC.plainText(TokenAmount(BigInteger("2000000000000000000"), 18)))
        assertEquals("0", Asset.USDC.plainText(TokenAmount(BigInteger("999999999999"), 18)))
    }

    @Test
    fun parsesEurcAndUsycInTheirOwnUnits() {
        assertEquals(TokenAmount(BigInteger("12500000"), 6), parseAmount(Asset.EURC, "€12,50"))
        assertEquals(TokenAmount(BigInteger("3000000"), 6), parseAmount(Asset.USYC, "3 USYC"))
        assertNull(parseAmount(Asset.EURC, "0.0000001"))
    }

    @Test
    fun filtersContactsByNameOrAddressPrefix() {
        val anna = Contact("Anna", EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8"))
        val mom = Contact("Mom", EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25"))
        val all = listOf(anna, mom)
        assertEquals(all, filterContacts(all, " "))
        assertEquals(listOf(anna), filterContacts(all, "an"))
        assertEquals(listOf(mom), filterContacts(all, "0x58a5"))
        assertEquals(emptyList<Contact>(), filterContacts(all, "Bob"))
    }
}
