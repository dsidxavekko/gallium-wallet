package app.gallium.wallet.core.chain

import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.crypto.Keccak256
import java.math.BigInteger
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Is this token safe?" for any ERC-20 on Arc. Most tokens don't publish their source, so the check reads
 * what the code can do from the bytecode itself (the function selectors it dispatches on), follows proxies to
 * their real code, asks the token who owns it, and test-runs a transfer by a real holder (a honeypot lets
 * people receive a token but not send it on).
 *
 * It can find red flags but never prove a token is safe, so the best verdict is "no red flags found".
 */
data class TokenReport(
    val token: EvmAddress,
    /** Circle's own token behind this address, if it is one. */
    val official: Asset?,
    /** What the token calls itself: untrusted, shortened for display. */
    val name: String?,
    val symbol: String?,
    val verdict: Verdict,
    /** Most severe first. */
    val findings: List<TokenFinding>,
) {
    enum class Verdict { Official, NoRedFlags, Caution, Danger }
}

enum class Severity { Danger, Caution, Info }

/** One thing the check found, in the order of [Severity]. Circle's own tokens get the powers as [Severity.Info]. */
enum class TokenFinding(val severity: Severity) {
    /** No code at this address: it's a wallet, not a token. */
    NotAContract(Severity.Danger),

    /** Code that doesn't answer like an ERC-20 token. */
    NotAToken(Severity.Danger),

    /** Calls itself USDC, EURC, USYC or "USD Coin" without being Circle's contract. */
    ImitatesCircle(Severity.Danger),

    /** A link or a "claim your reward" in the name: the token itself is an ad for a scam site. */
    ScamName(Severity.Danger),

    /** A real holder's transfer fails in a test run: people can receive it but not send it on (honeypot). */
    TransferBlocked(Severity.Danger),

    /** Mentions Circle or one of its tokens in the name (wrapped, vault, LP…), but Circle didn't issue it here. */
    MentionsCircle(Severity.Caution),

    /** Someone can create more of it out of thin air. */
    CanMint(Severity.Caution),

    /** Someone can stop specific addresses from moving it. */
    CanBlockAddresses(Severity.Caution),

    /** Someone can stop all transfers. */
    CanPause(Severity.Caution),

    /** Someone can take a cut of transfers or cap them. */
    CanChangeFees(Severity.Caution),

    /** Its code can be replaced (a proxy), so any of this can change later. */
    Upgradeable(Severity.Caution),

    /** It has an owner or admin with special powers. */
    HasOwner(Severity.Caution),

    /** It hands its work to other code that the check couldn't find, so what that code can do is unknown. */
    HiddenCode(Severity.Caution),

    /** The node failed to answer some questions about the token, so their red flags may be missing. */
    CheckIncomplete(Severity.Caution),

    /** The source code isn't published on the explorer, so few people can review it. */
    SourceNotPublished(Severity.Info),

    /** No holder to test a transfer with (or the network didn't answer). */
    TransferUnchecked(Severity.Info),
}

/** Everything the check learned about a token, before judging it. Kept separate so the judging is pure and testable. */
data class TokenFacts(
    val token: EvmAddress,
    val official: Asset?,
    val hasCode: Boolean,
    /** Answered totalSupply() and balanceOf() like an ERC-20. */
    val answersLikeToken: Boolean,
    val name: String?,
    val symbol: String?,
    /** Powers found in the code (its own and, for a proxy, the code it points to). */
    val powers: Set<TokenPower>,
    val upgradeable: Boolean,
    /** An owner() that isn't the zero address, or role-based admins. */
    val hasOwner: Boolean,
    /** Null when the explorer didn't answer. */
    val sourceVerified: Boolean?,
    val transferTest: TransferTest,
    /** False when the code that really runs behind a proxy couldn't be found. */
    val codeResolved: Boolean = true,
    /** False when the node answered some question with an error other than a revert. */
    val complete: Boolean = true,
)

enum class TokenPower { Mint, Blacklist, Pause, Fees, Roles }

enum class TransferTest { Works, Blocked, Unchecked }

object TokenRisk {

    fun assess(facts: TokenFacts): TokenReport {
        val found = buildList {
            if (!facts.hasCode) {
                add(TokenFinding.NotAContract)
                return@buildList
            }
            if (!facts.answersLikeToken) add(TokenFinding.NotAToken)
            if (facts.official == null) {
                when {
                    imitatesCircle(facts.name, facts.symbol) -> add(TokenFinding.ImitatesCircle)
                    mentionsCircle(facts.name, facts.symbol) -> add(TokenFinding.MentionsCircle)
                }
                if (isScamName(facts.name) || isScamName(facts.symbol)) add(TokenFinding.ScamName)
            }
            if (facts.transferTest == TransferTest.Blocked) add(TokenFinding.TransferBlocked)
            if (TokenPower.Mint in facts.powers) add(TokenFinding.CanMint)
            if (TokenPower.Blacklist in facts.powers) add(TokenFinding.CanBlockAddresses)
            if (TokenPower.Pause in facts.powers) add(TokenFinding.CanPause)
            if (TokenPower.Fees in facts.powers) add(TokenFinding.CanChangeFees)
            if (facts.upgradeable) add(TokenFinding.Upgradeable)
            if (facts.hasOwner || TokenPower.Roles in facts.powers) add(TokenFinding.HasOwner)
            // Circle's tokens are known by their address: nothing about them hangs on these answers.
            if (facts.official == null && !facts.codeResolved) add(TokenFinding.HiddenCode)
            if (facts.official == null && !facts.complete) add(TokenFinding.CheckIncomplete)
            if (facts.sourceVerified == false) add(TokenFinding.SourceNotPublished)
            if (facts.transferTest == TransferTest.Unchecked && facts.answersLikeToken) add(TokenFinding.TransferUnchecked)
        }.sortedBy { it.severity }
        val verdict = when {
            // Circle's tokens can be frozen and upgraded by Circle on every network; that's known and expected.
            facts.official != null && facts.hasCode -> TokenReport.Verdict.Official
            found.any { it.severity == Severity.Danger } -> TokenReport.Verdict.Danger
            found.any { it.severity == Severity.Caution } -> TokenReport.Verdict.Caution
            else -> TokenReport.Verdict.NoRedFlags
        }
        return TokenReport(facts.token, facts.official, facts.name, facts.symbol, verdict, found)
    }

    /** Calls itself one of Circle's tokens, after undoing look-alike letters ("UЅDС" with Cyrillic letters → "USDC"). */
    fun imitatesCircle(name: String?, symbol: String?): Boolean =
        listOfNotNull(name, symbol).map(::fold).any { it in CIRCLE_NAMES }

    /** "Wrapped USDC", "xyUSDC", "Circle Wrapped Bitcoin": borrows Circle's name without being its token. */
    fun mentionsCircle(name: String?, symbol: String?): Boolean =
        listOfNotNull(name, symbol).map(::fold).any { text -> CIRCLE_WORDS.any { it in text } }

    /** A link, a Telegram handle or a "claim"/"reward" offer: tokens used as spam to lure people to a scam site. */
    fun isScamName(text: String?): Boolean {
        if (text == null) return false
        val lower = text.lowercase()
        return LINK.containsMatchIn(lower) || SCAM_WORDS.any { it in lower }
    }

    /**
     * [text] as it looks to the eye, keeping every character: compatibility forms (full-width, circled, mathematical)
     * become plain ones and letters of other alphabets that imitate Latin ones are mapped to them, then case and spaces go.
     * Unlike [fold] nothing else is dropped, so names in any alphabet stay apart ("Мама" and "Маша" differ).
     */
    fun lookAlikeKey(text: String): String = buildString {
        for (c in Normalizer.normalize(text, Normalizer.Form.NFKC)) {
            if (c.isWhitespace()) continue
            append((LOOK_ALIKES[c] ?: c).lowercaseChar())
        }
    }

    /**
     * [text] reduced to what it reads as: upper-case letters and digits, with accents removed and look-alike letters
     * (Cyrillic, Greek, small capitals, struck-through ones) mapped to Latin. A letter with no Latin look-alike stays
     * as it is, so that dropping it can't turn another name into one of Circle's.
     */
    fun fold(text: String): String = buildString {
        // NFKD: mathematical, circled and full-width letters become plain ones, and accents come apart from their
        // letters. NFD first would not do the former, NFKC would glue the accents back on.
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKD)
        var i = 0
        while (i < plain.length) {
            val cp = plain.codePointAt(i)
            i += Character.charCount(cp)
            val alike = if (Character.isBmpCodePoint(cp)) LOOK_ALIKES[cp.toChar()] ?: DRAWN_ALIKE[cp.toChar()] else boxedLetter(cp)
            when {
                alike != null -> append(alike.uppercaseChar())
                cp in INVISIBLE_LETTERS -> Unit
                // Accents are marks, not letters, and go here with punctuation, spaces and symbols.
                Character.isLetterOrDigit(cp) -> appendCodePoint(Character.toUpperCase(cp))
            }
        }
    }

    /** Letters on a dark circle or square: they read as letters, have no compatibility form and count as symbols. */
    private fun boxedLetter(cp: Int): Char? = listOf(0x1F150, 0x1F170).firstOrNull { cp in it..it + 25 }?.let { 'A' + (cp - it) }

    /** [text] with letters of other alphabets that imitate Latin ones replaced, and everything else untouched. */
    internal fun latinLookAlikes(text: String): String = String(CharArray(text.length) { LOOK_ALIKES[text[it]] ?: text[it] })

    // Also the names the app itself shows for Circle's tokens ("US Dollar", "Euro"): a stranger's token called that
    // would look like the real thing on Home.
    private val CIRCLE_NAMES = setOf(
        "USDC", "EURC", "USYC", "USDCOIN", "EUROCOIN", "USYIELDCOIN", "CIRCLEUSDC", "CIRCLEEURC",
        "USDOLLAR", "USDOLLARS", "DOLLAR", "DOLLARS", "USD", "EURO", "EUROS", "EUR",
    )
    private val CIRCLE_WORDS = listOf("USDC", "EURC", "USYC", "CIRCLE")
    private val LINK = Regex("""https?:|www\.|t\.me/|\.(com|io|xyz|org|net|app|finance|site|online|top|vip|club|cc|gift|to|me|ly|link|claims?|help|support|bot)\b""")
    private val SCAM_WORDS = listOf("claim", "reward", "airdrop", "visit", "voucher", "bonus", "gift", "free ")
    private val LOOK_ALIKES: Map<Char, Char> = mapOf(
        // Cyrillic
        'А' to 'A', 'а' to 'a', 'В' to 'B', 'С' to 'C', 'с' to 'c', 'Е' to 'E', 'е' to 'e', 'Н' to 'H', 'І' to 'I',
        'і' to 'i', 'К' to 'K', 'М' to 'M', 'О' to 'O', 'о' to 'o', 'Р' to 'P', 'р' to 'p', 'Ѕ' to 'S', 'ѕ' to 's',
        'Т' to 'T', 'У' to 'Y', 'у' to 'y', 'Х' to 'X', 'х' to 'x', 'Ү' to 'Y', 'Ս' to 'U', 'ս' to 'u',
        // Greek
        'Α' to 'A', 'Β' to 'B', 'Ε' to 'E', 'Ι' to 'I', 'Κ' to 'K', 'Μ' to 'M', 'Ν' to 'N', 'Ο' to 'O', 'ο' to 'o',
        'Ρ' to 'P', 'Τ' to 'T', 'Υ' to 'Y', 'Χ' to 'X', 'υ' to 'u', 'ϲ' to 'c', 'Ϲ' to 'C',
        // Latin look-alikes
        'ı' to 'i', 'ℂ' to 'C', 'Ⅽ' to 'C', 'ⅽ' to 'c', 'ꓴ' to 'U', 'ꓢ' to 'S', 'ꓓ' to 'D', 'Ꭰ' to 'D', 'Ꮯ' to 'C',
    )

    /**
     * Further look-alikes, for [fold] only: in [lookAlikeKey] they would make honest names such as "Łukasz" and
     * "Lukasz" count as one.
     */
    private val DRAWN_ALIKE: Map<Char, Char> = mapOf(
        // Small capitals.
        'ᴀ' to 'A', 'ʙ' to 'B', 'ᴄ' to 'C', 'ᴅ' to 'D', 'ᴇ' to 'E', 'ꜰ' to 'F', 'ɢ' to 'G', 'ʜ' to 'H', 'ɪ' to 'I',
        'ᴊ' to 'J', 'ᴋ' to 'K', 'ʟ' to 'L', 'ᴍ' to 'M', 'ɴ' to 'N', 'ᴏ' to 'O', 'ᴘ' to 'P', 'ʀ' to 'R', 'ꜱ' to 'S',
        'ᴛ' to 'T', 'ᴜ' to 'U', 'ᴠ' to 'V', 'ᴡ' to 'W', 'ʏ' to 'Y', 'ᴢ' to 'Z',
        // Struck-through and barred letters, which don't decompose.
        'Đ' to 'D', 'đ' to 'd', 'Ɖ' to 'D', 'Ø' to 'O', 'ø' to 'o', 'Ł' to 'L', 'ł' to 'l', 'Ħ' to 'H', 'ħ' to 'h',
        'Ŧ' to 'T', 'ŧ' to 't', 'Ʉ' to 'U', 'ʉ' to 'u', 'Ȼ' to 'C', 'ȼ' to 'c', 'Ɇ' to 'E', 'ɇ' to 'e', 'Ɍ' to 'R',
        // Other alphabets.
        'ꓚ' to 'C', 'ꓰ' to 'E', 'ꓳ' to 'O', 'ꓣ' to 'R', 'Ꭼ' to 'E', 'Ꮪ' to 'S', 'Ꮢ' to 'R', 'ᑌ' to 'U', 'ᑕ' to 'C',
        'ᗞ' to 'D', 'ᔕ' to 'S', 'Օ' to 'O', 'օ' to 'o', 'Ⲥ' to 'C', 'ⲥ' to 'c', 'Ⲟ' to 'O', 'ⲟ' to 'o',
        'м' to 'M', 'т' to 'T', 'н' to 'H', 'к' to 'K', 'в' to 'B',
    )

    /** Fillers that count as letters but draw nothing: keeping them would let them hide inside a name. */
    private val INVISIBLE_LETTERS = setOf(0x115F, 0x1160, 0x3164, 0xFFA0)
}

/** Reading a contract's abilities from its bytecode. */
object Bytecode {

    /**
     * 4-byte values the code pushes with PUSH4: in Solidity and Vyper output these are the function selectors
     * the contract dispatches on. PUSH data is skipped so it can't be mistaken for opcodes.
     */
    fun pushedSelectors(code: ByteArray): Set<String> {
        val found = HashSet<String>()
        var i = 0
        while (i < code.size) {
            val op = code[i].toInt() and 0xFF
            if (op == PUSH4 && i + 4 < code.size) found += Hex.encode(code.copyOfRange(i + 1, i + 5))
            i += if (op in PUSH1..PUSH32) op - PUSH1 + 2 else 1
        }
        return found
    }

    /** The target of an EIP-1167 minimal proxy (a fixed clone, not upgradeable), or null. */
    fun minimalProxyTarget(code: ByteArray): EvmAddress? {
        if (code.size != MINIMAL_PROXY_SIZE) return null
        val prefix = Hex.encode(code.copyOfRange(0, MINIMAL_PREFIX.size))
        val suffix = Hex.encode(code.copyOfRange(MINIMAL_PREFIX.size + 20, code.size))
        if (prefix != Hex.encode(MINIMAL_PREFIX) || suffix != Hex.encode(MINIMAL_SUFFIX)) return null
        return Abi.address(ByteArray(12) + code.copyOfRange(MINIMAL_PREFIX.size, MINIMAL_PREFIX.size + 20))
    }

    /**
     * Whether [code] passes calls on (DELEGATECALL) and doesn't handle transfer() itself: then what a token does is
     * written somewhere else.
     */
    fun delegatesTransfer(code: ByteArray): Boolean {
        var i = 0
        var delegates = false
        while (i < code.size && !delegates) {
            val op = code[i].toInt() and 0xFF
            delegates = op == DELEGATECALL
            i += if (op in PUSH1..PUSH32) op - PUSH1 + 2 else 1
        }
        return delegates && Erc20.TRANSFER !in pushedSelectors(code)
    }

    /** "0x40c10f19" for "mint(address,uint256)". */
    fun selector(signature: String): String = Hex.encode(Keccak256.hash(signature.encodeToByteArray()).copyOfRange(0, 4))

    /** Which [TokenPower]s the [selectors] reveal. */
    fun powers(selectors: Set<String>): Set<TokenPower> = POWER_SELECTORS.filterValues { it.any(selectors::contains) }.keys

    private val POWER_SELECTORS: Map<TokenPower, List<String>> = mapOf(
        TokenPower.Mint to listOf(
            "mint(address,uint256)", "mint(uint256)", "mintTo(address,uint256)", "issue(uint256)",
            "configureMinter(address,uint256)", "_mint(address,uint256)",
        ),
        TokenPower.Blacklist to listOf(
            "blacklist(address)", "addBlackList(address)", "addToBlacklist(address)", "addBlacklist(address)",
            "setBlacklist(address,bool)", "blacklistAddress(address)", "freeze(address)", "freezeAccount(address,bool)",
            "setBots(address[])", "blockBots(address[])",
        ),
        TokenPower.Pause to listOf("pause()", "setPaused(bool)", "setTradingEnabled(bool)", "enableTrading()", "openTrading()"),
        TokenPower.Fees to listOf(
            "setFee(uint256)", "setFees(uint256,uint256)", "setTaxFee(uint256)", "setTaxFeePercent(uint256)",
            "setBuyFee(uint256)", "setSellFee(uint256)", "setTax(uint256)", "setMaxTxAmount(uint256)",
            "setMaxTxPercent(uint256)", "setMaxWalletSize(uint256)", "excludeFromFee(address)",
        ),
        TokenPower.Roles to listOf("grantRole(bytes32,address)"),
    ).mapValues { (_, signatures) -> signatures.map(::selector) }

    private const val PUSH1 = 0x60
    private const val PUSH4 = 0x63
    private const val PUSH32 = 0x7f
    private const val DELEGATECALL = 0xf4
    private const val MINIMAL_PROXY_SIZE = 45
    private val MINIMAL_PREFIX = Hex.decode("0x363d3d373d3d3d363d73")
    private val MINIMAL_SUFFIX = Hex.decode("0x5af43d82803e903d91602b57fd5bf3")
}

/**
 * Gathers [TokenFacts] from the chain and the explorer and judges them with [TokenRisk].
 * Explorer failures (it limits requests per IP) only make the report less complete, never fail it.
 * Reports are kept for a few minutes: the same token shows up in history, Send and the asset list. A report made
 * while the node failed to answer something is not kept, so the next look asks again.
 */
@Singleton
class TokenInspector @Inject constructor(
    private val network: ArcNetwork,
    private val rpc: ChainRpc,
    private val explorer: ExplorerApi,
) {
    /** Keyed by token and asking wallet: the transfer test depends on who holds the token. */
    private val cache = ConcurrentHashMap<Pair<EvmAddress, EvmAddress?>, Pair<Long, TokenReport>>()

    /** [holder] is the wallet asking: if it holds the token, the transfer test uses it. Throws [ChainException] if the node can't be reached. */
    suspend fun inspect(token: EvmAddress, holder: EvmAddress? = null, nowMillis: Long = System.currentTimeMillis()): TokenReport {
        val key = token to holder
        cache[key]?.let { (at, report) -> if (nowMillis - at < CACHE_MILLIS) return report }
        val unknown = Unanswered()
        val report = TokenRisk.assess(facts(token, holder, unknown))
        if (unknown.calls == 0 && !unknown.transfer) cache[key] = nowMillis to report
        return report
    }

    /** What the node didn't answer: neither a "yes" nor a "no" may be read into these. */
    private class Unanswered {
        var calls = 0
        var transfer = false
    }

    /** The code behind a token: every contract it passes its calls through. */
    private class Logic(val code: List<ByteArray>, val upgradeable: Boolean, val resolved: Boolean)

    private suspend fun facts(token: EvmAddress, holder: EvmAddress?, unknown: Unanswered): TokenFacts {
        val official = network.assetOf(token)
        val code = rpc.code(token)
        if (code.isEmpty()) {
            return TokenFacts(token, official, false, false, null, null, emptySet(), false, false, null, TransferTest.Unchecked)
        }
        val logic = logicCode(token, code, unknown)
        val selectors = Bytecode.pushedSelectors(code) + logic.code.flatMap(Bytecode::pushedSelectors)
        val before = unknown.calls
        val totalSupply = callOrNull(token, Hex.decode(TOTAL_SUPPLY), unknown)?.takeIf { it.size >= Abi.WORD }
        val probeBalance = callOrNull(token, Erc20.balanceOf(PROBE), unknown)?.takeIf { it.size >= Abi.WORD }
        val answered = totalSupply != null && probeBalance != null
        // A node that failed to answer doesn't show that this isn't a token.
        val answersLikeToken = answered || unknown.calls > before
        val name = callOrNull(token, Hex.decode(NAME), unknown)?.let { runCatching { Abi.string(it) }.getOrNull() }?.let(::clean)
        val symbol = callOrNull(token, Hex.decode(Erc20.SYMBOL), unknown)?.let { runCatching { Abi.string(it) }.getOrNull() }?.let(::clean)
        val hasOwner = hasOwner(token, unknown)
        val sourceVerified = runCatching { explorer.isVerified(token) }.getOrNull()
        val transferTest = if (answered) transferTest(token, holder, unknown) else TransferTest.Unchecked
        return TokenFacts(
            token = token,
            official = official,
            hasCode = true,
            answersLikeToken = answersLikeToken,
            name = name,
            symbol = symbol,
            powers = Bytecode.powers(selectors),
            upgradeable = logic.upgradeable,
            hasOwner = hasOwner,
            sourceVerified = sourceVerified,
            transferTest = transferTest,
            codeResolved = logic.resolved,
            complete = unknown.calls == 0,
        )
    }

    /**
     * The code that actually runs behind [token]: for a proxy its implementation, for a proxy of a proxy the next one
     * too, up to [MAX_PROXY_HOPS]. All of it runs on the token's own storage, so that is where the slots are read.
     */
    private suspend fun logicCode(token: EvmAddress, code: ByteArray, unknown: Unanswered): Logic {
        val found = ArrayList<ByteArray>()
        val seen = hashSetOf(token)
        var current = code
        var upgradeable = false
        for (hop in 0..MAX_PROXY_HOPS) {
            val clone = Bytecode.minimalProxyTarget(current)
            var target = clone
            // Past the first hop, only code that doesn't do the work itself is looked at as one more proxy.
            if (clone == null && (hop == 0 || Bytecode.delegatesTransfer(current))) {
                target = IMPLEMENTATION_SLOTS.firstNotNullOfOrNull { slot -> slotAddress(token, slot)?.takeIf { it !in seen } }
                if (target != null) upgradeable = true
                if (target == null) {
                    val beacon = slotAddress(token, BEACON_SLOT)
                    if (beacon != null) {
                        upgradeable = true
                        target = callOrNull(beacon, Hex.decode(IMPLEMENTATION), unknown)?.takeIf { it.size >= Abi.WORD }
                            ?.let { runCatching { Abi.address(it.copyOf(Abi.WORD)) }.getOrNull() }
                            ?: return Logic(found, upgradeable, resolved = false)
                    }
                }
            }
            if (target == null) return Logic(found, upgradeable, resolved = !Bytecode.delegatesTransfer(current))
            if (hop == MAX_PROXY_HOPS || !seen.add(target)) break
            current = rpc.code(target)
            if (current.isEmpty()) break
            found += current
        }
        return Logic(found, upgradeable, resolved = false)
    }

    private suspend fun slotAddress(contract: EvmAddress, slot: String): EvmAddress? {
        val word = rpc.storageAt(contract, Hex.decode(slot))
        if (word.all { it == 0.toByte() }) return null
        return runCatching { Abi.address(word) }.getOrNull()
    }

    private suspend fun hasOwner(token: EvmAddress, unknown: Unanswered): Boolean {
        for (selector in listOf(OWNER, GET_OWNER)) {
            val result = callOrNull(token, Hex.decode(selector), unknown)?.takeIf { it.size >= Abi.WORD } ?: continue
            return Abi.uint(result.copyOf(Abi.WORD)).signum() != 0
        }
        return false
    }

    /**
     * Test-runs a transfer of the smallest unit by someone who holds the token: the asking wallet if it does,
     * otherwise the largest ordinary-wallet holders. Contracts (pools, the token's own minter) are skipped:
     * scam tokens usually let those move freely and block everyone else.
     */
    private suspend fun transferTest(token: EvmAddress, holder: EvmAddress?, unknown: Unanswered): TransferTest {
        val candidates = buildList {
            if (holder != null && balanceOf(token, holder, unknown).signum() > 0) add(holder)
            if (size < MAX_TEST_HOLDERS) {
                runCatching { explorer.tokenHolders(token) }.getOrNull().orEmpty()
                    .filter { !it.isContract && it.units.signum() > 0 && it.address != holder }
                    .take(MAX_TEST_HOLDERS - size)
                    .forEach { add(it.address) }
            }
        }
        if (candidates.isEmpty()) return TransferTest.Unchecked
        for (from in candidates) {
            val result = try {
                rpc.call(token, Erc20.transfer(PROBE, BigInteger.ONE), from = from)
            } catch (e: ChainException) {
                // Only a revert says the token refused; other node errors (e.g. Arc's "Blocked address") prove nothing.
                val reverted = e.revertData != null || (e.rejectedByNode && e.message.orEmpty().contains("revert", ignoreCase = true))
                if (!reverted) unknown.transfer = true
                return if (reverted) TransferTest.Blocked else TransferTest.Unchecked
            }
            // Tokens may return nothing (old USDT style) or a bool; an explicit false means it refused.
            if (result.size >= Abi.WORD && Abi.uint(result.copyOf(Abi.WORD)).signum() == 0) return TransferTest.Blocked
        }
        return TransferTest.Works
    }

    private suspend fun balanceOf(token: EvmAddress, owner: EvmAddress, unknown: Unanswered): BigInteger =
        callOrNull(token, Erc20.balanceOf(owner), unknown)?.takeIf { it.size >= Abi.WORD }?.let { Abi.uint(it.copyOf(Abi.WORD)) } ?: BigInteger.ZERO

    /**
     * A call the token may not support: a revert means "no". Any other error from the node means "not known" and is
     * counted in [unknown]; only a dead network is an error.
     */
    private suspend fun callOrNull(to: EvmAddress, data: ByteArray, unknown: Unanswered): ByteArray? = try {
        rpc.call(to, data)
    } catch (e: ChainException) {
        if (e.revertData == null) {
            if (!e.rejectedByNode) throw e
            if (!EXECUTION_FAILED.containsMatchIn(e.message.orEmpty())) unknown.calls++
        }
        null
    }

    /** Hidden and direction-changing characters out, length cut; a link stays, since a link in a name is a red flag ([TokenRisk]). */
    private fun clean(text: String): String? = ForeignText.cleanKeepingLinks(text, MAX_NAME_LENGTH)

    private companion object {
        const val CACHE_MILLIS = 10 * 60 * 1000L
        const val MAX_TEST_HOLDERS = 2
        const val MAX_PROXY_HOPS = 3
        val EXECUTION_FAILED = Regex("revert|invalid opcode|invalid jump", RegexOption.IGNORE_CASE)
        const val MAX_NAME_LENGTH = 40
        const val NAME = "0x06fdde03"
        const val TOTAL_SUPPLY = "0x18160ddd"
        const val OWNER = "0x8da5cb5b"
        const val GET_OWNER = "0x893d20e8"
        const val IMPLEMENTATION = "0x5c60da1b"

        /** EIP-1967 implementation slot, and the older ZeppelinOS one Circle's USDC/EURC proxies use. */
        val IMPLEMENTATION_SLOTS = listOf(
            "0x360894a13ba1a3210667c828492db98dca3e2076cc3735a920a3ca505d382bbc",
            "0x7050c9e0f4ca769c69bd3a8ef740bc37934f8e2c036e5a723fd8ee048ed3f8c3",
        )
        const val BEACON_SLOT = "0xa3f0ad74e5423aebfd80d3ef4346578335a9a72aeaee59ff6cb3582b35133d50"

        /** A fixed address nobody holds keys to, used as the receiver in test transfers and balance probes. */
        val PROBE: EvmAddress = Abi.address(ByteArray(12) + Keccak256.hash("gallium token check".encodeToByteArray()).copyOfRange(12, 32))
    }
}
