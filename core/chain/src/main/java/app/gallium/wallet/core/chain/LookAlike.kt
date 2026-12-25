package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress

/** An address the user already knows, and how they know it. */
data class KnownAddress(val address: EvmAddress, val source: Source) {
    sealed interface Source {
        data class Contact(val name: String) : Source

        data object Own : Source

        /** The wallet sent something there. */
        data object SentTo : Source

        /** It sent the wallet real USDC / EURC / USYC (not an unknown token). */
        data object ReceivedFrom : Source

        /** Contacts, the own address and past recipients: the user chose these. Senders didn't need the user. */
        val trusted: Boolean get() = this !is ReceivedFrom
    }
}

/** [target] matches [known] in its first [lead] and last [trail] hex characters, but is a different address. */
data class LookAlike(val target: EvmAddress, val known: KnownAddress, val lead: Int, val trail: Int)

/**
 * Address poisoning: a scammer makes an address with the same start and end as one you use (cheap to generate)
 * and sends you a tiny or fake transfer from it, hoping you copy it from history next time. Wallets show
 * addresses as "0x1234…abcd", so the start and the end are exactly what people check.
 */
object LookAlikes {
    /** Same first and last [MIN_BOTH] characters: a random address does that once in ~16 million. */
    const val MIN_BOTH = 3

    /** Or one end alone this long (some wallets show only the start or only the end). */
    const val MIN_ONE_END = 6

    /**
     * The known address [target] most likely imitates, or null. Contacts first, then the own address, then past
     * recipients, then senders; within a kind, the longest match. If [target] itself is one the user chose
     * (a contact or a past recipient), it is compared only with other chosen ones: a scammer's look-alike
     * of it that once sent money shouldn't make the real address look suspicious.
     */
    fun find(target: EvmAddress, known: Collection<KnownAddress>): LookAlike? {
        val targetTrusted = known.any { it.address == target && it.source.trusted }
        return known.asSequence()
            .filter { it.address != target && (!targetTrusted || it.source.trusted) }
            .mapNotNull { compare(target, it) }
            .minWithOrNull(compareBy<LookAlike> { rank(it.known.source) }.thenByDescending { it.lead + it.trail })
    }

    /** What two alike addresses have at least one of in common (see [compare]): both short ends, or one long end. */
    internal fun ends(address: EvmAddress): List<String> {
        val hex = address.checksummed.substring(2).lowercase()
        return listOf(
            "b" + hex.take(MIN_BOTH) + hex.takeLast(MIN_BOTH),
            "s" + hex.take(MIN_ONE_END),
            "e" + hex.takeLast(MIN_ONE_END),
        )
    }

    /** [target] vs one known address; null if they are the same or not alike. */
    fun compare(target: EvmAddress, known: KnownAddress): LookAlike? {
        val a = target.checksummed.substring(2).lowercase()
        val b = known.address.checksummed.substring(2).lowercase()
        if (a == b) return null
        val lead = a.zip(b).takeWhile { (x, y) -> x == y }.size
        val trail = a.reversed().zip(b.reversed()).takeWhile { (x, y) -> x == y }.size
        val alike = (lead >= MIN_BOTH && trail >= MIN_BOTH) || lead >= MIN_ONE_END || trail >= MIN_ONE_END
        return if (alike) LookAlike(target, known, lead, trail) else null
    }

    /**
     * Known addresses from history: past recipients of successful sends, and senders of Circle's own tokens.
     * Unknown tokens ("USDC" from a look-alike contract) are the bait itself, so their senders don't count.
     * Zero transfers are already gone from history ([HistoryBuilder]).
     */
    fun fromHistory(items: List<Activity>): List<KnownAddress> = items.mapNotNull { item ->
        when (val kind = item.kind) {
            is Activity.Kind.Sent -> if (item.failed) null else KnownAddress(kind.to, KnownAddress.Source.SentTo)
            is Activity.Kind.Received -> if (kind.money.asset == null) null else KnownAddress(kind.from, KnownAddress.Source.ReceivedFrom)
            else -> null
        }
    }

    private fun rank(source: KnownAddress.Source): Int = when (source) {
        is KnownAddress.Source.Contact -> 0
        KnownAddress.Source.Own -> 1
        KnownAddress.Source.SentTo -> 2
        KnownAddress.Source.ReceivedFrom -> 3
    }
}

/**
 * Which history entries come from an address that imitates one the person knows: by [Activity.id]. This is the
 * address-poisoning bait itself (a fake "USDC" "sent" from a twin of the person's own or a friend's address), so it is
 * marked in the list and kept off the home screen. Only sends and receipts count; an app that was given a permission
 * is not a person to copy an address of.
 */
object HistoryLookAlikes {
    fun find(
        items: List<Activity>,
        own: EvmAddress?,
        contacts: Map<EvmAddress, String>,
        /** Addresses sent to in the past, also those no longer among [items]. */
        recipients: Collection<EvmAddress> = emptyList(),
    ): Map<String, LookAlike> {
        val known = buildList {
            contacts.forEach { (address, name) -> add(KnownAddress(address, KnownAddress.Source.Contact(name))) }
            own?.let { add(KnownAddress(it, KnownAddress.Source.Own)) }
            recipients.forEach { add(KnownAddress(it, KnownAddress.Source.SentTo)) }
            addAll(LookAlikes.fromHistory(items))
        }
        // Comparing everyone with everyone takes seconds for a long history. Two addresses can only be alike if they share
        // one of these ends, so each one is compared with those that do (in the same order as in the whole list).
        val distinct = known.distinct()
        val byEnds = HashMap<String, MutableList<Int>>()
        distinct.forEachIndexed { index, one -> LookAlikes.ends(one.address).forEach { byEnds.getOrPut(it) { ArrayList() } += index } }
        val answers = HashMap<EvmAddress, LookAlike?>()
        val found = LinkedHashMap<String, LookAlike>()
        for (item in items) {
            if (item.kind !is Activity.Kind.Sent && item.kind !is Activity.Kind.Received) continue
            val alike = answers.getOrPut(item.counterparty) {
                val near = LookAlikes.ends(item.counterparty).flatMapTo(java.util.TreeSet<Int>()) { byEnds[it].orEmpty() }
                LookAlikes.find(item.counterparty, near.map(distinct::get))
            }
            alike?.let { found.putIfAbsent(item.id, it) }
        }
        return found
    }
}
