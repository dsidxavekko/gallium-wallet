package app.gallium.wallet.core.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import wallet.core.jni.Hash

/** The pure-Kotlin Keccak must agree with Trust Wallet Core on many random inputs. */
@RunWith(AndroidJUnit4::class)
class Keccak256DeviceTest {

    @Test
    fun matchesWalletCore() {
        NativeLibrary.ensureLoaded()
        val random = Random(42)
        repeat(500) {
            val input = random.nextBytes(random.nextInt(0, 600))
            assertArrayEquals(Hash.keccak256(input), Keccak256.hash(input))
        }
    }
}
