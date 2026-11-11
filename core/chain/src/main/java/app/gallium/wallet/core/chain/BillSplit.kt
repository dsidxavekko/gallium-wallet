package app.gallium.wallet.core.chain

import java.math.BigInteger

/**
 * Splits a bill between friends. Pure arithmetic on [TokenAmount] units: nothing is rounded up, and the
 * parts always add up to the total exactly.
 *
 * Each friend either has a [fixed] amount (typed by hand) or takes an equal part of what is left. Equal parts
 * are cut down to whole cents, so nobody is asked for "$13.333333"; the few cents that don't divide stay with
 * the person who paid the bill.
 */
object BillSplit {

    /** [friends] in the order given; [mine] is what the person who paid covers themselves (never asked from anyone). */
    data class Parts(val friends: List<TokenAmount>, val mine: TokenAmount)

    /**
     * @param fixed one entry per friend: a typed amount, or null for "an equal part of the rest".
     * @param includeMe whether the person splitting takes an equal part too.
     * @return null when it can't be split: nobody to ask, the typed amounts are more than the total,
     * or somebody would be asked for nothing.
     */
    fun split(total: TokenAmount, fixed: List<TokenAmount?>, includeMe: Boolean): Parts? {
        if (fixed.isEmpty() || total.isZero) return null
        if (fixed.any { it != null && (it.decimals != total.decimals || it.isZero) }) return null
        val typed = fixed.filterNotNull().fold(BigInteger.ZERO) { sum, amount -> sum + amount.units }
        val rest = total.units - typed
        if (rest.signum() < 0) return null

        val equalFriends = fixed.count { it == null }
        val equalParts = equalFriends + if (includeMe) 1 else 0
        val each = if (equalParts == 0) BigInteger.ZERO else wholeCents(rest / BigInteger.valueOf(equalParts.toLong()), total.decimals)
        if (equalFriends > 0 && each.signum() == 0) return null

        val friends = fixed.map { it ?: TokenAmount(each, total.decimals) }
        val asked = friends.fold(BigInteger.ZERO) { sum, amount -> sum + amount.units }
        return Parts(friends, TokenAmount(total.units - asked, total.decimals))
    }

    /** Cuts [units] down to a whole number of cents (amounts with fewer than 2 decimals are left as they are). */
    private fun wholeCents(units: BigInteger, decimals: Int): BigInteger {
        if (decimals <= CENT_DECIMALS) return units
        val cent = BigInteger.TEN.pow(decimals - CENT_DECIMALS)
        return units - units.mod(cent)
    }

    private const val CENT_DECIMALS = 2
}
