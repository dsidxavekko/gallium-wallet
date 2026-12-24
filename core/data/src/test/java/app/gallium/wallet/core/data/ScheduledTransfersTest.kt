package app.gallium.wallet.core.data

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.file.Files
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduledTransfersTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val mom = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val dir: File = Files.createTempDirectory("scheduled").toFile()
    private val file = File(dir, "scheduled.enc")

    private object XorSealer : Sealer {
        override fun seal(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private fun TestScope.store() = FileScheduledTransfers(file, XorSealer, StandardTestDispatcher(testScheduler))

    private fun usdc(units: String) = TokenAmount(BigInteger(units), Asset.USDC.decimals)
    private val dollars25 = usdc("25000000000000000000")

    private fun transfer(id: String, at: Long, to: EvmAddress = anna, amount: TokenAmount = dollars25, asset: Asset = Asset.USDC) =
        ScheduledTransfer(id, chainId = 5042002, asset = asset, to = to, amount = amount, at = at)

    @Test
    fun addsAndFindsATransfer() = runTest {
        val store = store()
        store.add(transfer("a1", at = 1_000))
        advanceUntilIdle()
        assertEquals(transfer("a1", at = 1_000), store.get("a1"))
        assertNull(store.get("nope"))
    }

    @Test
    fun getWaitsForTheFileToBeRead() = runTest {
        store().add(transfer("a1", at = 1_000))
        advanceUntilIdle()
        // A fresh store (a new process) reads the saved file; get() must not answer before that.
        val reopened = store()
        assertEquals(transfer("a1", at = 1_000), reopened.get("a1"))
    }

    @Test
    fun aFileThatCannotBeReadIsNotAMissingTransfer() = runTest {
        store().add(transfer("a1", at = 1_000))
        advanceUntilIdle()
        var broken = true
        val flaky = object : Sealer by XorSealer {
            override fun open(sealed: ByteArray) = if (broken) error("keystore is busy") else XorSealer.open(sealed)
        }
        val reopened = FileScheduledTransfers(file, flaky, StandardTestDispatcher(testScheduler))

        assertTrue(runCatching { reopened.get("a1") }.exceptionOrNull() is IOException)
        broken = false
        assertEquals(transfer("a1", at = 1_000), reopened.get("a1"))
    }

    @Test
    fun soonestComesFirst() = runTest {
        val store = store()
        store.add(transfer("late", at = 9_000))
        store.add(transfer("early", at = 1_000, to = mom))
        advanceUntilIdle()
        assertEquals(listOf("early", "late"), store.transfers.value.map { it.id })
    }

    @Test
    fun removesOnlyThatTransfer() = runTest {
        val store = store()
        store.add(transfer("a", at = 1))
        store.add(transfer("b", at = 2))
        store.remove("a")
        advanceUntilIdle()
        assertEquals(listOf("b"), store.transfers.value.map { it.id })
        // Removing something that isn't there changes nothing.
        store.remove("zzz")
        assertEquals(listOf("b"), store.transfers.value.map { it.id })
    }

    @Test
    fun addingTheSameIdReplaces() = runTest {
        val store = store()
        store.add(transfer("a", at = 1))
        store.add(transfer("a", at = 5, to = mom))
        advanceUntilIdle()
        assertEquals(listOf(transfer("a", at = 5, to = mom)), store.transfers.value)
    }

    @Test
    fun tokensKeepTheirOwnDecimals() = runTest {
        val store = store()
        val euros = TokenAmount(BigInteger.valueOf(12_500_000), Asset.EURC.decimals)
        store.add(transfer("e", at = 1, amount = euros, asset = Asset.EURC))
        advanceUntilIdle()
        assertEquals(euros, store.get("e")!!.amount)
    }

    @Test
    fun nothingIsStoredAsPlainText() = runTest {
        store().add(transfer("a1", at = 1_000))
        advanceUntilIdle()
        assertFalse(file.readBytes().decodeToString().contains(anna.checksummed))
    }

    @Test
    fun aDamagedFileGivesAnEmptyList() = runTest {
        file.writeBytes(byteArrayOf(1, 2, 3))
        val store = store()
        advanceUntilIdle()
        assertEquals(emptyList<ScheduledTransfer>(), store.transfers.value)
        // And it still works afterwards.
        store.add(transfer("a", at = 1))
        assertEquals(1, store.transfers.value.size)
    }

    @Test
    fun codecSkipsLinesItCannotReadAndKeepsTheGoodOnes() {
        val good = transfer("a1", at = 1_000)
        val text = listOf(
            ScheduledCodec.encode(listOf(good)).decodeToString(),
            "bad line",
            "x USDC 0xnotanaddress 1 5042002 5",
            "a2 BTC ${anna.checksummed} 1 5042002 5",
            "a3 USDC ${anna.checksummed} -1 5042002 5",
            "a4 USDC ${anna.checksummed} 1 0 5",
            "a5 USDC ${anna.checksummed} 1 5042002 -5",
            "bad/id USDC ${anna.checksummed} 1 5042002 5",
            // One more than fits in uint256.
            "a6 USDC ${anna.checksummed} ${BigInteger.ONE.shiftLeft(256)} 5042002 5",
        ).joinToString("\n")
        assertEquals(listOf(good), ScheduledCodec.decode(text.encodeToByteArray()))
    }

    @Test
    fun oneMoreThanTheFileHoldsIsRefusedNotLostLater() = runTest {
        val store = store()
        repeat(ScheduledCodec.MAX_LINES) { store.add(transfer("t$it", at = it.toLong())) }
        // Moving an existing one to another time still works.
        store.add(transfer("t0", at = 5_000))
        assertEquals(true, runCatching { store.add(transfer("new", at = 1)) }.isFailure)
        val reopened = store()
        reopened.awaitLoaded()
        assertEquals(ScheduledCodec.MAX_LINES, reopened.transfers.value.size)
        assertEquals(5_000L, reopened.get("t0")?.at)
        assertNull(reopened.get("new"))
    }

    @Test
    fun codecRoundTrips() {
        val all = listOf(transfer("a", 1), transfer("b", 2, mom, usdc("1")), transfer("c", 3, anna, TokenAmount(BigInteger.TEN, 6), Asset.USYC))
        assertEquals(all, ScheduledCodec.decode(ScheduledCodec.encode(all)))
    }
}
