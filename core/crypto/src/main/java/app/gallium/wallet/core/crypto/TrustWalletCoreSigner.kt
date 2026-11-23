package app.gallium.wallet.core.crypto

import com.google.protobuf.ByteString
import java.math.BigInteger
import javax.inject.Inject
import javax.inject.Singleton
import wallet.core.java.AnySigner
import wallet.core.jni.CoinType
import wallet.core.jni.HDWallet
import wallet.core.jni.Hash
import wallet.core.jni.proto.Ethereum

/**
 * [TransactionSigner] backed by Trust Wallet Core. Tested byte-for-byte against ethers.js vectors.
 * The private key exists only inside this call; the plain byte copy is wiped afterwards
 * (Wallet Core and protobuf keep their own short-lived copies, which we can't wipe).
 */
@Singleton
class TrustWalletCoreSigner @Inject constructor() : TransactionSigner {

    init {
        NativeLibrary.ensureLoaded()
    }

    override fun sign(phrase: SeedPhrase, expectedFrom: EvmAddress, tx: Eip1559Transaction): SignedTransaction {
        val wallet = HDWallet(phrase.reveal(), NO_PASSPHRASE)
        val privateKey = wallet.getKeyForCoin(CoinType.ETHEREUM)
        val key = privateKey.data()
        try {
            val from = EvmAddress.fromAnyCase(wallet.getAddressForCoin(CoinType.ETHEREUM))
            check(from == expectedFrom) { "The stored phrase doesn't belong to this wallet's address" }

            val input = Ethereum.SigningInput.newBuilder()
                .setChainId(uint(BigInteger.valueOf(tx.chainId)))
                .setNonce(uint(tx.nonce))
                .setTxMode(Ethereum.TransactionMode.Enveloped)
                .setGasLimit(uint(tx.gasLimit))
                .setMaxInclusionFeePerGas(uint(tx.maxPriorityFeePerGas))
                .setMaxFeePerGas(uint(tx.maxFeePerGas))
                .setToAddress(tx.to.checksummed)
                .setPrivateKey(ByteString.copyFrom(key))
                .setTransaction(
                    Ethereum.Transaction.newBuilder().setTransfer(
                        Ethereum.Transaction.Transfer.newBuilder()
                            .setAmount(uint(tx.value))
                            .setData(ByteString.copyFrom(tx.data)),
                    ),
                )
                .build()
            val output = AnySigner.sign(input, CoinType.ETHEREUM, Ethereum.SigningOutput.parser())
            check(output.errorMessage.isEmpty()) { "Signing failed: ${output.errorMessage}" }
            val raw = output.encoded.toByteArray()
            check(raw.isNotEmpty() && raw[0] == EIP1559_TYPE) { "Signer returned an unexpected transaction" }
            return SignedTransaction(raw, "0x" + Hash.keccak256(raw).toHex())
        } finally {
            key.fill(0)
        }
    }

    /** Minimal big-endian bytes; zero is empty, as RLP expects. */
    private fun uint(value: BigInteger): ByteString {
        require(value.signum() >= 0) { "Negative value" }
        val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteString.copyFrom(bytes)
    }

    private companion object {
        const val NO_PASSPHRASE = ""
        const val EIP1559_TYPE: Byte = 0x02
    }
}
