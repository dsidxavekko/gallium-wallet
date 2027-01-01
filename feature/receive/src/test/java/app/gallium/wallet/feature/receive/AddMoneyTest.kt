package app.gallium.wallet.feature.receive

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.crypto.EvmAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class AddMoneyTest {

    private val address = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")

    /** The page reads exactly these names (site/add-money.js). */
    @Test
    fun theLinkCarriesTheAddressAfterTheHash() {
        val page = "https://dsidxavekko.github.io/gallium-wallet/add-money.html#to=0x9858EfFD232B4033E47d90003D41EC34EcaEda94"
        assertEquals(page, addMoneyUrl(ArcNetwork.MAINNET, address))
        assertEquals("$page&net=testnet", addMoneyUrl(ArcNetwork.TESTNET, address))
    }
}
