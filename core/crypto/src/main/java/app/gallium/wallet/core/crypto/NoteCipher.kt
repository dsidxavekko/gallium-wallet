package app.gallium.wallet.core.crypto

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Payment notes: a short text only the recipient can read, carried in the `data` of an ordinary transfer.
 *
 * Layout: `"GN" 0x01 | ephemeral public key (33) | nonce (12) | AES-256-GCM(padded text) + tag (16)`.
 * The sender makes a one-time key pair, agrees a secret with the recipient's public key (ECDH on secp256k1), turns it into
 * an AES key with HKDF-SHA256 and encrypts. Only the recipient's private key reopens it; the sender can't, which is why the
 * app keeps its own copy of what it sent. The text is padded to a multiple of 64 bytes so the length gives away little.
 *
 * A note does not prove who wrote it. It is not signed and not tied to the transfer that carries it: anyone can write to
 * a public key, and anyone can copy a note seen on the chain into a transfer of their own, where it opens just the same.
 */
object NoteCipher {
    const val MAX_CHARS = 140

    /** Whether [data] starts like a note (it may still be one that isn't for this wallet). */
    fun looksLikeNote(data: ByteArray): Boolean =
        data.size in MIN_PAYLOAD..MAX_PAYLOAD && data.copyOfRange(0, HEADER.size).contentEquals(HEADER)

    /** Whether [text] can be sent as a note: not blank, at most [MAX_CHARS] characters. */
    fun isAcceptable(text: String): Boolean = text.isNotBlank() && text.codePointCount(0, text.length) <= MAX_CHARS

    /**
     * Encrypts [text] to [recipientPublicKey] (33-byte compressed or 65-byte uncompressed).
     * Throws if the text isn't acceptable or the key isn't a point on the curve.
     */
    fun encrypt(text: String, recipientPublicKey: ByteArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(isAcceptable(text)) { "A note is 1 to $MAX_CHARS characters" }
        val recipient = requireNotNull(Secp256k1.compress(recipientPublicKey)) { "Not a valid public key" }
        val ephemeralPrivate = Secp256k1.randomPrivateKey(random)
        val ephemeralPublic = Secp256k1.publicKey(ephemeralPrivate)
        val secret = requireNotNull(Secp256k1.sharedSecret(ephemeralPrivate, recipient)) { "Not a valid public key" }
        val key = aesKey(secret, ephemeralPublic, recipient)
        val plain = pad(text.toByteArray(Charsets.UTF_8))
        try {
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val sealed = cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plain)
            return HEADER + ephemeralPublic + nonce + sealed
        } finally {
            key.fill(0)
            plain.fill(0)
            ephemeralPrivate.fill(0)
            secret.fill(0)
        }
    }

    /**
     * Opens a note with the recipient's 32-byte [privateKey]. Null if it isn't a note, wasn't written for this key,
     * was altered, or doesn't hold valid text — never an exception for hostile data.
     */
    fun decrypt(payload: ByteArray, privateKey: ByteArray): String? {
        if (!looksLikeNote(payload)) return null
        val ephemeralPublic = payload.copyOfRange(HEADER.size, HEADER.size + Secp256k1.COMPRESSED_KEY_BYTES)
        val nonce = payload.copyOfRange(HEADER.size + Secp256k1.COMPRESSED_KEY_BYTES, FIXED_PART)
        val sealed = payload.copyOfRange(FIXED_PART, payload.size)
        // A malformed key (wrong length, out of range) is "not for this key", not an exception.
        val own = try {
            Secp256k1.publicKey(privateKey)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val secret = try {
            Secp256k1.sharedSecret(privateKey, ephemeralPublic)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        val key = aesKey(secret, ephemeralPublic, own)
        var padded: ByteArray? = null
        return try {
            padded = cipher(Cipher.DECRYPT_MODE, key, nonce).doFinal(sealed)
            val text = unpad(padded) ?: return null
            try {
                utf8(text)
            } finally {
                text.fill(0)
            }
        } catch (_: GeneralSecurityException) {
            null
        } finally {
            padded?.fill(0)
            key.fill(0)
            secret.fill(0)
        }
    }

    /** The 32-byte AES key; the caller wipes it. */
    private fun aesKey(secret: ByteArray, ephemeralPublic: ByteArray, recipientPublic: ByteArray): ByteArray {
        // HKDF-SHA256 with one output block: the key is 32 bytes.
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SALT, "HmacSHA256")) }
        val prk = extract.doFinal(secret)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val okm = expand.doFinal(ephemeralPublic + recipientPublic + byteArrayOf(1))
        prk.fill(0)
        return okm
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(HEADER)
        }

    /** ISO/IEC 7816-4: a 0x80 byte, then zeros up to a multiple of [BLOCK]. */
    private fun pad(text: ByteArray): ByteArray {
        val size = (text.size + 1 + BLOCK - 1) / BLOCK * BLOCK
        return ByteArray(size).also { text.copyInto(it); it[text.size] = 0x80.toByte() }
    }

    private fun unpad(padded: ByteArray): ByteArray? {
        var end = padded.size
        while (end > 0 && padded[end - 1] == 0.toByte()) end--
        if (end == 0 || padded[end - 1] != 0x80.toByte()) return null
        return padded.copyOfRange(0, end - 1)
    }

    private fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
            .takeIf { isAcceptable(it) }
    } catch (_: CharacterCodingException) {
        null
    }

    private val HEADER = byteArrayOf('G'.code.toByte(), 'N'.code.toByte(), 1)
    private val SALT = "gallium-note-v1".toByteArray(Charsets.US_ASCII)
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val BLOCK = 64

    /** Header, ephemeral key and nonce: what comes before the sealed text. */
    private val FIXED_PART = HEADER.size + Secp256k1.COMPRESSED_KEY_BYTES + NONCE_BYTES

    /** …plus at least one padded block and the tag. */
    private val MIN_PAYLOAD = FIXED_PART + BLOCK + TAG_BYTES

    /** Largest note this format can hold: [MAX_CHARS] characters of up to 4 bytes, plus the 0x80 mark, padded to whole blocks. */
    private val MAX_PAYLOAD = FIXED_PART + (MAX_CHARS * 4 + 1 + BLOCK - 1) / BLOCK * BLOCK + TAG_BYTES
}
