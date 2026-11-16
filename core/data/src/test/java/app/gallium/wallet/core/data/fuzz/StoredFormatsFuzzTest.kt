package app.gallium.wallet.core.data.fuzz

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactCodec
import app.gallium.wallet.core.data.ContactRules
import app.gallium.wallet.core.data.DataStoreIncomingStore
import app.gallium.wallet.core.data.DataStoreWatchStore
import app.gallium.wallet.core.data.DeviceTime
import app.gallium.wallet.core.data.PermissionKey
import app.gallium.wallet.core.data.PinAttemptPolicy
import app.gallium.wallet.core.data.PinAttempts
import app.gallium.wallet.core.data.PinRules
import app.gallium.wallet.core.fuzz.Fuzz
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files the app wrote itself can still come back damaged. Reading them must never crash or let junk in. */
class StoredFormatsFuzzTest {

    @Test
    fun contactFilesWithAnyBytesAreReadWithoutCrashing() = Fuzz.run("contact-codec-random") { random ->
        val contacts = ContactCodec.decode(Fuzz.bytes(random, 300))
        assertTrue(contacts.all { ContactRules.clean(it.name) == it.name })
    }

    @Test
    fun damagedContactFilesKeepWhatIsStillGood() = Fuzz.run("contact-codec-mutated") { random ->
        val address = EvmAddress.fromAnyCase("0x" + random.nextBytes(20).joinToString("") { "%02x".format(it) })
        val good = Contact("Anna K", address, 1_000L)
        val other = Contact("Mom", EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25"), 0L)
        val file = String(ContactCodec.encode(listOf(other, good)))
        // Damage only the second line: the first contact must always come through.
        val firstLine = file.substringBefore('\n')
        val damaged = firstLine + "\n" + Fuzz.mutate(random, file.substringAfter('\n'))
        val read = ContactCodec.decode(damaged.encodeToByteArray())
        assertTrue(other in read)
        assertTrue(read.all { ContactRules.clean(it.name) == it.name })
    }

    @Test
    fun contactNamesThatBreakTheRulesAreNotLoaded() {
        val address = "0x58A57ed9d8d624cBD12e2C467D34787555bB1b25"
        fun line(name: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(name.encodeToByteArray()) + " $address 0"
        for (bad in listOf("", "   ", "x".repeat(ContactRules.MAX_NAME + 1), "bell\u0007", "esc\u001b[0m")) {
            assertEquals("'$bad' must be skipped", emptyList<Contact>(), ContactCodec.decode(line(bad).encodeToByteArray()))
        }
    }

    @Test
    fun storedBalancesWithAnyTextAreReadOrDropped() = Fuzz.run("incoming-store-decode") { random ->
        val text = if (random.nextBoolean()) Fuzz.text(random, 80) else Fuzz.mutate(random, "USDC:123,EURC:45,USYC:0")
        val balances = DataStoreIncomingStore.decode(text) ?: return@run
        assertTrue(balances.values.all { it.units.signum() >= 0 && it.units.bitLength() <= 256 })
    }

    private val usdcToken = "0x3600000000000000000000000000000000000000"
    private val spender = "0x70997970C51812dc3A010C7d01b50e0d17dc79C8"

    @Test
    fun storedPermissionsWithAnyTextAreReadOrDropped() = Fuzz.run("watch-permissions-decode") { random ->
        val text = if (random.nextBoolean()) Fuzz.text(random, 160) else Fuzz.mutate(random, "$usdcToken:$spender:U,$spender:$usdcToken:L")
        val permissions = DataStoreWatchStore.decodePermissions(text) ?: return@run
        // Whatever came through is a proper address pair and survives being written again.
        assertEquals(permissions, DataStoreWatchStore.decodePermissions(DataStoreWatchStore.encodePermissions(permissions)))
    }

    @Test
    fun permissionsRoundTripInAnyOrderAndWhenEmpty() = Fuzz.run("watch-permissions-roundtrip") { random ->
        val permissions = (0 until random.nextInt(0, 6)).map {
            fun address() = EvmAddress.fromAnyCase("0x" + random.nextBytes(20).joinToString("") { b -> "%02x".format(b) })
            PermissionKey(address(), address(), random.nextBoolean())
        }.toSet()
        assertEquals(permissions, DataStoreWatchStore.decodePermissions(DataStoreWatchStore.encodePermissions(permissions)))
    }

    @Test
    fun storedNonceWithAnyTextIsReadOrDropped() = Fuzz.run("watch-nonce-decode") { random ->
        val text = if (random.nextBoolean()) Fuzz.text(random, 30, "0123456789-+ x") else Fuzz.mutate(random, "18446744073709551615")
        val nonce = DataStoreWatchStore.decodeNonce(text) ?: return@run
        assertTrue(nonce.signum() >= 0 && nonce.bitLength() <= 64)
    }

    @Test
    fun aPinIsWellFormedOnlyWithSixAsciiDigits() = Fuzz.run("pin-rules") { random ->
        val pin = Fuzz.text(random, 8, "0123456789٣１abc ").toCharArray()
        assertEquals(pin.size == 6 && pin.all { it in '0'..'9' }, PinRules.isWellFormed(pin))
        if (!PinRules.isWellFormed(pin)) assertTrue("a malformed PIN counts as weak", PinRules.isWeak(pin))
    }

    @Test
    fun everySixDigitPinIsWeakExactlyWhenItIsARepeatOrARunOrAPatternOrADate() {
        val weak = mutableSetOf<String>()
        for (n in 0..999_999) {
            val pin = n.toString().padStart(6, '0')
            if (PinRules.isWeak(pin.toCharArray())) weak += pin
        }
        val digits = "0123456789"
        val pairs = digits.flatMap { a -> digits.map { b -> "$a$b".repeat(3) } }
        val triples = digits.flatMap { a -> digits.flatMap { b -> digits.map { c -> "$a$b$c".repeat(2) } } }
        val doubled = digits.flatMap { a -> digits.flatMap { b -> digits.map { c -> "$a$a$b$b$c$c" } } }
        // Every real calendar day, counting 29 February (the two-digit year could be a leap year), from the calendar
        // itself rather than from the rule's own arithmetic.
        val days = (1..12).flatMap { month -> (1..java.time.YearMonth.of(2000, month).lengthOfMonth()).map { day -> month to day } }
        fun two(n: Int) = n.toString().padStart(2, '0')
        val dates = buildList {
            for ((month, day) in days) {
                for (year in 0..99) {
                    add(two(day) + two(month) + two(year)) // DDMMYY
                    add(two(month) + two(day) + two(year)) // MMDDYY
                    add(two(year) + two(month) + two(day)) // YYMMDD
                }
            }
            for (month in 1..12) {
                for (year in 1900..2100) {
                    add(two(month) + year) // MMYYYY
                    add(year.toString() + two(month)) // YYYYMM
                }
            }
        }
        val expected = (digits.windowed(6) + "9876543210".windowed(6) + pairs + triples + doubled + dates).toSet()
        assertEquals(expected, weak)
    }

    @Test
    fun theWrongPinPauseNeverShrinksAndNeverExceedsAnHour() = Fuzz.run("pin-attempts") { random ->
        val failures = random.nextInt(0, 40)
        val wall = random.nextLong(0, 4_000_000_000_000L)
        val elapsed = random.nextLong(0, 4_000_000_000L)
        val last = DeviceTime(wall, elapsed, random.nextInt(0, 3))
        val now = DeviceTime(
            // Time may jump around: a person can set the clock back, and the phone reboots.
            wall + random.nextLong(-2_000_000_000_000L, 2_000_000_000_000L),
            elapsed + random.nextLong(-1_000_000L, 4_000_000_000L),
            random.nextInt(0, 3),
        )
        val attempts = PinAttempts(failures, last)
        val remaining = PinAttemptPolicy.remainingLockout(attempts, now)
        assertTrue("remaining $remaining", remaining in 0..PinAttemptPolicy.delayAfter(failures))
        assertTrue(PinAttemptPolicy.delayAfter(failures + 1) >= PinAttemptPolicy.delayAfter(failures))
        assertTrue(PinAttemptPolicy.delayAfter(failures) <= 60 * 60_000L)
        if (failures < PinAttemptPolicy.FREE_ATTEMPTS) assertEquals(0L, remaining)
        // Going back in time inside one boot must not shorten the wait.
        if (last.bootCount == now.bootCount && now.elapsedMillis < last.elapsedMillis) {
            assertEquals(PinAttemptPolicy.delayAfter(failures), remaining)
        }
        assertFalse(remaining < 0)
    }
}
