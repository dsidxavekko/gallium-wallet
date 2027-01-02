package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.Argon2id
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The PIN slot: the wallet key, encrypted with a key made from the PIN (Argon2id), and that encrypted once more with a
 * Keystore key ([OuterSeal]) that never leaves the phone. A copy of the file is useless elsewhere, whatever the PIN.
 *
 * The outer layer is opened first and doesn't depend on the PIN: when it fails the slot is damaged (or the phone lost
 * its key), never a wrong PIN. It also vouches for everything before it in the file, so a changed salt or cost is
 * damage too.
 *
 * File: version (1 byte), memory in KiB, passes, lanes (4 bytes each), salt, sealed wallet key (each: length, bytes).
 */
internal object PinSlot {
    const val VERSION = 3

    /** Above the OWASP minimum for Argon2id (19 MiB, 2 passes), and quick enough for a slow phone. */
    val COST = Argon2id.Cost(memoryKib = 32 * 1024, passes = 3, lanes = 1)

    /** The most a stored slot may ask for: a damaged or changed file must not be able to hang the lock screen. */
    private const val MAX_MEMORY_KIB = 128 * 1024
    private const val MAX_PASSES = 10
    private const val MAX_LANES = 4
    private const val SALT_BYTES = 16
    private const val MAX_SEALED_BYTES = 1024

    /** The layer that only works on this phone. [open] throws [AEADBadTagException] when the bytes don't match the key. */
    interface OuterSeal {
        fun seal(plain: ByteArray, header: ByteArray): ByteArray
        fun open(sealed: ByteArray, header: ByteArray): ByteArray
    }

    fun seal(walletKey: ByteArray, pin: CharArray, outer: OuterSeal, random: SecureRandom, cost: Argon2id.Cost = COST): ByteArray {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val header = header(salt, cost)
        val pinKey = pinKey(pin, salt, cost)
        val sealed = try {
            outer.seal(AesGcm.encrypt(pinKey, walletKey), header)
        } finally {
            pinKey.fill(0)
        }
        return header + bytesOf {
            writeInt(sealed.size)
            write(sealed)
        }
    }

    /** Everything in the file before the sealed wallet key. */
    private fun header(salt: ByteArray, cost: Argon2id.Cost): ByteArray = bytesOf {
        writeByte(VERSION)
        writeInt(cost.memoryKib)
        writeInt(cost.passes)
        writeInt(cost.lanes)
        writeInt(salt.size)
        write(salt)
    }

    private fun bytesOf(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).use(block) }.toByteArray()

    /** The wallet key, or null if [pin] is wrong. [WalletUnreadableException] when no PIN can open this slot. */
    fun open(slot: ByteArray, pin: CharArray, outer: OuterSeal): ByteArray? {
        val parsed = parse(slot)
        val inner = try {
            outer.open(parsed.sealed, header(parsed.salt, parsed.cost))
        } catch (e: AEADBadTagException) {
            throw WalletUnreadableException(e)
        }
        if (!PinRules.isWellFormed(pin)) return null
        val pinKey = pinKey(pin, parsed.salt, parsed.cost)
        return try {
            AesGcm.decrypt(pinKey, inner)
        } catch (_: AEADBadTagException) {
            null
        } finally {
            pinKey.fill(0)
        }
    }

    private class Parsed(val cost: Argon2id.Cost, val salt: ByteArray, val sealed: ByteArray)

    private fun parse(slot: ByteArray): Parsed = try {
        DataInputStream(ByteArrayInputStream(slot)).use { input ->
            require(input.readByte().toInt() == VERSION) { "Unknown PIN slot format" }
            val cost = Argon2id.Cost(memoryKib = input.readInt(), passes = input.readInt(), lanes = input.readInt())
            require(cost.lanes in 1..MAX_LANES && cost.passes in 1..MAX_PASSES && cost.memoryKib in 8 * cost.lanes..MAX_MEMORY_KIB) {
                "The PIN slot asks for an unreasonable amount of work"
            }
            val salt = input.readBytes(SALT_BYTES..SALT_BYTES)
            val sealed = input.readBytes(AesGcm.OVERHEAD_BYTES..MAX_SEALED_BYTES)
            require(input.read() == -1) { "Something follows the PIN slot" }
            Parsed(cost, salt, sealed)
        }
    } catch (e: IOException) { // cut short
        throw WalletUnreadableException(e)
    } catch (e: IllegalArgumentException) {
        throw WalletUnreadableException(e)
    }

    private fun DataInputStream.readBytes(sizes: IntRange): ByteArray {
        val size = readInt()
        require(size in sizes) { "Corrupted PIN slot" }
        return ByteArray(size).also(::readFully)
    }

    private fun pinKey(pin: CharArray, salt: ByteArray, cost: Argon2id.Cost): ByteArray {
        val digits = ByteArray(pin.size) { pin[it].code.toByte() }
        try {
            return Argon2id.derive(digits, salt, cost)
        } finally {
            digits.fill(0)
        }
    }
}

/** AES-256-GCM with a key held in memory: a fresh 12-byte IV, then the ciphertext and its tag. */
internal object AesGcm {
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val TAG_BITS = 128
    const val IV_BYTES = 12
    const val OVERHEAD_BYTES = IV_BYTES + TAG_BITS / 8

    fun encrypt(key: ByteArray, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.iv + cipher.doFinal(plain)
    }

    /** Throws [AEADBadTagException] when [key] is not the one [blob] was made with. */
    fun decrypt(key: ByteArray, blob: ByteArray): ByteArray {
        // Too short to hold anything: the same answer as bytes that don't match.
        if (blob.size < OVERHEAD_BYTES) throw AEADBadTagException("Too short")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES))
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }
}
