package app.gallium.wallet.core.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.math.BigInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import wallet.core.jni.CoinType
import wallet.core.jni.HDWallet

/**
 * The note key is the signing key: a note written to the public key found in a transaction must open with the wallet's
 * phrase, and Trust Wallet Core's own signature must recover to the key BouncyCastle uses.
 */
@RunWith(AndroidJUnit4::class)
class NoteDeviceTest {
    private val phrase = SeedPhrase.parse("test test test test test test test test test test test junk")!!
    private val other = SeedPhrase.parse("legal winner thank year wave sausage worth useful legal winner thank yellow")!!
    private val reader = TrustWalletCoreNoteReader()

    private fun publicKeyOf(p: SeedPhrase): ByteArray {
        NativeLibrary.ensureLoaded()
        return HDWallet(p.reveal(), "").getKeyForCoin(CoinType.ETHEREUM).getPublicKeySecp256k1(true).data()
    }

    @Test
    fun bouncyCastleAndWalletCoreAgreeOnThePublicKey() {
        NativeLibrary.ensureLoaded()
        val key = HDWallet(phrase.reveal(), "").getKeyForCoin(CoinType.ETHEREUM).data()
        assertArrayEquals(publicKeyOf(phrase), Secp256k1.publicKey(key))
    }

    @Test
    fun aNoteWrittenToTheWalletKeyOpensWithItsPhrase() {
        val payload = NoteCipher.encrypt("Lunch, thanks 🍜", publicKeyOf(phrase))
        assertEquals("Lunch, thanks 🍜", reader.read(phrase, payload))
    }

    @Test
    fun anotherPhraseCannotOpenIt() {
        assertNull(reader.read(other, NoteCipher.encrypt("private", publicKeyOf(phrase))))
    }

    @Test
    fun theKeyRecoveredFromARealSignedTransactionIsTheWalletKey() {
        val from = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
        val tx = Eip1559Transaction(
            chainId = 5_042_002, nonce = BigInteger.ZERO, maxPriorityFeePerGas = BigInteger.valueOf(5_000_000_000),
            maxFeePerGas = BigInteger.valueOf(45_000_000_000), gasLimit = BigInteger.valueOf(21_000),
            to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8"), value = BigInteger.TEN,
        )
        val raw = TrustWalletCoreSigner().sign(phrase, from, tx).raw
        // type byte, then RLP: pull r and s from the tail (…, 0x80/0x01 parity, 0xa0 r(32), 0xa0 s(32)).
        val s = BigInteger(1, raw.copyOfRange(raw.size - 32, raw.size))
        val r = BigInteger(1, raw.copyOfRange(raw.size - 65, raw.size - 33))
        val parity = raw[raw.size - 67].toInt().let { if (it == 0x80.toInt().toByte().toInt()) 0 else it }
        val fields = SignedTransactionFields(
            2, BigInteger.valueOf(5_042_002), BigInteger.ZERO, tx.maxPriorityFeePerGas, tx.maxFeePerGas, null, tx.gasLimit,
            ByteArray(20).also { to -> "70997970C51812dc3A010C7d01b50e0d17dc79C8".chunked(2).forEachIndexed { i, h -> to[i] = h.toInt(16).toByte() } },
            tx.value, ByteArray(0), false, BigInteger.valueOf(parity.toLong()), r, s,
        )
        assertArrayEquals(publicKeyOf(phrase), SenderKey.recover(fields, from))
    }
}
