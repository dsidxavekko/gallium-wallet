package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.Argon2id
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PinSlotTest {

    /** Stands in for the phone's Keystore key. */
    private class Phone(seed: Byte) : PinSlot.OuterSeal {
        private val key = ByteArray(32) { seed }
        override fun seal(plain: ByteArray, header: ByteArray): ByteArray {
            val cipher = cipher(Cipher.ENCRYPT_MODE, ByteArray(12).also(SecureRandom()::nextBytes), header)
            return cipher.iv + cipher.doFinal(plain)
        }
        override fun open(sealed: ByteArray, header: ByteArray): ByteArray =
            cipher(Cipher.DECRYPT_MODE, sealed.copyOf(12), header).doFinal(sealed, 12, sealed.size - 12)
        private fun cipher(mode: Int, iv: ByteArray, header: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(header)
        }
    }

    private val phone = Phone(1)
    private val walletKey = ByteArray(32) { it.toByte() }
    private val quick = Argon2id.Cost(memoryKib = 64, passes = 1, lanes = 1)
    private fun slot(pin: String = "482915") = PinSlot.seal(walletKey, pin.toCharArray(), phone, SecureRandom(), quick)
    private fun open(slot: ByteArray, pin: String = "482915", outer: PinSlot.OuterSeal = phone) = PinSlot.open(slot, pin.toCharArray(), outer)

    @Test
    fun onlyTheRightPinOpensTheSlot() {
        val slot = slot()
        assertArrayEquals(walletKey, open(slot))
        assertNull(open(slot, "482916"))
        assertNull(open(slot, "48291"))
        assertNull(open(slot, ""))
    }

    @Test
    fun theProductionCostOpensItsOwnSlot() {
        val slot = PinSlot.seal(walletKey, "482915".toCharArray(), phone, SecureRandom())
        assertArrayEquals(walletKey, open(slot))
    }

    @Test
    fun twoSlotsOfTheSamePinShareNothing() = assertFalse(slot().contentEquals(slot()))

    @Test
    fun onAnotherPhoneTheSlotIsUnreadableNotAWrongPin() {
        assertThrows(WalletUnreadableException::class.java) { open(slot(), outer = Phone(2)) }
    }

    /** Every byte, the salt and the cost too: a right PIN must never be called wrong because of damage. */
    @Test
    fun aChangedByteAnywhereIsDamageNotAWrongPin() {
        val slot = slot()
        for (at in slot.indices) {
            val changed = slot.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertThrows("byte $at", WalletUnreadableException::class.java) { open(changed) }
        }
        assertThrows(WalletUnreadableException::class.java) { open(slot + 0) }
    }

    @Test
    fun aSlotCutShortIsUnreadable() {
        val slot = slot()
        for (size in slot.indices) assertThrows("$size bytes", WalletUnreadableException::class.java) { open(slot.copyOf(size)) }
    }

    /** Layout: version (1), memory (4), passes (4), lanes (4), salt length (4). */
    @Test
    fun aSlotAskingForTooMuchWorkIsRefusedBeforeAnyWork() {
        var opened = false
        val counting = object : PinSlot.OuterSeal {
            override fun seal(plain: ByteArray, header: ByteArray) = plain
            override fun open(sealed: ByteArray, header: ByteArray): ByteArray {
                opened = true
                throw AEADBadTagException()
            }
        }
        for (at in listOf(1, 5, 9, 13)) {
            for (value in listOf(Int.MAX_VALUE, 0, -1)) {
                val changed = slot().also { ByteBuffer.wrap(it).putInt(at, value) }
                assertThrows(WalletUnreadableException::class.java) { open(changed, outer = counting) }
            }
        }
        assertFalse(opened)
    }

    @Test
    fun theUnlockedDeviceRuleNeedsAndroid13AndAScreenLock() {
        assertTrue(keysNeedUnlockedDevice(sdk = 33, deviceSecure = true))
        assertFalse(keysNeedUnlockedDevice(sdk = 32, deviceSecure = true))
        assertFalse(keysNeedUnlockedDevice(sdk = 36, deviceSecure = false))
    }
}
