package app.gallium.wallet.core.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted backup file for the recovery phrase, meant to be stored in the cloud.
 *
 * Layout: `"GWB" | version | slotCount | slots… | bodyNonce(12) | body+tag`.
 * The phrase is encrypted with a random backup key. That key is wrapped once per slot, so
 * another way to unlock it (a passkey, say) can be added later without changing the format.
 * Slot: `type(1) | length(2) | payload`. Unknown slot types are skipped when reading.
 * Everything before the body is authenticated as AAD, so a changed header fails to decrypt.
 *
 * Pure JVM crypto, no Android classes, so it runs in unit tests.
 */
internal object BackupCipher {
    const val MIN_PASSWORD_LENGTH = 12
    const val MIN_DISTINCT_CHARS = 6
    const val ITERATIONS = 600_000
    const val PADDED_BYTES = 256

    private val MAGIC = byteArrayOf('G'.code.toByte(), 'W'.code.toByte(), 'B'.code.toByte())
    private const val VERSION: Byte = 1
    private const val SLOT_PASSWORD: Int = 1
    private const val NONCE_BYTES = 12
    private const val KEY_BYTES = 32
    private const val TAG_BITS = 128
    private const val MAX_SLOTS = 8
    private const val MAX_FILE_BYTES = 4096

    sealed interface Opened {
        /** The phrase bytes (UTF-8). The caller must wipe them. */
        class Phrase(val bytes: ByteArray) : Opened
        data object WrongPassword : Opened
        data object Damaged : Opened
        data object NoPasswordSlot : Opened
    }

    fun isLongEnough(password: CharArray): Boolean = password.size >= MIN_PASSWORD_LENGTH

    /**
     * Long enough, and not one of the passwords an attacker tries first: digits only ("123456789012") or a few
     * characters repeated ("aaaaaaaaaaaa", "abababababab"). The file sits in the cloud, so it can be attacked offline.
     */
    fun isStrongEnough(password: CharArray): Boolean =
        isLongEnough(password) && !password.all { it in '0'..'9' } && password.toSet().size >= MIN_DISTINCT_CHARS

    fun seal(
        phrase: ByteArray,
        password: CharArray,
        random: SecureRandom = SecureRandom(),
        iterations: Int = ITERATIONS,
    ): ByteArray {
        require(isStrongEnough(password)) { "Password too short" }
        require(phrase.size < PADDED_BYTES) { "Phrase too long" }

        val backupKey = ByteArray(KEY_BYTES).also(random::nextBytes)
        val salt = ByteArray(PinKdf.SALT_BYTES).also(random::nextBytes)
        val wrapNonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val bodyNonce = ByteArray(NONCE_BYTES).also(random::nextBytes)

        val kek = PinKdf.derive(password, salt, iterations)
        val slotHeader = ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                writeInt(iterations)
                write(salt)
                write(wrapNonce)
            }
        }.toByteArray()

        val header = ByteArrayOutputStream()
        val out = DataOutputStream(header)
        out.write(MAGIC)
        out.writeByte(VERSION.toInt())
        out.writeByte(1)

        val wrapped = try {
            gcm(Cipher.ENCRYPT_MODE, kek, wrapNonce, MAGIC + VERSION + slotHeader, backupKey)
        } finally {
            kek.fill(0)
        }
        val payload = slotHeader + wrapped
        out.writeByte(SLOT_PASSWORD)
        out.writeShort(payload.size)
        out.write(payload)
        out.write(bodyNonce)
        val headerBytes = header.toByteArray()

        val padded = ByteArray(PADDED_BYTES)
        phrase.copyInto(padded)
        padded[phrase.size] = 0x80.toByte()
        val body = try {
            gcm(Cipher.ENCRYPT_MODE, backupKey, bodyNonce, headerBytes, padded)
        } finally {
            backupKey.fill(0)
            padded.fill(0)
        }
        return headerBytes + body
    }

    fun open(file: ByteArray, password: CharArray, iterationsCap: Int = ITERATIONS * 4): Opened {
        if (file.size > MAX_FILE_BYTES || file.size < MAGIC.size + 2) return Opened.Damaged
        try {
            val input = DataInputStream(ByteArrayInputStream(file))
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            if (!magic.contentEquals(MAGIC) || input.readByte() != VERSION) return Opened.Damaged
            val count = input.readUnsignedByte()
            if (count !in 1..MAX_SLOTS) return Opened.Damaged

            var passwordSlot: ByteArray? = null
            repeat(count) {
                val type = input.readUnsignedByte()
                val payload = ByteArray(input.readUnsignedShort()).also(input::readFully)
                if (type == SLOT_PASSWORD && passwordSlot == null) passwordSlot = payload
            }
            val bodyNonce = ByteArray(NONCE_BYTES).also(input::readFully)
            val headerSize = file.size - input.available()
            val headerBytes = file.copyOfRange(0, headerSize)
            val body = file.copyOfRange(headerSize, file.size)

            val slot = passwordSlot ?: return Opened.NoPasswordSlot
            val slotIn = DataInputStream(ByteArrayInputStream(slot))
            val iterations = slotIn.readInt()
            if (iterations !in 1..iterationsCap) return Opened.Damaged
            val salt = ByteArray(PinKdf.SALT_BYTES).also(slotIn::readFully)
            val wrapNonce = ByteArray(NONCE_BYTES).also(slotIn::readFully)
            val wrapped = ByteArray(slotIn.available()).also(slotIn::readFully)
            val slotHeader = slot.copyOfRange(0, slot.size - wrapped.size)

            val kek = PinKdf.derive(password, salt, iterations)
            val backupKey = try {
                gcm(Cipher.DECRYPT_MODE, kek, wrapNonce, MAGIC + VERSION + slotHeader, wrapped)
            } catch (_: GeneralSecurityException) {
                return Opened.WrongPassword
            } finally {
                kek.fill(0)
            }
            val padded = try {
                gcm(Cipher.DECRYPT_MODE, backupKey, bodyNonce, headerBytes, body)
            } catch (_: GeneralSecurityException) {
                return Opened.Damaged
            } finally {
                backupKey.fill(0)
            }
            val end = padded.indexOfLast { it != 0.toByte() }
            if (padded.size != PADDED_BYTES || end < 0 || padded[end] != 0x80.toByte()) {
                padded.fill(0)
                return Opened.Damaged
            }
            val phrase = padded.copyOfRange(0, end)
            padded.fill(0)
            return Opened.Phrase(phrase)
        } catch (_: EOFException) {
            return Opened.Damaged
        } catch (_: java.io.IOException) {
            return Opened.Damaged
        }
    }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(data)
    }
}
