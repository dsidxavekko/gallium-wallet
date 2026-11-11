package app.gallium.wallet.core.data.fuzz

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.BillShare
import app.gallium.wallet.core.data.ContactRules
import app.gallium.wallet.core.data.SharePaid
import app.gallium.wallet.core.data.SplitBill
import app.gallium.wallet.core.data.SplitBillCodec
import app.gallium.wallet.core.fuzz.Fuzz
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bills file was written by the app, but it can still come back damaged. Reading it must never crash or let junk in. */
class SplitBillFuzzTest {

    private fun assertWellFormed(bills: List<SplitBill>) {
        assertTrue(bills.size <= SplitBillCodec.MAX_BILLS)
        assertEquals("ids are unique", bills.size, bills.map { it.id }.toSet().size)
        for (bill in bills) {
            assertTrue(Regex("^[A-Za-z0-9-]{1,64}$").matches(bill.id))
            assertTrue(bill.chainId > 0 && bill.createdAt >= 0)
            assertEquals(bill.asset.decimals, bill.total.decimals)
            assertTrue(bill.shares.isNotEmpty() && bill.shares.size <= SplitBillCodec.MAX_SHARES)
            assertEquals("one share per person", bill.shares.size, bill.shares.map { it.person }.toSet().size)
            for (share in bill.shares) {
                assertEquals(bill.asset.decimals, share.amount.decimals)
                assertTrue(!share.amount.isZero && share.amount.units.bitLength() <= 256)
                assertEquals(share.name, ContactRules.clean(share.name))
                (share.paid as? SharePaid.Transfer)?.let { assertTrue(Regex("^0x[0-9a-fA-F]{64}$").matches(it.hash)) }
            }
        }
    }

    private fun address(random: kotlin.random.Random) =
        EvmAddress.fromAnyCase("0x" + random.nextBytes(20).joinToString("") { "%02x".format(it) })

    @Test
    fun anyBytesAreReadWithoutCrashing() = Fuzz.run("bills-codec-random") { random ->
        assertWellFormed(SplitBillCodec.decode(Fuzz.bytes(random, 400)))
    }

    @Test
    fun damagedFilesKeepTheFirstGoodBill() = Fuzz.run("bills-codec-mutated") { random ->
        val first = SplitBill(
            "first", 5042002, Asset.USDC, TokenAmount(BigInteger.TEN.pow(19), 18), 1_000,
            listOf(BillShare(address(random), "Anna", TokenAmount(BigInteger.TEN.pow(18), 18))),
        )
        val second = SplitBill(
            "second", 5042, Asset.EURC, TokenAmount(BigInteger.valueOf(3_000_000), 6), 2_000,
            listOf(
                BillShare(address(random), "Bob", TokenAmount(BigInteger.valueOf(1_500_000), 6), SharePaid.ByHand),
                BillShare(address(random), "Mom", TokenAmount(BigInteger.valueOf(1_500_000), 6), SharePaid.Transfer("0x" + "ab".repeat(32))),
            ),
        )
        val file = String(SplitBillCodec.encode(listOf(first, second)))
        // Damage only what comes after the first bill (its two lines): it must always come through whole.
        val cut = file.indexOf("\nB ") + 1
        val damaged = file.substring(0, cut) + Fuzz.mutate(random, file.substring(cut))
        val read = SplitBillCodec.decode(damaged.encodeToByteArray())
        assertWellFormed(read)
        val kept = read.first { it.id == "first" }
        // Damage may add a share to the first bill (a duplicated "S" line), but can't change what it had.
        assertEquals(first.copy(shares = kept.shares), kept)
        assertEquals(first.shares.single(), kept.shares.first())
    }

    @Test
    fun whateverIsReadCanBeWrittenAndReadAgain() = Fuzz.run("bills-codec-stable") { random ->
        val line = { "S ${address(random).checksummed} QW5uYQ ${Fuzz.uint256(random)} ${Fuzz.pick(random, listOf("-", "hand", "0x" + "0f".repeat(32)))}" }
        val text = buildString {
            repeat(1 + random.nextInt(3)) { n ->
                append("B id$n ${Fuzz.pick(random, Asset.entries).name} ${Fuzz.uint256(random)} ${random.nextLong(1, 10_000_000)} ${random.nextLong(0, Long.MAX_VALUE)}\n")
                repeat(random.nextInt(4)) { append(Fuzz.mutate(random, line(), "0123456789 -x")).append('\n') }
                append(line()).append('\n')
            }
        }
        val read = SplitBillCodec.decode(text.encodeToByteArray())
        assertWellFormed(read)
        assertEquals(read, SplitBillCodec.decode(SplitBillCodec.encode(read)))
    }
}
