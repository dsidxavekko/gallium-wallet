package app.gallium.wallet.core.data

import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NoteKeyStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private object PlainSealer : Sealer {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    }

    // The public keys of the private keys 1 and 2.
    private val alice = EvmAddress("0x7E5F4552091A69125d5DfCb7b8C2659029395Bdf")
    private val aliceKey = hex("0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
    private val bob = EvmAddress("0x2B5AD5c4795c026514f8317c7a215E218DcCD6cF")

    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun TestScope.store(file: File) =
        FileNoteKeys(file, PlainSealer, StandardTestDispatcher(testScheduler))

    @Test
    fun aKeyIsReadBackByANewStore() = runTest {
        val file = folder.root.resolve("keys")
        store(file).put(alice, aliceKey)
        assertArrayEquals(aliceKey, store(file).get(alice))
    }

    @Test
    fun aKeyFiledUnderAnotherAddressIsDropped() {
        val bytes = NoteKeyCodec.encode(mapOf(bob to aliceKey))
        assertEquals(emptyMap<EvmAddress, ByteArray>(), NoteKeyCodec.decode(bytes))
        assertEquals(emptyMap<EvmAddress, ByteArray>(), NoteKeyCodec.decode("garbage\n0x12 34".encodeToByteArray()))
    }
}
