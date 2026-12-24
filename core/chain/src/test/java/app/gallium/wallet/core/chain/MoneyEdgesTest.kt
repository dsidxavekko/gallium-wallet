package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.NoteCipher
import java.math.BigInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edge values around amounts, fees and what is signed (audit findings CM-1, 2, 5, 6, 12, 16, 17). */
class MoneyEdgesTest {

    private val alice = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val owner = EvmAddress("0x9858EfFD232B4033E47d90003D41EC34EcaEda94")
    private val network = ArcNetwork.TESTNET

    // --- CM-2: USDC amounts too big for uint256 once scaled to 18 decimals ---

    @Test fun `the largest USDC amount that fits native units parses, one more doesn't`() {
        val limit = (BigInteger.ONE.shiftLeft(256) - BigInteger.ONE) / BigInteger.TEN.pow(12)
        val fits = Asset.USDC.parse(TokenAmount(limit, 6).toBigDecimal().toPlainString())
        assertNotNull(fits)
        assertEquals(limit * BigInteger.TEN.pow(12), fits!!.units)
        assertNull(Asset.USDC.parse(TokenAmount(limit + BigInteger.ONE, 6).toBigDecimal().toPlainString()))
        assertNull(Asset.USDC.parse("2" + "0".repeat(65)))
        assertNull(Asset.USDC.parse("9".repeat(67)))
        assertNotNull(Asset.USDC.parse("1" + "0".repeat(58)))
        assertNull(Asset.USDC.parse("2" + "0".repeat(59)))
        // EURC has no scaling: the 6-decimal limit is the uint256 limit.
        assertNotNull(Asset.EURC.parse("2" + "0".repeat(65)))
    }

    @Test fun `fitsNative is exact at the boundary`() {
        val limit = (BigInteger.ONE.shiftLeft(256) - BigInteger.ONE) / BigInteger.TEN.pow(12)
        assertTrue(Usdc.fitsNative(TokenAmount(limit, 6)))
        assertFalse(Usdc.fitsNative(TokenAmount(limit + BigInteger.ONE, 6)))
        assertTrue(Usdc.fitsNative(TokenAmount.zero(6)))
    }

    // --- CM-5 / CM-6: amounts finer than a millionth ---

    @Test fun `exact text names every digit`() {
        assertEquals("0.000000000001", Asset.exactText(TokenAmount(BigInteger.valueOf(1_000_000), 18)))
        assertEquals("1.000000000001", Asset.exactText(TokenAmount(BigInteger.TEN.pow(18) + BigInteger.valueOf(1_000_000), 18)))
        assertEquals("12.5", Asset.exactText(Asset.USDC.parse("12.5")!!))
        assertEquals("100", Asset.exactText(Asset.USDC.parse("100")!!))
        assertEquals("0", Asset.exactText(TokenAmount.zero(18)))
    }

    @Test fun `finer than input only below a millionth`() {
        assertFalse(Asset.isFinerThanInput(Asset.USDC.parse("1.123456")!!))
        assertTrue(Asset.isFinerThanInput(TokenAmount(BigInteger.TEN.pow(18) + BigInteger.ONE, 18)))
        assertFalse(Asset.isFinerThanInput(TokenAmount.zero(18)))
    }

    @Test fun `exact format shows dust that the plain format cuts`() {
        val dusty = TokenAmount(BigInteger.TEN.pow(18) + BigInteger.ONE, 18)
        assertEquals("$1.00", AssetFormat.amount(Asset.USDC, dusty))
        assertEquals("$1.000000000000000001", AssetFormat.exact(Asset.USDC, dusty))
        // Ordinary amounts look the same either way.
        val plain = Asset.USDC.parse("1234.5")!!
        assertEquals(AssetFormat.amount(Asset.USDC, plain), AssetFormat.exact(Asset.USDC, plain))
        assertEquals("€2.50", AssetFormat.exact(Asset.EURC, Asset.EURC.parse("2.5")!!))
        assertEquals("0.000001 USYC", AssetFormat.exact(Asset.USYC, Asset.USYC.parse("0.000001")!!))
    }

    // --- CM-1: the fee the signature allows ---

    private fun quote(to: EvmAddress, value: TokenAmount, data: ByteArray = ByteArray(0)) = TransactionQuote(
        network.chainId, owner, to, value, data, BigInteger.ZERO, BigInteger.valueOf(21_000),
        FeeSuggestion(BigInteger.valueOf(20_000_000_000), BigInteger.valueOf(5_000_000_000)),
    )

    @Test fun `the maximum fee is what the signed transaction allows`() {
        val q = quote(alice, Asset.USDC.parse("1")!!)
        assertEquals(q.transaction().maxFeePerGas * q.gasLimit, q.maxFee.units)
        assertTrue(q.maxFee > q.expectedFee)
    }

    // --- CM-12: what is signed matches the screen ---

    @Test fun `a USDC transfer matches only its own recipient and amount`() {
        val one = Asset.USDC.parse("1")!!
        val q = quote(alice, one)
        assertTrue(TransferCheck.matches(q, network, Asset.USDC, alice, one))
        assertFalse(TransferCheck.matches(q, network, Asset.USDC, owner, one))
        assertFalse(TransferCheck.matches(q, network, Asset.USDC, alice, Asset.USDC.parse("2")!!))
        assertFalse(TransferCheck.matches(q, network, Asset.EURC, alice, Asset.EURC.parse("1")!!))
        // With a note riding along it still matches; with a call in the data it doesn't.
        val withNote = quote(alice, one, NOTE_SHAPED)
        assertTrue(TransferCheck.matches(withNote, network, Asset.USDC, alice, one))
        val withCall = quote(alice, one, Erc20.approve(owner, BigInteger.ONE))
        assertFalse(TransferCheck.matches(withCall, network, Asset.USDC, alice, one))
    }

    @Test fun `a token transfer matches only Circle's contract, the recipient and the amount`() {
        val euro = Asset.EURC.parse("25")!!
        val token = network.tokenOf(Asset.EURC)
        val q = quote(token, TokenAmount.zero(18), Erc20.transfer(alice, euro.units))
        assertTrue(TransferCheck.matches(q, network, Asset.EURC, alice, euro))
        assertFalse(TransferCheck.matches(q, network, Asset.EURC, owner, euro))
        assertFalse(TransferCheck.matches(q, network, Asset.EURC, alice, Asset.EURC.parse("24")!!))
        assertFalse(TransferCheck.matches(q, network, Asset.USYC, alice, Asset.USYC.parse("25")!!))
        // The same call to a look-alike token contract is not this transfer.
        val fake = quote(alice, TokenAmount.zero(18), Erc20.transfer(alice, euro.units))
        assertFalse(TransferCheck.matches(fake, network, Asset.EURC, alice, euro))
        // A note after the arguments is fine.
        val withNote = quote(token, TokenAmount.zero(18), Erc20.transfer(alice, euro.units) + NOTE_SHAPED)
        assertTrue(TransferCheck.matches(withNote, network, Asset.EURC, alice, euro))
        // Value on top of a token transfer is not what the screen shows.
        val withValue = quote(token, Asset.USDC.parse("1")!!, Erc20.transfer(alice, euro.units))
        assertFalse(TransferCheck.matches(withValue, network, Asset.EURC, alice, euro))
    }

    // --- CM-16: note-shaped data sent to a contract is a call ---

    @Test fun `note-shaped data is a note only for a wallet`() {
        assertTrue(NoteCipher.looksLikeNote(NOTE_SHAPED))
        val zero = TokenAmount.zero(18)
        assertEquals(emptyList<TxEffect>(), CallDecoder.decode(alice, zero, NOTE_SHAPED, toIsWallet = true))
        val asCall = CallDecoder.decode(alice, zero, NOTE_SHAPED, toIsWallet = false)
        assertEquals(1, asCall.size)
        assertTrue(asCall[0] is TxEffect.CallsUnknownFunction)
    }

    @Test fun `data that only begins like a note is a call even for a wallet`() {
        val almost = NOTE_SHAPED + ByteArray(1)
        assertTrue(NoteCipher.looksLikeNote(almost))
        assertTrue(CallDecoder.decode(alice, TokenAmount.zero(18), almost, toIsWallet = true).single() is TxEffect.CallsUnknownFunction)
    }

    @Test fun `the simulator asks whether the recipient is a contract`() = runTest {
        var code = ByteArray(0)
        val rpc = object : ChainRpc by NoRpc {
            override suspend fun code(address: EvmAddress) = code
            override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?) = ByteArray(0)
        }
        val simulator = TransactionSimulator(rpc)
        val zero = TokenAmount.zero(18)
        assertEquals(emptyList<TxEffect>(), simulator.simulate(owner, alice, zero, NOTE_SHAPED).effects)
        code = byteArrayOf(0x60, 0x00)
        assertTrue(simulator.simulate(owner, alice, zero, NOTE_SHAPED).effects.single() is TxEffect.CallsUnknownFunction)
    }

    // --- CM-17: the token check is per asking wallet ---

    @Test fun `a token report is cached per holder`() = runTest {
        var probes = 0
        val rpc = object : ChainRpc by NoRpc {
            override suspend fun code(address: EvmAddress): ByteArray {
                probes++
                return ByteArray(0)
            }
        }
        val inspector = TokenInspector(network, rpc, UnavailableExplorerApi)
        val token = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
        inspector.inspect(token, holder = owner, nowMillis = 0)
        inspector.inspect(token, holder = owner, nowMillis = 1)
        assertEquals(1, probes)
        inspector.inspect(token, holder = alice, nowMillis = 2)
        assertEquals(2, probes)
    }

    private object NoRpc : ChainRpc {
        override val network = ArcNetwork.TESTNET
        override suspend fun nativeBalance(address: EvmAddress): TokenAmount = error("unused")
        override suspend fun gasPrice(): BigInteger = error("unused")
        override suspend fun estimateGas(from: EvmAddress, to: EvmAddress, value: TokenAmount, data: ByteArray): BigInteger = error("unused")
        override suspend fun call(to: EvmAddress, data: ByteArray, from: EvmAddress?, value: TokenAmount?): ByteArray = error("unused")
        override suspend fun code(address: EvmAddress): ByteArray = error("unused")
        override suspend fun storageAt(address: EvmAddress, slot: ByteArray): ByteArray = error("unused")
        override suspend fun feeSuggestion(): FeeSuggestion = error("unused")
        override suspend fun nonce(address: EvmAddress): BigInteger = error("unused")
        override suspend fun sendRawTransaction(raw: ByteArray): String = error("unused")
        override suspend fun receiptStatus(hash: String): ReceiptStatus? = error("unused")
    }

    private companion object {
        /** "GN" 0x01 and the size of a sealed note (a whole number of blocks). */
        val NOTE_SHAPED: ByteArray = byteArrayOf(0x47, 0x4e, 0x01) + ByteArray(189) { 0x11 }
    }
}
