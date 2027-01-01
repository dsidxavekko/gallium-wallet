package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.Argon2id
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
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
        override fun seal(plain: ByteArray) = AesGcm.encrypt(key, plain)
        override fun open(sealed: ByteArray) = AesGcm.decrypt(key, sealed)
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

    /** Whatever is damaged is reported as damage for the right PIN and for a wrong one, or opens nothing; never another key. */
    @Test
    fun aChangedByteNeverOpensAnotherKey() {
        val slot = slot()
        for (at in slot.indices) {
            val changed = slot.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val opened = try {
                open(changed)
            } catch (_: WalletUnreadableException) {
                null
            }
            assertNull("byte $at", opened)
        }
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
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray): ByteArray {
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
