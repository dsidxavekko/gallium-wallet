package app.gallium.wallet.core.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * EIP-1559 signing must match ethers.js v6 byte for byte (both use deterministic RFC 6979 signatures).
 * Vectors: ethers `Wallet.fromPhrase("test … junk").signTransaction({type: 2, chainId: 5042002, …})`.
 */
@RunWith(AndroidJUnit4::class)
class SignerVectorsTest {

    private val signer = TrustWalletCoreSigner()
    private val phrase = SeedPhrase.parse("test test test test test test test test test test test junk")!!
    private val from = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
    private val to = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")

    private fun gwei(n: Long) = BigInteger.valueOf(n).multiply(BigInteger.TEN.pow(9))
    private fun hex(s: String) = s.removePrefix("0x").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun nativeUsdcTransfer() {
        val tx = Eip1559Transaction(
            chainId = 5_042_002,
            nonce = BigInteger.ZERO,
            maxPriorityFeePerGas = gwei(5),
            maxFeePerGas = gwei(45),
            gasLimit = BigInteger.valueOf(21_000),
            to = to,
            value = BigInteger("1500000000000000000"),
        )
        val signed = signer.sign(phrase, from, tx)
        assertEquals(
            "0x02f877834cef528085012a05f200850a7a3582008252089470997970c51812dc3a010c7d01b50e0d17dc79c8" +
                "8814d1120d7b16000080c080a0fd7e9dac7162f68cd0f7d154c23e4a53b0519f2fd3774e34c645057c88db8f3a" +
                "a07a087bc54537c0d0c5888e1e720ad4bc3d2737014a09c8f0bcfb44b5c79b9220",
            signed.rawHex,
        )
        assertEquals("0xba3f6fae3990ec6fa7a5b3d6b36b78230d1818088c985cd5c4b1410743e3f9b5", signed.hash)
    }

    @Test
    fun smallestValuesAndNonZeroNonce() {
        val tx = Eip1559Transaction(
            chainId = 5_042_002,
            nonce = BigInteger.valueOf(7),
            maxPriorityFeePerGas = BigInteger.ONE,
            maxFeePerGas = BigInteger("20000000001"),
            gasLimit = BigInteger.valueOf(21_000),
            to = to,
            value = BigInteger.ONE,
        )
        val signed = signer.sign(phrase, from, tx)
        assertEquals(
            "0x02f86a834cef5207018504a817c8018252089470997970c51812dc3a010c7d01b50e0d17dc79c80180c001a0" +
                "38378501bbc84941c56b859b8b849052912cf378a4ace7fc88caebfd4e055a3da0710e6d063865711ee409154b" +
                "1b2010148c74a9197513f775cc6097a026bec550",
            signed.rawHex,
        )
        assertEquals("0xcb4e58a1fe18e8ba39a8594a76974e8a858c309435910d2991caffbb5c77a788", signed.hash)
    }

    @Test
    fun erc20TransferCallData() {
        val tx = Eip1559Transaction(
            chainId = 5_042_002,
            nonce = BigInteger.valueOf(3),
            maxPriorityFeePerGas = gwei(5),
            maxFeePerGas = gwei(45),
            gasLimit = BigInteger.valueOf(65_000),
            to = EvmAddress("0x3600000000000000000000000000000000000000"),
            value = BigInteger.ZERO,
            data = hex(
                "a9059cbb00000000000000000000000070997970c51812dc3a010c7d01b50e0d17dc79c8" +
                    "000000000000000000000000000000000000000000000000000000000016e360",
            ),
        )
        val signed = signer.sign(phrase, from, tx)
        assertEquals(
            "0x02f8b4834cef520385012a05f200850a7a35820082fde894360000000000000000000000000000000000000080" +
                "b844a9059cbb00000000000000000000000070997970c51812dc3a010c7d01b50e0d17dc79c8000000000000000000" +
                "000000000000000000000000000000000000000016e360c080a0e36ead0b7dfd2032708d07fd167a345a8d0df0edad" +
                "7598723f9b8ae49463c4b0a02b6c492b5dc411448880c4208c37f5351f62eff9ce816cd4c768a8cad1cf6f2e",
            signed.rawHex,
        )
        assertEquals("0xdba1fe9667aeb593667a6818f98e8f1fcbcaab1012b99cd9f46ee5438c5f282d", signed.hash)
    }

    /** Made with ethers 6.13.4, as is the next one. */
    @Test
    fun mainnetChainId() {
        val tx = Eip1559Transaction(
            chainId = 5_042,
            nonce = BigInteger.ONE,
            maxPriorityFeePerGas = gwei(5),
            maxFeePerGas = gwei(45),
            gasLimit = BigInteger.valueOf(21_000),
            to = to,
            value = BigInteger("1500000000000000000"),
        )
        val signed = signer.sign(phrase, from, tx)
        assertEquals(
            "0x02f8768213b20185012a05f200850a7a3582008252089470997970c51812dc3a010c7d01b50e0d17dc79c8" +
                "8814d1120d7b16000080c001a0cbcea27168c46b7eba3fa47ca6f697661c5a56c16f0a9d8364a1fbb4ad2e935da0" +
                "1f9ec3a39b2a5dfcea744fead0900c281eb3d457b1896cd4bc2c0382cf0afaaf",
            signed.rawHex,
        )
        assertEquals("0x1097a848d91423f35402c22a8162518fd0459b328f5455ffe3e243f18aca69a2", signed.hash)
    }

    /** A payment with a note: value and call data together, the data long enough for RLP's long form. */
    @Test
    fun nativeValueWithLongData() {
        val tx = Eip1559Transaction(
            chainId = 5_042_002,
            nonce = BigInteger.valueOf(4),
            maxPriorityFeePerGas = gwei(5),
            maxFeePerGas = gwei(45),
            gasLimit = BigInteger.valueOf(30_000),
            to = to,
            value = BigInteger("500000000000000000"),
            data = hex("474e01") + ByteArray(125) { it.toByte() },
        )
        val signed = signer.sign(phrase, from, tx)
        assertEquals(
            "0x02f8f8834cef520485012a05f200850a7a3582008275309470997970c51812dc3a010c7d01b50e0d17dc79c8" +
                "8806f05b59d3b20000b880474e01000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f" +
                "202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f404142434445464748494a4b4c4d4e4f" +
                "505152535455565758595a5b5c5d5e5f606162636465666768696a6b6c6d6e6f707172737475767778797a7b7c" +
                "c080a063aabcbcc0b2460a672318adbc5562cd0804bd8083c0ce4760c46be4e38f1330a0799005acb05b07406e" +
                "0857431cd2a8f4d97970be70f38aebdb86d692a95c58f7",
            signed.rawHex,
        )
        assertEquals("0x175f97909d100a84eb30e29b10e56aad3a223afdcf7cb22b58d9f6a26de7b29d", signed.hash)
    }

    @Test(expected = IllegalStateException::class)
    fun refusesToSignForAnotherAddress() {
        val tx = Eip1559Transaction(5_042_002, BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.valueOf(21_000), to, BigInteger.ONE)
        signer.sign(phrase, to, tx)
    }
}
