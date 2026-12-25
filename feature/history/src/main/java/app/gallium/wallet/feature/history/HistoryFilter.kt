package app.gallium.wallet.feature.history

import app.gallium.wallet.core.chain.Activity
import app.gallium.wallet.core.chain.AssetFormat
import app.gallium.wallet.core.chain.Money
import app.gallium.wallet.core.crypto.EvmAddress

/** Which entries of the history are shown. Pure. */
data class HistoryFilter(val query: String = "", val direction: Direction = Direction.All) {
    enum class Direction { All, Sent, Received }

    val isActive: Boolean get() = query.isNotBlank() || direction != Direction.All

    /** Every word of [query] must be found in a name, an address, a token or an amount ("anna 20", "eurc"). */
    fun apply(items: List<Activity>, names: Map<EvmAddress, String>): List<Activity> {
        if (!isActive) return items
        val words = query.lowercase().split(' ').filter { it.isNotEmpty() }
        return items.filter { activity ->
            val matches = when (direction) {
                Direction.All -> true
                Direction.Sent -> activity.kind is Activity.Kind.Sent
                Direction.Received -> activity.kind is Activity.Kind.Received
            }
            matches && (words.isEmpty() || searchText(activity, names).let { text -> words.all { it in text } })
        }
    }

    private fun searchText(activity: Activity, names: Map<EvmAddress, String>): String {
        val money = moneyOf(activity)
        return listOfNotNull(
            names[activity.counterparty],
            activity.counterparty.checksummed,
            money?.symbol,
            money?.asset?.symbol,
            money?.amount?.toBigDecimal()?.toPlainString(),
            money?.asset?.let { asset -> money.amount?.let { AssetFormat.amount(asset, it) } },
        ).joinToString("\n").lowercase()
    }
}

/** The money an entry is about, if any. */
internal fun moneyOf(activity: Activity): Money? = when (val kind = activity.kind) {
    is Activity.Kind.Sent -> kind.money
    is Activity.Kind.Received -> kind.money
    is Activity.Kind.Taken -> kind.money
    is Activity.Kind.Approved -> kind.token
    is Activity.Kind.Revoked -> kind.token
    is Activity.Kind.Called -> kind.money
    is Activity.Kind.Created -> kind.money
}
