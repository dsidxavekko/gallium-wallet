package app.gallium.wallet.feature.receive

import app.gallium.wallet.core.crypto.EvmAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class AddressFormatTest {

    @Test
    fun groupsInFoursKeepingCase() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        assertEquals("0x9858 EfFD 232B 4033 E47d 9000 3D41 EC34 EcaE da94", address.grouped())
    }

    @Test
    fun groupedTextHasAllCharactersOfTheAddress() {
        val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
        assertEquals(address.checksummed, address.grouped().replace(" ", ""))
    }
}
