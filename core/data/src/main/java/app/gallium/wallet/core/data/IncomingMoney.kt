package app.gallium.wallet.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.TokenAmount
import java.math.BigDecimal
import java.math.BigInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Money that showed up in the wallet since the last look. [exact] is false when the app itself sent something in the
 * meantime: the amount is then only what the balance grew by overall (a payment out may hide part of it), so the
 * notification says money came without naming a figure.
 */
data class Received(val asset: Asset, val amount: TokenAmount, val exact: Boolean = true)

/**
 * What one look found about incoming money. [received] is what to announce. [after] is the new baseline once the
 * announcement reached the person; [undelivered] is the baseline to keep when it could not be shown (no permission,
 * a muted channel): the announced assets keep their old value, so the next look still has them in its difference.
 */
data class IncomingLook(
    val received: List<Received>,
    val after: Map<Asset, TokenAmount>,
    val undelivered: Map<Asset, TokenAmount>,
)

/**
 * Tells which assets grew between two looks at the wallet. Pure, so the rules are easy to test.
 *
 * Growth below [MIN_AMOUNT] is ignored: address-poisoning dust ("0.000001") must not buzz the phone.
 * Only Circle's own assets are tracked — a junk token can't make a notification.
 */
object IncomingMoney {
    /** One cent / one cent of a euro / 0.01 USYC. */
    const val MIN_AMOUNT = "0.01"

    /** The assets the app's own swap trades: one goes down, the other goes up. */
    private val SWAPPED = setOf(Asset.USDC, Asset.EURC)

    /** [previous] is null on the very first look: there is nothing to compare with, so nothing is reported. */
    fun detect(previous: Map<Asset, TokenAmount>?, current: Map<Asset, TokenAmount>): List<Received> =
        look(previous, appSentSince = false, current).received

    /**
     * Compares [current] with what the person already knows about ([previous]: what Home showed them or what was
     * announced last). [appSentSince] says the app sent a transaction after [previous] was taken: balances then also
     * moved because of the person's own payment, swap or fee. An asset that grew while the other swapped asset fell
     * by a comparable amount is taken for the app's own swap and stays quiet; any other growth is still announced, as
     * [Received.exact] false. (A network fee alone makes USDC fall a little after any payment, which is no swap.)
     */
    fun look(previous: Map<Asset, TokenAmount>?, appSentSince: Boolean, current: Map<Asset, TokenAmount>): IncomingLook {
        if (previous == null) return IncomingLook(emptyList(), current, current)
        val received = mutableListOf<Received>()
        val undelivered = current.toMutableMap()
        for (asset in Asset.entries) {
            val now = current[asset] ?: continue
            val before = previous[asset]?.units ?: BigInteger.ZERO
            val grew = now.units - before
            val min = checkNotNull(asset.parse(MIN_AMOUNT)).units
            if (grew < min) continue
            val amount = TokenAmount(grew, asset.decimals)
            if (appSentSince && asset in SWAPPED && swapExplains(asset, amount, previous, current)) continue
            received += Received(asset, amount, exact = !appSentSince)
            val kept = previous[asset]
            if (kept != null) undelivered[asset] = kept else undelivered.remove(asset)
        }
        return IncomingLook(received, current, undelivered)
    }

    /**
     * Whether the other swapped asset fell by about what [bought] grew: the dollar and the euro are close enough that
     * neither side of a swap is more than half as much again as the other.
     */
    private fun swapExplains(
        asset: Asset,
        bought: TokenAmount,
        previous: Map<Asset, TokenAmount>,
        current: Map<Asset, TokenAmount>,
    ): Boolean = SWAPPED.any { other ->
        val before = previous[other]
        val now = current[other]
        if (other == asset || before == null || now == null) return@any false
        val paid = before.toBigDecimal() - now.toBigDecimal()
        val got = bought.toBigDecimal()
        paid * TWO <= got * THREE && got * TWO <= paid * THREE
    }

    private val TWO = BigDecimal(2)
    private val THREE = BigDecimal(3)
}

/**
 * What the watcher remembers between looks, for one network and one wallet.
 *
 * Two baselines are kept on purpose. [balances] is the raw previous look, for [SuspiciousActivity]. [announced] is
 * what the person has been told about or shown on Home, for [IncomingMoney]; a look that stays quiet on purpose never
 * moves it past money that nobody was told about.
 */
data class IncomingSnapshot(
    /** The balances at the previous look; null before the first one. */
    val balances: Map<Asset, TokenAmount>?,
    /** What the person last saw on Home or was last told about; null before the first look. */
    val announced: Map<Asset, TokenAmount>? = null,
    /** How many payments this app had sent when [announced] was taken (see [WatchStore.ownSent]). */
    val announcedOwnSent: Long = 0L,
    /** How many times the person opened or left the app on this network. A count, not a time: clocks can go back. */
    val uses: Long = 0L,
    /** [uses] at the previous look; null if that look was made by an older version of the app. */
    val usesAtLook: Long? = null,
)

/** Reads and writes go to the given wallet's store, never to whichever wallet happens to be open by then. */
interface IncomingStore {
    suspend fun read(profile: WalletProfile): IncomingSnapshot

    /** The raw look ([IncomingSnapshot.balances]) and the use count it was taken at. */
    suspend fun saveLook(profile: WalletProfile, balances: Map<Asset, TokenAmount>, uses: Long)

    /**
     * The person was told about, or shown on Home, [balances] while the app had sent [ownSent] payments. When the app
     * was used between two looks, money is compared with these: the look the app tries to start when it is closed may
     * never run (closing from Recents kills the process within milliseconds), and money that came after the person
     * last looked would otherwise never be announced.
     */
    suspend fun saveAnnounced(profile: WalletProfile, balances: Map<Asset, TokenAmount>, ownSent: Long)

    /** The person opened or left the app. */
    suspend fun markUsed(profile: WalletProfile)

    /** Forget everything (alerts turned off): the next look starts from scratch and reports nothing. */
    suspend fun clear(profile: WalletProfile)
}

/** One set of balances per network (testnet money must never be compared with mainnet money) and per wallet profile. */
@Singleton
class DataStoreIncomingStore @Inject constructor(
    private val stores: ProfileDataStores,
    network: ArcNetwork,
) : IncomingStore {
    private val balancesKey = stringPreferencesKey("balances_${network.chainId}")
    private val announcedKey = stringPreferencesKey("announced_${network.chainId}")
    private val announcedOwnSentKey = longPreferencesKey("announced_sent_${network.chainId}")
    private val usesKey = longPreferencesKey("uses_${network.chainId}")
    private val usesAtLookKey = longPreferencesKey("uses_at_look_${network.chainId}")

    override suspend fun read(profile: WalletProfile): IncomingSnapshot {
        val prefs = stores.store(STORE, profile).data.first()
        return IncomingSnapshot(
            balances = prefs[balancesKey]?.let(::decode),
            announced = prefs[announcedKey]?.let(::decode),
            announcedOwnSent = prefs[announcedOwnSentKey] ?: 0L,
            uses = prefs[usesKey] ?: 0L,
            usesAtLook = prefs[usesAtLookKey],
        )
    }

    override suspend fun saveLook(profile: WalletProfile, balances: Map<Asset, TokenAmount>, uses: Long) {
        stores.store(STORE, profile).edit {
            it[balancesKey] = encode(balances)
            it[usesAtLookKey] = uses
        }
    }

    override suspend fun saveAnnounced(profile: WalletProfile, balances: Map<Asset, TokenAmount>, ownSent: Long) {
        stores.store(STORE, profile).edit {
            it[announcedKey] = encode(balances)
            it[announcedOwnSentKey] = ownSent
        }
    }

    override suspend fun markUsed(profile: WalletProfile) {
        stores.store(STORE, profile).edit { it[usesKey] = (it[usesKey] ?: 0L) + 1 }
    }

    override suspend fun clear(profile: WalletProfile) {
        stores.store(STORE, profile).edit { it.clear() }
    }

    companion object {
        private const val STORE = "incoming"

        /** "USDC:123,EURC:45". Units are plain integers: no floating point anywhere. */
        internal fun encode(balances: Map<Asset, TokenAmount>): String =
            balances.entries.joinToString(",") { (asset, amount) -> "${asset.name}:${amount.units}" }

        /** Null when the text is damaged: the next look then starts from scratch rather than guess. */
        internal fun decode(text: String): Map<Asset, TokenAmount>? {
            if (text.isEmpty()) return emptyMap()
            val result = mutableMapOf<Asset, TokenAmount>()
            for (part in text.split(',')) {
                val asset = Asset.entries.firstOrNull { it.name == part.substringBefore(':') } ?: return null
                val units = part.substringAfter(':', "").toBigIntegerOrNull() ?: return null
                if (units.signum() < 0 || units.bitLength() > 256) return null
                result[asset] = TokenAmount(units, asset.decimals)
            }
            return result
        }
    }
}
