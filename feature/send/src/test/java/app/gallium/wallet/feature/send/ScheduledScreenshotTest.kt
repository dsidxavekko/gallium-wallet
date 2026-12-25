package app.gallium.wallet.feature.send

import app.gallium.wallet.core.data.Repeat
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.ScheduledTransfer
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.SCREENSHOT_CLOCK
import app.gallium.wallet.core.screenshot.captureThemes
import java.math.BigInteger
import java.time.Instant
import java.util.TimeZone
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ScheduledScreenshotTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val stranger = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val now = SCREENSHOT_CLOCK.millis()
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private fun usdc(dollars: Long) = TokenAmount(BigInteger.valueOf(dollars).multiply(BigInteger.TEN.pow(18)), 18)

    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    private fun transfer(id: String, to: EvmAddress, amount: TokenAmount, asset: Asset, at: Long) =
        ScheduledTransfer(id, 5042002, asset, to, amount, at)

    private val items = listOf(
        // Due already: "Ready to send".
        ScheduledItem(transfer("a", anna, usdc(25), Asset.USDC, now - 3_600_000), "Anna"),
        ScheduledItem(transfer("b", anna, TokenAmount(BigInteger.valueOf(120_000_000), 6), Asset.EURC, at("2026-11-02T09:00:00Z")), "Anna"),
        ScheduledItem(transfer("c", stranger, usdc(500), Asset.USDC, at("2026-12-01T12:30:00Z")), null),
    )

    @Test
    fun list() = captureThemes("scheduled_list") {
        ScheduledScreen(items, nowMillis = now, onBack = {}, onSendNow = {}, onCancel = {})
    }

    @Test
    fun empty() = captureThemes("scheduled_empty") {
        ScheduledScreen(emptyList(), nowMillis = now, onBack = {}, onSendNow = {}, onCancel = {})
    }

    @Test
    fun savedWithReminders() = captureThemes("send_scheduled") {
        ScheduledStep(SendStep.Scheduled(usdc(25), Asset.USDC, anna, "Anna", at("2026-11-02T09:00:00Z"), remindersOn = true), onClose = {})
    }

    @Test
    fun savedWithNotificationsOff() = captureThemes("send_scheduled_no_reminders") {
        ScheduledStep(SendStep.Scheduled(usdc(500), Asset.USDC, stranger, null, at("2026-12-01T12:30:00Z"), remindersOn = false), onClose = {})
    }

    @Test
    fun repeating() = captureThemes("scheduled_repeating") {
        ScheduledStep(
            SendStep.Scheduled(usdc(25), Asset.USDC, anna, "Anna", at("2026-11-02T09:00:00Z"), remindersOn = true, repeat = Repeat.Monthly(2)),
            onClose = {},
        )
    }

    @Test
    fun howOften() = captureThemes("schedule_repeat") { ScheduleRepeatDialog(day = 2, onPicked = {}, onBack = {}, onDismiss = {}) }
}
