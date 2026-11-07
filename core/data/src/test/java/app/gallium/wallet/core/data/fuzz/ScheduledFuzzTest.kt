package app.gallium.wallet.core.data.fuzz

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ScheduledCodec
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.fuzz.Fuzz
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The schedule file was written by the app, but it can still come back damaged. Reading it must never crash or let junk in. */
class ScheduledFuzzTest {

    private fun assertWellFormed(transfers: List<ScheduledTransfer>) {
        assertTrue(transfers.size <= ScheduledCodec.MAX_LINES)
        assertEquals("ids are unique", transfers.size, transfers.map { it.id }.toSet().size)
        for (t in transfers) {
            assertTrue(Regex("^[A-Za-z0-9-]{1,64}$").matches(t.id))
            assertTrue(t.chainId > 0 && t.at >= 0)
            assertTrue(t.amount.units.signum() >= 0 && t.amount.units.bitLength() <= 256)
            assertEquals(t.asset.decimals, t.amount.decimals)
        }
    }

    @Test
    fun anyBytesAreReadWithoutCrashing() = Fuzz.run("scheduled-codec-random") { random ->
        assertWellFormed(ScheduledCodec.decode(Fuzz.bytes(random, 400)))
    }

    @Test
    fun damagedFilesKeepTheFirstGoodLine() = Fuzz.run("scheduled-codec-mutated") { random ->
        val address = EvmAddress.fromAnyCase("0x" + random.nextBytes(20).joinToString("") { "%02x".format(it) })
        val first = ScheduledTransfer("first", 5042002, Asset.USDC, address, TokenAmount(BigInteger.TEN.pow(18), 18), 1_000)
        val second = ScheduledTransfer("second", 5042, Asset.EURC, address, TokenAmount(BigInteger.valueOf(1_500_000), 6), 2_000)
        val file = String(ScheduledCodec.encode(listOf(first, second)))
        // Damage only the second line: the first transfer must always come through.
        val damaged = file.substringBefore('\n') + "\n" + Fuzz.mutate(random, file.substringAfter('\n'))
        val read = ScheduledCodec.decode(damaged.encodeToByteArray())
        assertTrue(first in read)
        assertWellFormed(read)
    }
}
