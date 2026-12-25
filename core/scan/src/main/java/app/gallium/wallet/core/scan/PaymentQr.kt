package app.gallium.wallet.core.scan

import app.gallium.wallet.core.chain.ArcNetwork
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.chain.Usdc
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URLDecoder

/**
 * What a scanned QR code asks for. [address] is the recipient as written (still to be checked with EIP-55).
 * [amount] is native USDC when the code names one we can trust; [chainId] when the code names a network.
 */
data class ScannedPayment(
    val address: String,
    val amount: TokenAmount? = null,
    val chainId: Long? = null,
    /** The code asks for a token other than USDC (e.g. an EIP-681 transfer of another ERC-20). */
    val otherToken: Boolean = false,
    /** For [otherToken]: the token contract as written, and the amount in its smallest units (decimals unknown here). */
    val token: String? = null,
    val tokenUnits: BigInteger? = null,
    /** The code is a transfer of the USDC contract: it asks for dollars even when it names no amount. */
    val namesUsdc: Boolean = false,
)

/**
 * Reads the QR formats wallets print:
 * - a bare address;
 * - EIP-681: `ethereum:[pay-]0x…[@chainId][?value=…]`, and the ERC-20 form
 *   `ethereum:<token>@<chain>/transfer?address=<recipient>&uint256=<units>` — here the first address is the
 *   TOKEN, the recipient is in `address=`;
 * - CAIP-10: `eip155:<chainId>:0x…`;
 * - wallet links: Trust Wallet (`https://link.trustwallet.com/send?address=…&amount=…`, `trust://send?…`),
 *   MetaMask (`https://metamask.app.link/send/<EIP-681 body>`), and other `?address=` / `?to=` links;
 * - otherwise, text with exactly one address in it.
 * Returns null when no recipient can be found without guessing.
 */
object PaymentQr {

    // Only a whole word counts: the first 40 characters of a transaction hash are not an address, and money sent
    // there would be gone.
    private val ADDRESS = Regex("(?<![0-9a-zA-Z])0x[0-9a-fA-F]{40}(?![0-9a-zA-Z])")
    private val EXACT_ADDRESS = Regex("^0x[0-9a-fA-F]{40}$")

    fun parse(raw: String): ScannedPayment? {
        val text = raw.trim()
        if (EXACT_ADDRESS.matches(text)) return ScannedPayment(text)
        val lower = text.lowercase()
        // A payment URI that was read and refused (a call to some other function, a transfer without a recipient)
        // stays refused: guessing "the one address in the text" would make the token or contract the recipient.
        return when {
            lower.startsWith("ethereum:") -> eip681(text.substringAfter(':'))
            lower.startsWith("eip155:") -> caip10(text)
            lower.startsWith("https://metamask.app.link/send/") -> eip681(text.substringAfter("/send/"))
            lower.contains("://") -> walletLink(text) ?: singleAddressIn(text)
            else -> singleAddressIn(text)
        }
    }

    private fun eip681(body: String): ScannedPayment? {
        val target = body.removePrefix("pay-")
        val path = target.substringBefore('?')
        val params = query(target)
        val address = path.substringBefore('@').substringBefore('/')
        if (!EXACT_ADDRESS.matches(address)) return null
        // A chain id that is there but unreadable is not "no network named": the code is refused.
        val chainText = path.substringAfter('@', "").substringBefore('/')
        val chainId = if (chainText.isEmpty()) null else chainText.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val function = path.substringAfter('/', "")

        if (function.equals("transfer", ignoreCase = true)) {
            // ERC-20 transfer: `address` is the token, the recipient is a parameter.
            val recipient = params["address"]?.takeIf(EXACT_ADDRESS::matches) ?: return null
            val isUsdc = address.equals(Usdc.ERC20_ADDRESS.checksummed, ignoreCase = true) && (chainId == null || ArcNetwork.byChainId(chainId) != null)
            val amount = if (isUsdc) params["uint256"]?.let(::integer)?.let(::nativeUsdc) else null
            if (isUsdc) return ScannedPayment(recipient, amount, chainId, namesUsdc = true)
            return ScannedPayment(recipient, null, chainId, otherToken = true, token = address, tokenUnits = params["uint256"]?.let(::integer))
        }
        if (function.isNotEmpty()) return null // Some other contract call: not a payment address.
        // `value` is in the chain's smallest unit (18 decimals on Arc), often written as "1.5e18".
        val amount = params["value"]?.let(::integer)?.let { safeAmount(it, Usdc.NATIVE_DECIMALS) }
        return ScannedPayment(address, amount, chainId)
    }

    private fun caip10(text: String): ScannedPayment? {
        val parts = text.split(':')
        if (parts.size != 3 || !EXACT_ADDRESS.matches(parts[2])) return null
        val chainId = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return ScannedPayment(parts[2], chainId = chainId)
    }

    /** Trust Wallet and similar links: the recipient is `address` (or `to`), the amount is in whole tokens. */
    private fun walletLink(text: String): ScannedPayment? {
        val params = query(text)
        val address = (params["address"] ?: params["to"] ?: params["recipient"])?.takeIf(EXACT_ADDRESS::matches) ?: return null
        // An amount next to a named asset or token is in that asset's units, not USDC's: no amount rather than a wrong one.
        // That includes a chain's own coin (Trust Wallet's `asset=c60` is ETH).
        val named = listOf("asset", "token", "contract", "currency").mapNotNull { params[it] }
        val amount = params["amount"]?.takeIf { named.isEmpty() }?.let { TokenAmount.parse(it, Usdc.ERC20_DECIMALS) }?.units?.let(::nativeUsdc)
        // Asking for something else than dollars or euros, the link was likely made for another network: say so.
        val foreign = named.firstOrNull { it.uppercase() !in KNOWN_MONEY } ?: return ScannedPayment(address, amount)
        // `token=0x…`, or Trust Wallet's `asset=c<coin>_t0x…`.
        val token = foreign.substringAfter("_t").takeIf(EXACT_ADDRESS::matches)
        if (token.equals(Usdc.ERC20_ADDRESS.checksummed, ignoreCase = true)) return ScannedPayment(address, namesUsdc = true)
        return ScannedPayment(address, otherToken = true, token = token)
    }

    /** What a link may call the money Gallium sends. */
    private val KNOWN_MONEY = setOf("USDC", "EURC", "USYC", "USD", "EUR")

    private fun singleAddressIn(text: String): ScannedPayment? {
        val found = ADDRESS.findAll(text).map { it.value.lowercase() }.distinct().toList()
        if (found.size != 1) return null
        return ScannedPayment(ADDRESS.find(text)!!.value)
    }

    private fun query(text: String): Map<String, String> {
        val query = text.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=').lowercase()
            val value = pair.substringAfter('=', "")
            if (key.isEmpty() || value.isEmpty()) null else key to runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }.toMap()
    }

    /** "1000000", "1e18", "1.5e18" → an exact non-negative integer, or null (fractions aren't valid base units). */
    private fun integer(text: String): BigInteger? = runCatching {
        // Both checks before any arithmetic: "1e-20000000" would otherwise make toBigIntegerExact() compute 10^20000000
        // and freeze the app; "1e20000000" likewise. A fraction is refused, a huge number too.
        val value = BigDecimal(text).stripTrailingZeros()
        if (value.signum() < 0 || value.scale() > 0 || value.precision() - value.scale() > 80) null else value.toBigIntegerExact()
    }.getOrNull()?.takeIf { it.bitLength() <= 256 }

    /** An amount that doesn't fit in uint256 is no amount at all — a crafted code must never crash the scanner. */
    private fun safeAmount(units: BigInteger, decimals: Int): TokenAmount? =
        if (units.bitLength() <= 256) TokenAmount(units, decimals) else null

    /** ERC-20 USDC units (6 decimals) → native USDC, or null when ×10¹² no longer fits in uint256. */
    private fun nativeUsdc(erc20Units: BigInteger): TokenAmount? {
        if ((erc20Units * USDC_SCALE).bitLength() > 256) return null
        return Usdc.erc20ToNative(TokenAmount(erc20Units, Usdc.ERC20_DECIMALS))
    }

    private val USDC_SCALE = BigInteger.TEN.pow(Usdc.NATIVE_DECIMALS - Usdc.ERC20_DECIMALS)
}
