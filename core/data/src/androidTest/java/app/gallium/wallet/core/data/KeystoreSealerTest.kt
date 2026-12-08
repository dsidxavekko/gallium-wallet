package app.gallium.wallet.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreSealerTest {
    private val alias = "gallium_test_sealer"

    @After
    fun deleteKey() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    /** Two sealers of one alias racing to create its key: both files must open afterwards (one key, not two). */
    @Test
    fun sealersSharingAnAliasCreateOneKey() {
        deleteKey()
        val threads = 4
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val sealed = List(threads) { i ->
            pool.submit<ByteArray> {
                start.await()
                KeystoreSealer(alias).seal(byteArrayOf(i.toByte()))
            }
        }
        start.countDown()
        val files = sealed.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        files.forEachIndexed { i, file -> assertArrayEquals(byteArrayOf(i.toByte()), KeystoreSealer(alias).open(file)) }
    }
}
