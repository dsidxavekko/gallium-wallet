package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepeatTest {
    private val kyiv = ZoneId.of("Europe/Kyiv")

    private fun at(text: String, zone: ZoneId = kyiv) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun next(repeat: Repeat, at: String, now: String = at) = Repeat.next(repeat, at(at), at(now), kyiv)

    @Test fun everyWeek() = assertEquals(at("2027-01-08T09:00"), next(Repeat.Weekly, "2027-01-01T09:00"))

    @Test fun everyMonth() = assertEquals(at("2027-02-05T18:30"), next(Repeat.Monthly(5), "2027-01-05T18:30"))

    @Test
    fun theLastDayOfTheMonthIsKept() {
        assertEquals(at("2027-02-28T10:00"), next(Repeat.Monthly(31), "2027-01-31T10:00"))
        assertEquals(at("2027-03-31T10:00"), next(Repeat.Monthly(31), "2027-02-28T10:00"))
        assertEquals(at("2028-02-29T10:00"), next(Repeat.Monthly(30), "2028-01-30T10:00"))
        assertEquals(at("2027-01-31T10:00"), next(Repeat.Monthly(31), "2026-12-31T10:00"))
    }

    @Test
    fun theTimeOfDayStaysWhenTheClocksChange() {
        assertEquals(at("2027-03-31T09:00"), next(Repeat.Weekly, "2027-03-24T09:00"))
        assertEquals(at("2027-04-20T09:00"), next(Repeat.Monthly(20), "2027-03-20T09:00"))
    }

    @Test
    fun missedTimesAreNotCaughtUpOn() {
        assertEquals(at("2027-06-05T18:30"), next(Repeat.Monthly(5), "2027-01-05T18:30", now = "2027-05-20T12:00"))
        assertEquals(at("2027-05-26T09:00"), next(Repeat.Weekly, "2020-01-01T09:00", now = "2027-05-20T12:00"))
        assertEquals(at("2027-03-01T10:00").let { at("2027-03-31T10:00") }, next(Repeat.Monthly(31), "2027-01-31T10:00", now = "2027-03-01T00:00"))
    }

    @Test
    fun paidEarlyTheNextOneIsTheNextOne() =
        assertEquals(at("2027-02-05T18:30"), next(Repeat.Monthly(5), "2027-01-05T18:30", now = "2027-01-02T12:00"))

    @Test
    fun aReminderThatComesOnceHasNoNext() {
        val once = ScheduledTransfer("a", 1, Asset.USDC, EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65"), Asset.USDC.parse("5")!!, 0)
        assertNull(once.following("b", 0, kyiv))
        assertEquals("b", once.copy(repeat = Repeat.Weekly).following("b", 0, kyiv)!!.id)
    }

    @Test
    fun theSavedFormKeepsTheRepeatAndReadsOldLines() {
        val to = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
        val list = listOf(null, Repeat.Weekly, Repeat.Monthly(31)).mapIndexed { i, r -> ScheduledTransfer("t$i", 5042, Asset.EURC, to, Asset.EURC.parse("7")!!, 9, r) }
        assertEquals(list, ScheduledCodec.decode(ScheduledCodec.encode(list)))
        val old = "t0 EURC ${to.checksummed} 7000000 5042 9"
        assertEquals(list.take(1), ScheduledCodec.decode(old.encodeToByteArray()))
        for (bad in listOf("M0", "M32", "M", "X", "")) assertEquals(bad, emptyList<ScheduledTransfer>(), ScheduledCodec.decode("$old $bad".encodeToByteArray()))
    }
}
