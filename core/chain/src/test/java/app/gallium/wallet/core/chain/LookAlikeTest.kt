package app.gallium.wallet.core.chain

import app.gallium.wallet.core.chain.KnownAddress.Source
import app.gallium.wallet.core.crypto.EvmAddress
import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookAlikeTest {

    private fun address(hex40: String) = EvmAddress.fromAnyCase("0x$hex40")

    private val anna = address("70997970c51812dc3a010c7d01b50e0d17dc79c8")

    // Same first 4 and last 4 as Anna's, different middle: the classic poisoned address.
    private val fakeAnna = address("7099aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa79c8")
    private val stranger = address("3c44cdddb6a900fa2b585dd299e03d12fa4293bc")

    @Test fun `same start and end is a look-alike`() {
        val match = LookAlikes.find(fakeAnna, listOf(KnownAddress(anna, Source.Contact("Anna"))))!!
        assertEquals(anna, match.known.address)
        assertEquals(4, match.lead)
        assertEquals(4, match.trail)
    }

    @Test fun `the same address is not a look-alike of itself`() {
        assertNull(LookAlikes.find(anna, listOf(KnownAddress(anna, Source.Contact("Anna")))))
    }

    @Test fun `letter case does not hide a match`() {
        // Checksums put capitals in different places; the comparison must not care.
        val known = KnownAddress(address("abcdef0000000000000000000000000000abcdef"), Source.SentTo)
        val target = address("abcdef1111111111111111111111111111abcdef")
        assertEquals(6, LookAlikes.compare(target, known)!!.lead)
    }

    @Test fun `unrelated addresses are fine`() {
        assertNull(LookAlikes.find(stranger, listOf(KnownAddress(anna, Source.Contact("Anna")))))
    }

    /** [start] + [fill]… + [end], 40 hex characters. */
    private fun hex(start: String, end: String, fill: Char = 'f') = address(start + fill.toString().repeat(40 - start.length - end.length) + end)

    @Test fun `thresholds at the edges`() {
        val known = KnownAddress(address("1234567890123456789012345678901234567890"), Source.SentTo)
        // 3 + 3: alike. 3 + 2 or 2 + 3: not.
        assertEquals(3, LookAlikes.compare(hex("123", "890"), known)?.lead)
        assertNull(LookAlikes.compare(hex("123", "90"), known))
        assertNull(LookAlikes.compare(hex("12", "890"), known))
        // One end alone: 6 is enough, 5 isn't.
        assertEquals(6, LookAlikes.compare(hex("123456", ""), known)?.lead)
        assertNull(LookAlikes.compare(hex("12345", ""), known))
        assertEquals(6, LookAlikes.compare(hex("", "567890"), known)?.trail)
        assertNull(LookAlikes.compare(hex("", "67890"), known))
    }

    @Test fun `contacts win over history, longer matches win within a kind`() {
        val target = hex("7099aa", "a79c8", fill = '0')
        val sentTo = KnownAddress(hex("7099", "79c8", fill = 'b'), Source.SentTo)
        val closer = KnownAddress(hex("7099aa", "a79c8", fill = 'b'), Source.SentTo)
        val contact = KnownAddress(anna, Source.Contact("Anna"))
        assertEquals(contact, LookAlikes.find(target, listOf(sentTo, closer, contact))!!.known)
        assertEquals(closer, LookAlikes.find(target, listOf(sentTo, closer))!!.known)
    }

    @Test fun `own address counts`() {
        val own = KnownAddress(anna, Source.Own)
        assertEquals(own, LookAlikes.find(fakeAnna, listOf(own))!!.known)
    }

    @Test fun `a chosen address is not flagged because a sender imitated it`() {
        // The scammer's look-alike sent the wallet dust; the user now types Anna's real address.
        val known = listOf(KnownAddress(anna, Source.SentTo), KnownAddress(fakeAnna, Source.ReceivedFrom))
        assertNull(LookAlikes.find(anna, known))
        // The look-alike itself is still flagged.
        assertEquals(anna, LookAlikes.find(fakeAnna, known)!!.known.address)
    }

    @Test fun `history gives recipients and senders of Circle tokens only`() {
        val usdc = Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger.ONE, 18))
        val fake = Money(stranger, null, "USDC", TokenAmount(BigInteger.ONE, 6))
        val items = listOf(
            Activity("0x1", 1, Activity.Kind.Sent(usdc, anna)),
            Activity("0x2", 2, Activity.Kind.Sent(usdc, stranger), failed = true),
            Activity("0x3", 3, Activity.Kind.Received(usdc, stranger)),
            Activity("0x4", 4, Activity.Kind.Received(fake, fakeAnna)),
            Activity("0x5", 5, Activity.Kind.Called(stranger)),
        )
        assertEquals(
            listOf(KnownAddress(anna, Source.SentTo), KnownAddress(stranger, Source.ReceivedFrom)),
            LookAlikes.fromHistory(items),
        )
    }

    private val realUsdc = Money(Usdc.ERC20_ADDRESS, Asset.USDC, "USDC", TokenAmount(BigInteger.ONE, 18))
    private val fakeUsdc = Money(stranger, null, "USDC", TokenAmount(BigInteger.ONE, 18))

    @Test fun `history marks the twin of a real sender and only the twin`() {
        // Anna really paid; later a twin of her address "sends" a fake USDC with the same look.
        val items = listOf(
            Activity("0xreal", 1, Activity.Kind.Received(realUsdc, anna)),
            Activity("0xbait", 2, Activity.Kind.Received(fakeUsdc, fakeAnna)),
        )
        val found = HistoryLookAlikes.find(items, own = null, contacts = emptyMap())
        assertEquals(setOf("0xbait"), found.keys)
        assertEquals(anna, found.getValue("0xbait").known.address)
    }

    @Test fun `history compares with contacts and with the own address`() {
        val bait = listOf(Activity("0xbait", 2, Activity.Kind.Received(fakeUsdc, fakeAnna)))
        assertEquals(setOf("0xbait"), HistoryLookAlikes.find(bait, null, mapOf(anna to "Anna")).keys)
        assertEquals(setOf("0xbait"), HistoryLookAlikes.find(bait, anna, emptyMap()).keys)
        // Nothing known, nothing to imitate.
        assertEquals(emptySet<String>(), HistoryLookAlikes.find(bait, null, emptyMap()).keys)
    }

    @Test fun `history leaves permissions and calls alone`() {
        val items = listOf(
            Activity("0x1", 1, Activity.Kind.Called(fakeAnna)),
            Activity("0x2", 2, Activity.Kind.Received(realUsdc, anna)),
        )
        assertEquals(emptySet<String>(), HistoryLookAlikes.find(items, null, emptyMap()).keys)
    }

    /** The quick search over a whole history says exactly what comparing with every address would. */
    @Test
    fun theHistorySearchAgreesWithComparingEveryone() {
        val random = kotlin.random.Random(7)
        // Few different ends, so many addresses are alike in one way or another.
        fun address(): EvmAddress {
            fun part(length: Int) = (1..length).map { "01"[random.nextInt(2)] }.joinToString("")
            return EvmAddress.fromAnyCase("0x" + part(6) + (1..28).map { "0123456789abcdef"[random.nextInt(16)] }.joinToString("") + part(6))
        }
        val people = List(40) { address() }
        val items = List(300) { i ->
            val money = Money(Usdc.ERC20_ADDRESS, Asset.USDC.takeIf { random.nextInt(4) > 0 }, "USDC", null)
            val who = people[random.nextInt(people.size)]
            Activity("0x$i", i.toLong(), if (random.nextBoolean()) Activity.Kind.Sent(money, who) else Activity.Kind.Received(money, who), failed = random.nextInt(5) == 0)
        }
        val contacts = people.take(4).associateWith { it.checksummed.take(8) }
        val known = contacts.map { KnownAddress(it.key, KnownAddress.Source.Contact(it.value)) } + KnownAddress(people[5], KnownAddress.Source.Own) + LookAlikes.fromHistory(items)
        val expected = items.mapNotNull { item -> LookAlikes.find(item.counterparty, known)?.let { item.id to it } }.toMap()
        assertTrue(expected.size > 20)
        assertEquals(expected, HistoryLookAlikes.find(items, people[5], contacts))
    }
}
