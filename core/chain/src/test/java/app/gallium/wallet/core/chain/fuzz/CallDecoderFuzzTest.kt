package app.gallium.wallet.core.chain.fuzz

import app.gallium.wallet.core.chain.Abi
import app.gallium.wallet.core.chain.Bytecode
import app.gallium.wallet.core.chain.CallDecoder
import app.gallium.wallet.core.chain.Erc20
import app.gallium.wallet.core.chain.Hex
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.TxEffect
import app.gallium.wallet.core.chain.Usdc
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.fuzz.Fuzz
import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The simulation card tells a person what a transaction will do before they sign. It reads call data that
 * a website or a scammer wrote, so it must never crash, and never show a different recipient than the data holds.
 */
class CallDecoderFuzzTest {

    private fun address(random: Random) = EvmAddress.fromAnyCase(Hex.encode(random.nextBytes(20)))

    private val knownSelectors = listOf(
        Erc20.TRANSFER,
        Erc20.TRANSFER_FROM,
        Erc20.APPROVE,
        Erc20.INCREASE_ALLOWANCE,
        Erc20.PERMIT,
        Erc20.SET_APPROVAL_FOR_ALL,
        app.gallium.wallet.core.chain.swap.SwapCalls.PERMIT2_APPROVE,
    )

    private fun hostileCallData(random: Random): ByteArray = when (random.nextInt(4)) {
        0 -> Fuzz.bytes(random, 300)
        1 -> Hex.decode(Fuzz.pick(random, knownSelectors)) + Fuzz.bytes(random, 250)
        2 -> Hex.decode(Fuzz.pick(random, knownSelectors)) + (0..random.nextInt(6)).map { Fuzz.word(Fuzz.uint256(random)) }.reduce(ByteArray::plus)
        else -> Hex.decode(Fuzz.pick(random, knownSelectors)) + Fuzz.bytes(random, 3 * 32)
    }

    @Test
    fun anyCallDataIsDecodedWithoutCrashing() = Fuzz.run("call-decoder") { random ->
        val value = TokenAmount(if (random.nextBoolean()) BigInteger.ZERO else Fuzz.uint256(random), Usdc.NATIVE_DECIMALS)
        val data = hostileCallData(random)
        val effects = CallDecoder.decode(address(random), value, data)
        // Something is always said about a call that has data or value: nothing slips through silently.
        if (data.size >= 4 || !value.isZero) assertTrue(effects.isNotEmpty())
        assertEquals(!value.isZero, effects.any { it is TxEffect.SendsUsdc })
    }

    @Test
    fun wellFormedCallsShowExactlyWhatWasEncoded() = Fuzz.run("call-decoder-roundtrip") { random ->
        val token = address(random)
        val recipient = address(random)
        val amount = Fuzz.uint256(random)
        val zeroValue = TokenAmount.zero(Usdc.NATIVE_DECIMALS)
        assertEquals(
            listOf<TxEffect>(TxEffect.SendsToken(token, recipient, amount)),
            CallDecoder.decode(token, zeroValue, Erc20.transfer(recipient, amount)),
        )
        val approve = CallDecoder.decode(token, zeroValue, Erc20.approve(recipient, amount)).single()
        if (amount.signum() == 0) {
            assertEquals(TxEffect.RevokesAllowance(token, recipient), approve)
        } else {
            assertEquals(TxEffect.GrantsAllowance(token, recipient, amount), approve)
        }
    }

    @Test
    fun anAddressWordWithDirtyHighBytesIsNeverReadAsAnAddress() = Fuzz.run("call-decoder-dirty-address") { random ->
        val token = address(random)
        val word = Abi.word(address(random)).also { it[random.nextInt(12)] = (1 + random.nextInt(255)).toByte() }
        val data = Hex.decode(Erc20.TRANSFER) + word + Fuzz.word(Fuzz.uint256(random))
        val effect = CallDecoder.decode(token, TokenAmount.zero(Usdc.NATIVE_DECIMALS), data).single()
        // Cutting the word down to 20 bytes would show a recipient the call doesn't contain.
        assertTrue("was $effect", effect is TxEffect.CallsUnknownFunction)
    }

    @Test
    fun bytecodeScanFindsRealSelectorsAndNothingInsidePushData() = Fuzz.run("bytecode-selectors") { random ->
        val code = java.io.ByteArrayOutputStream()
        val expected = HashSet<String>()
        repeat(random.nextInt(40)) {
            when (random.nextInt(4)) {
                0 -> {
                    val selector = random.nextBytes(4)
                    code.write(0x63)
                    code.write(selector)
                    expected += Hex.encode(selector)
                }
                // Data of PUSH1..PUSH32 (except PUSH4 above) may contain 0x63 bytes: those are not opcodes.
                1 -> {
                    val size = Fuzz.pick(random, (1..32).filter { it != 4 })
                    code.write(0x5f + size)
                    code.write(ByteArray(size) { if (random.nextBoolean()) 0x63 else random.nextInt(256).toByte() })
                }
                else -> code.write(Fuzz.pick(random, (0x00..0x5f) + (0x80..0xff)))
            }
        }
        // A PUSH4 cut off by the end of the code pushes nothing.
        if (random.nextBoolean()) {
            code.write(0x63)
            code.write(random.nextBytes(random.nextInt(4)))
        }
        assertEquals(expected, Bytecode.pushedSelectors(code.toByteArray()))
    }

    @Test
    fun bytecodeScanSurvivesAnyBytes() = Fuzz.run("bytecode-random") { random ->
        val found = Bytecode.pushedSelectors(Fuzz.bytes(random, 600))
        assertTrue(found.all { it.length == 10 && it.startsWith("0x") })
    }
}
