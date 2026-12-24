package app.gallium.wallet.core.crypto

import java.math.BigInteger
import java.security.SecureRandom
import org.bouncycastle.asn1.x9.X9ECParameters
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.math.ec.ECPoint

/**
 * The few secp256k1 operations payment notes need, on BouncyCastle's curve code: key agreement and recovering a public
 * key from a signature. Android's own providers don't have this curve. Nothing here signs.
 */
internal object Secp256k1 {
    private val params: X9ECParameters = CustomNamedCurves.getByName("secp256k1")
    private val g: ECPoint = params.g
    val n: BigInteger = params.n

    const val COORDINATE_BYTES = 32
    const val COMPRESSED_KEY_BYTES = 33

    /** A fresh private scalar in [1, n − 1]. */
    fun randomPrivateKey(random: SecureRandom): ByteArray {
        while (true) {
            val candidate = BigInteger(1, ByteArray(COORDINATE_BYTES).also(random::nextBytes))
            if (candidate.signum() > 0 && candidate < n) return fixed(candidate)
        }
    }

    /** The 33-byte compressed public key of a 32-byte private key. */
    fun publicKey(privateKey: ByteArray): ByteArray {
        val d = scalar(privateKey)
        return g.multiply(d).getEncoded(true)
    }

    /**
     * x coordinate of `privateKey · peerPublicKey` (32 bytes), or null if the peer key isn't a valid point on the curve.
     * Points are checked: a key that is off the curve or the point at infinity is refused.
     */
    fun sharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray? {
        val d = scalar(privateKey)
        val peer = decode(peerPublicKey) ?: return null
        val shared = peer.multiply(d).normalize()
        if (shared.isInfinity) return null
        return shared.affineXCoord.encoded
    }

    /**
     * Recovers the signer's key from a 32-byte message hash and the signature (r, s, parity of R's y), as in
     * `ecrecover`. Returns the 65-byte uncompressed key (0x04 + x + y), or null if the signature can't be valid.
     */
    fun recover(hash: ByteArray, r: BigInteger, s: BigInteger, yParity: Int): ByteArray? {
        if (hash.size != COORDINATE_BYTES || yParity !in 0..1) return null
        if (r.signum() <= 0 || r >= n || s.signum() <= 0 || s >= n) return null
        val rPoint = decode(byteArrayOf((2 + yParity).toByte()) + fixed(r)) ?: return null
        val e = BigInteger(1, hash).mod(n)
        val rInverse = r.modInverse(n)
        val q = rPoint.multiply(s).subtract(g.multiply(e)).multiply(rInverse).normalize()
        if (q.isInfinity) return null
        return q.getEncoded(false)
    }

    /** Compressed form of an uncompressed or compressed key, or null if it isn't a point on the curve. */
    fun compress(publicKey: ByteArray): ByteArray? = decode(publicKey)?.normalize()?.getEncoded(true)

    /** 65-byte uncompressed form of a key, or null if it isn't a point on the curve. */
    fun uncompressed(publicKey: ByteArray): ByteArray? = decode(publicKey)?.normalize()?.getEncoded(false)

    private fun decode(encoded: ByteArray): ECPoint? {
        if (encoded.size != COMPRESSED_KEY_BYTES && encoded.size != 2 * COORDINATE_BYTES + 1) return null
        val point = try {
            params.curve.decodePoint(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return point.takeIf { !it.isInfinity && it.isValid }
    }

    private fun scalar(privateKey: ByteArray): BigInteger {
        require(privateKey.size == COORDINATE_BYTES) { "A private key is 32 bytes" }
        val d = BigInteger(1, privateKey)
        require(d.signum() > 0 && d < n) { "Private key out of range" }
        return d
    }

    private fun fixed(value: BigInteger): ByteArray {
        val raw = value.toByteArray().let { if (it.size > COORDINATE_BYTES) it.copyOfRange(it.size - COORDINATE_BYTES, it.size) else it }
        return ByteArray(COORDINATE_BYTES - raw.size) + raw
    }
}
