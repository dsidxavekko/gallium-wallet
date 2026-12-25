package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.crypto.EvmAddress
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The history as a table for a spreadsheet: one line per entry, newest first, amounts exact and with a dot, times with
 * their offset. The headings are English whatever the app's language, so every export reads the same. Pure.
 */
internal object HistoryCsv {
    private val HEADINGS = listOf("Date", "Type", "Amount", "Currency", "Name", "Address", "Network fee (USDC)", "Status", "Transaction")

    fun build(items: List<Activity>, names: Map<EvmAddress, String>, zone: ZoneId): String = buildString {
        // Tells spreadsheets that the text is UTF-8.
        append('\uFEFF')
        append(HEADINGS.joinToString(",")).append("\r\n")
        for (activity in items) append(row(activity, names, zone).joinToString(",", transform = ::cell)).append("\r\n")
    }

    private fun row(activity: Activity, names: Map<EvmAddress, String>, zone: ZoneId): List<String> {
        val money = moneyOf(activity)
        val unlimited = (activity.kind as? Activity.Kind.Approved)?.unlimited == true
        return listOf(
            DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochSecond(activity.timestamp).atZone(zone)),
            type(activity.kind),
            if (unlimited) "unlimited" else money?.amount?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty(),
            // Another token can call itself "USDC": only Circle's own contracts go by their name.
            money?.let { it.asset?.symbol ?: "Unknown token ${it.token.checksummed}" }.orEmpty(),
            names[activity.counterparty].orEmpty(),
            activity.counterparty.checksummed.takeIf { activity.counterparty != Activity.NO_CONTRACT }.orEmpty(),
            activity.fee?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty(),
            if (activity.failed) "Failed" else "Done",
            activity.hash,
        )
    }

    private fun type(kind: Activity.Kind): String = when (kind) {
        is Activity.Kind.Sent -> "Sent"
        is Activity.Kind.Received -> "Received"
        is Activity.Kind.Taken -> "Taken"
        is Activity.Kind.Approved -> "Permission given"
        is Activity.Kind.Revoked -> "Permission removed"
        is Activity.Kind.Called -> "App used"
        is Activity.Kind.Created -> "Contract created"
    }

    /**
     * Quoted when needed. A name is somebody's text (contracts name themselves): one that begins like a formula gets an
     * apostrophe, so opening the file can't run anything.
     */
    private fun cell(text: String): String {
        val safe = if (text.isNotEmpty() && text[0] in FORMULA_STARTS) "'$text" else text
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    private const val FORMULA_STARTS = "=+-@\t\r"
}
