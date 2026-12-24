package app.gallium.wallet.core.crypto

import java.math.BigInteger
import java.security.SecureRandom
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Key vectors come from ethers.js (`SigningKey`): private keys 0x11…11 and 0x22…22. */
class NoteCipherTest {
    private val alice = hex("11".repeat(32))
    private val bob = hex("22".repeat(32))
    private val alicePublic = "034f355bdcb7cc0af728ef3cceb9615d90684bb5b2ca5f859ab0f0b704075871aa"
    private val bobPublic = "02466d7fcae563e5cb09a0d1870bb580344804617879a14949cf22285f1bae3f27"

    @Test
    fun publicKeysMatchEthers() {
        assertEquals(alicePublic, Secp256k1.publicKey(alice).toHex())
        assertEquals(bobPublic, Secp256k1.publicKey(bob).toHex())
    }

    @Test
    fun sharedSecretMatchesEthersAndIsSymmetric() {
        val expected = "77e0510d5042e2f5e9e59c977b81eeed590cf7d20c1c51da451a8eaa9fdc45ff"
        assertEquals(expected, Secp256k1.sharedSecret(alice, hex(bobPublic))!!.toHex())
        assertEquals(expected, Secp256k1.sharedSecret(bob, hex(alicePublic))!!.toHex())
    }

    @Test
    fun aKeyOffTheCurveIsRefused() {
        val offCurve = hex("02" + "00".repeat(31) + "05") // x = 5 has no y on secp256k1
        assertNull(Secp256k1.sharedSecret(alice, offCurve))
        assertNull(Secp256k1.sharedSecret(alice, ByteArray(33))) // not a key at all
        assertNull(Secp256k1.sharedSecret(alice, ByteArray(10)))
    }

    @Test
    fun theLongestPossibleNoteIsStillReadable() {
        val longest = "\uD83C\uDF55".repeat(NoteCipher.MAX_CHARS) // four bytes each
        val payload = NoteCipher.encrypt(longest, hex(bobPublic))
        assertEquals(640, payload.size)
        assertEquals(longest, NoteCipher.decrypt(payload, bob))
    }

    @Test
    fun anOversizedPayloadIsNotEvenLookedAt() {
        val payload = NoteCipher.encrypt("hello", hex(bobPublic))
        val huge = payload + ByteArray(5_000_000)
        assertFalse(NoteCipher.looksLikeNote(huge))
        assertNull(NoteCipher.decrypt(huge, bob))
        assertFalse(NoteCipher.looksLikeNote(payload + ByteArray(641 - payload.size)))
    }

    @Test
    fun roundTrip() {
        for (text in listOf("Pizza 🍕", "Дякую за обід!", "a", "x".repeat(140), "line one\nline two")) {
            val payload = NoteCipher.encrypt(text, hex(bobPublic))
            assertTrue(NoteCipher.looksLikeNote(payload))
            assertEquals(text, NoteCipher.decrypt(payload, bob))
        }
    }

    @Test
    fun onlyTheRecipientCanRead() {
        val payload = NoteCipher.encrypt("secret", hex(bobPublic))
        assertNull(NoteCipher.decrypt(payload, alice))
    }

    @Test
    fun theSameTextEncryptsDifferentlyEachTime() {
        val a = NoteCipher.encrypt("same", hex(bobPublic))
        val b = NoteCipher.encrypt("same", hex(bobPublic))
        assertFalse(a.contentEquals(b))
    }

    @Test
    fun lengthIsPaddedToBlocks() {
        val short = NoteCipher.encrypt("a", hex(bobPublic)).size
        val longer = NoteCipher.encrypt("a".repeat(40), hex(bobPublic)).size
        assertEquals(short, longer)
        assertEquals(short + 64, NoteCipher.encrypt("a".repeat(64), hex(bobPublic)).size)
    }

    @Test
    fun anyChangedByteMakesItUnreadable() {
        val payload = NoteCipher.encrypt("Pizza", hex(bobPublic))
        for (i in payload.indices) {
            val damaged = payload.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            assertNull("byte $i", NoteCipher.decrypt(damaged, bob))
        }
        assertNull(NoteCipher.decrypt(payload.copyOf(payload.size - 1), bob))
    }

    @Test
    fun badInputIsRefused() {
        assertFalse(NoteCipher.isAcceptable(""))
        assertFalse(NoteCipher.isAcceptable("   "))
        assertFalse(NoteCipher.isAcceptable("x".repeat(141)))
        assertTrue(NoteCipher.isAcceptable("🍕".repeat(140)))
        runCatching { NoteCipher.encrypt("", hex(bobPublic)) }.let { assertTrue(it.isFailure) }
        runCatching { NoteCipher.encrypt("hi", ByteArray(33)) }.let { assertTrue(it.isFailure) }
    }

    @Test
    fun otherDataIsNotANote() {
        assertFalse(NoteCipher.looksLikeNote(ByteArray(0)))
        assertFalse(NoteCipher.looksLikeNote(hex("a9059cbb" + "00".repeat(64))))
        assertNull(NoteCipher.decrypt(hex("a9059cbb" + "00".repeat(64)), bob))
    }

    @Test
    fun hostileDataNeverThrows() {
        val random = Random(7)
        repeat(2000) {
            val junk = random.nextBytes(random.nextInt(0, 300))
            if (junk.size > 3 && random.nextBoolean()) { junk[0] = 'G'.code.toByte(); junk[1] = 'N'.code.toByte(); junk[2] = 1 }
            assertNull(NoteCipher.decrypt(junk, bob))
        }
    }

    @Test
    fun randomKeysAgree() {
        val random = SecureRandom()
        repeat(20) {
            val key = Secp256k1.randomPrivateKey(random)
            val payload = NoteCipher.encrypt("hello", Secp256k1.publicKey(key))
            assertEquals("hello", NoteCipher.decrypt(payload, key))
        }
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    @Test
    fun aMalformedPrivateKeyReadsNothingInsteadOfThrowing() {
        val payload = NoteCipher.encrypt("hello", Secp256k1.publicKey(bob))
        assertNull(NoteCipher.decrypt(payload, bob.copyOf(31)))
        assertNull(NoteCipher.decrypt(payload, ByteArray(32)))
        assertNull(NoteCipher.decrypt(payload, ByteArray(32) { 0xff.toByte() }))
    }
}

/** Signed transactions produced by ethers.js for the key 0x11…11 (address 0x19E7…Ff2A). */
class SenderKeyTest {
    private val alice = EvmAddress("0x19E7E376E7C213B7E7e7e46cc70A5dD086DAff2A")
    private val alicePublic = "034f355bdcb7cc0af728ef3cceb9615d90684bb5b2ca5f859ab0f0b704075871aa"
    private val to = hex("1563915e194D8CfBA1943570603F7606A3115508".lowercase())

    private val dynamicFee = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(7),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = to, value = BigInteger("500000000000000000"), data = hex("474e01deadbeef"),
        hasAccessList = false, v = BigInteger.ZERO,
        r = BigInteger("dbee9f91dca70d20e0087560e0dd49210736817814348915d69a331f512ccc51", 16),
        s = BigInteger("342391ed57bdc585ecd7c25a457416181b39cd76198e630ee0c570325854ba56", 16),
    )

    private val legacy = SignedTransactionFields(
        type = 0, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(3),
        maxPriorityFeePerGas = null, maxFeePerGas = null, gasPrice = BigInteger.valueOf(20_000_000_000),
        gasLimit = BigInteger.valueOf(25000), to = to, value = BigInteger.valueOf(1000), data = ByteArray(0),
        hasAccessList = false, v = BigInteger.valueOf(5042002L * 2 + 35),
        r = BigInteger("d25e893f58acea7b9762d4317853cb0fe6674c6eb9eef11d2ce30cf41f1e2a77", 16),
        s = BigInteger("54bca1a197daa217ac7ebcb3350ae0132c63ac376e176d36f6fabf265dd46efc", 16),
    )

    @Test
    fun recoversTheKeyFromAnEip1559Transaction() = assertEquals(alicePublic, SenderKey.recover(dynamicFee, alice)!!.toHex())

    @Test
    fun recoversTheKeyFromAnEip155LegacyTransaction() = assertEquals(alicePublic, SenderKey.recover(legacy, alice)!!.toHex())

    /** A transfer of 1000 units signed by the same key; made with ethers 6.13.4, like the other three below. */
    private fun preEip155(nonce: Long, v: Long, r: String, s: String) = SignedTransactionFields(
        type = 0, chainId = BigInteger.ZERO, nonce = BigInteger.valueOf(nonce),
        maxPriorityFeePerGas = null, maxFeePerGas = null, gasPrice = BigInteger.valueOf(20_000_000_000),
        gasLimit = BigInteger.valueOf(25000), to = to, value = BigInteger.valueOf(1000), data = ByteArray(0),
        hasAccessList = false, v = BigInteger.valueOf(v), r = BigInteger(r, 16), s = BigInteger(s, 16),
    )

    private fun dynamicFeeWithParityOne(nonce: Long, r: String, s: String) = SignedTransactionFields(
        type = 2, chainId = BigInteger.valueOf(5042002), nonce = BigInteger.valueOf(nonce),
        maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000), maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasPrice = null,
        gasLimit = BigInteger.valueOf(25000), to = to, value = BigInteger.valueOf(1000), data = ByteArray(0),
        hasAccessList = false, v = BigInteger.ONE, r = BigInteger(r, 16), s = BigInteger(s, 16),
    )

    @Test
    fun recoversTheKeyWithBothValuesOfVFromBeforeEip155() {
        val v27 = preEip155(1, 27, "a181018fb5c856dc147f0417a2ee33bcffbaf3d53eae874521f405f31193766e", "4017c986c24ff788526dd2edd9b398856003f56aa730270b849eb4a179c9fdd9")
        val v28 = preEip155(0, 28, "f8a97863ce10239fa9e5016e1016348d54042c3a9dc8b345ef52e92e0d192ce8", "00b41d60c4f35810e5c6676e366f7e5f9a5d908a3c673977f94e65f65bd0f2bc")
        assertEquals(alicePublic, SenderKey.recover(v27, alice)!!.toHex())
        assertEquals(alicePublic, SenderKey.recover(v28, alice)!!.toHex())
    }

    @Test
    fun recoversTheKeyWithOddParity() {
        val tx = dynamicFeeWithParityOne(1, "2440a853feb9be80ccedaff735e9f5df48fd6e286d741825474d4d209e7ebb6d", "68a98f82adf674f26eed76c94c974acf7e8be5ad35cd627d80e87ebe7ec9c525")
        assertEquals(alicePublic, SenderKey.recover(tx, alice)!!.toHex())
    }

    @Test
    fun recoversTheKeyWhenRStartsWithAZeroByte() {
        val tx = dynamicFeeWithParityOne(168, "00b8060f92e08adb427748c373f2da0f4addb09b224edd31be7a25405ba59f17", "2bfa29119acdc57ce8c0b9eafdc511f75e2b333a1fad24143023fa4d8b46aff8")
        assertEquals(alicePublic, SenderKey.recover(tx, alice)!!.toHex())
    }

    @Test
    fun aKeyThatDoesNotBelongToTheAddressIsRefused() {
        val someoneElse = EvmAddress("0x0000000000000000000000000000000000000001".let { EvmAddress.fromAnyCase(it).checksummed })
        assertNull(SenderKey.recover(dynamicFee, someoneElse))
    }

    @Test
    fun aChangedFieldGivesADifferentSignerSoItIsRefused() {
        val tampered = SignedTransactionFields(
            dynamicFee.type, dynamicFee.chainId, dynamicFee.nonce.add(BigInteger.ONE), dynamicFee.maxPriorityFeePerGas, dynamicFee.maxFeePerGas,
            null, dynamicFee.gasLimit, dynamicFee.to, dynamicFee.value, dynamicFee.data, false, dynamicFee.v, dynamicFee.r, dynamicFee.s,
        )
        assertNull(SenderKey.recover(tampered, alice))
    }

    @Test
    fun unsupportedShapesGiveNothing() {
        val withAccessList = SignedTransactionFields(2, dynamicFee.chainId, dynamicFee.nonce, dynamicFee.maxPriorityFeePerGas, dynamicFee.maxFeePerGas, null, dynamicFee.gasLimit, dynamicFee.to, dynamicFee.value, dynamicFee.data, true, dynamicFee.v, dynamicFee.r, dynamicFee.s)
        assertNull(SenderKey.recover(withAccessList, alice))
        val wrongChain = SignedTransactionFields(0, BigInteger.ONE, legacy.nonce, null, null, legacy.gasPrice, legacy.gasLimit, legacy.to, legacy.value, legacy.data, false, legacy.v, legacy.r, legacy.s)
        assertNull(SenderKey.recover(wrongChain, alice))
        val zeroR = SignedTransactionFields(2, dynamicFee.chainId, dynamicFee.nonce, dynamicFee.maxPriorityFeePerGas, dynamicFee.maxFeePerGas, null, dynamicFee.gasLimit, dynamicFee.to, dynamicFee.value, dynamicFee.data, false, dynamicFee.v, BigInteger.ZERO, dynamicFee.s)
        assertNull(SenderKey.recover(zeroR, alice))
        assertNotNull(SenderKey.recover(dynamicFee, alice))
    }

    @Test
    fun rlpMatchesKnownEncodings() {
        assertEquals("80", Rlp.uint(BigInteger.ZERO).toHex())
        assertEquals("7f", Rlp.uint(BigInteger.valueOf(127)).toHex())
        assertEquals("8180", Rlp.uint(BigInteger.valueOf(128)).toHex())
        assertEquals("820400", Rlp.uint(BigInteger.valueOf(1024)).toHex())
        assertEquals("c0", Rlp.list(emptyList()).toHex())
        assertEquals("c883636174836466 67".replace(" ", ""), Rlp.list(listOf(Rlp.bytes("cat".toByteArray()), Rlp.bytes("dfg".toByteArray()))).toHex().let { "c8" + it.substring(2) })
        assertEquals("b838" + "61".repeat(56), Rlp.bytes(ByteArray(56) { 0x61 }).toHex())
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
