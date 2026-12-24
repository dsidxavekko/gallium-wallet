package app.gallium.wallet.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCheckTest {

    private val current = ByteArray(32) { it.toByte() }
    private val other = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun withoutAVaultTheCurrentKeyIsRecorded() {
        for (stored in listOf(null, other)) {
            for (keyIsNew in listOf(true, false)) {
                val verdict = DeviceCheck.verdict(stored, current, keyIsNew, vaultExists = false)
                assertFalse(verdict.lost)
                assertArrayEquals(current, verdict.save)
            }
        }
    }

    @Test
    fun theSameKeyAsBeforeOpensTheVault() {
        val verdict = DeviceCheck.verdict(current.copyOf(), current, keyIsNew = false, vaultExists = true)
        assertFalse(verdict.lost)
        assertNull(verdict.save)
    }

    @Test
    fun aDifferentKeyIsReportedAsLost() {
        val verdict = DeviceCheck.verdict(other, current, keyIsNew = false, vaultExists = true)
        assertTrue(verdict.lost)
        assertNull(verdict.save)
    }

    @Test
    fun aKeyMadeAfterTheVaultIsLostAndStaysLostAfterARestart() {
        val first = DeviceCheck.verdict(null, current, keyIsNew = true, vaultExists = true)
        assertTrue(first.lost)
        val saved = checkNotNull(first.save)
        // Next start: the new key is no longer new, but the saved value still doesn't match it.
        assertTrue(DeviceCheck.verdict(saved, current, keyIsNew = false, vaultExists = true).lost)
    }

    @Test
    fun aVaultFromBeforeTheCheckIsTakenAsItIs() {
        val verdict = DeviceCheck.verdict(null, current, keyIsNew = false, vaultExists = true)
        assertFalse(verdict.lost)
        assertArrayEquals(current, verdict.save)
    }

    @Test
    fun keysNeedAnUnlockedDeviceFromAndroid13WithAScreenLock() {
        assertTrue(keysNeedUnlockedDevice(sdk = 33, deviceSecure = true))
        assertFalse(keysNeedUnlockedDevice(sdk = 32, deviceSecure = true))
        assertFalse(keysNeedUnlockedDevice(sdk = 36, deviceSecure = false))
    }
}
