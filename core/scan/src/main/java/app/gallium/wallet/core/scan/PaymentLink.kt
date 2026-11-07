package app.gallium.wallet.core.scan

import java.util.Base64

/**
 * Payment links that other apps hand to the wallet (`ethereum:` links opened from a message or a browser).
 * A link only fills in the Send screen; nothing is signed without the usual review and PIN / fingerprint.
 */
object PaymentLink {

    private const val MAX_LENGTH = 2048

    /** The link to act on, or null for anything that isn't an `ethereum:` payment we can read. */
    fun accept(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.length > MAX_LENGTH || !text.startsWith("ethereum:", ignoreCase = true)) return null
        return text.takeIf { PaymentQr.parse(it) != null }
    }

    /**
     * A link as one navigation-route argument. URL-safe Base64, because a raw link holds `?`, `&`, `/` and `=`,
     * which a route would take for its own syntax.
     */
    fun toArg(link: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(link.toByteArray(Charsets.UTF_8))

    /** Reverses [toArg]; null if [arg] isn't one of ours. */
    fun fromArg(arg: String): String? =
        runCatching { String(Base64.getUrlDecoder().decode(arg), Charsets.UTF_8) }.getOrNull()?.takeIf { it.length <= MAX_LENGTH }
}
