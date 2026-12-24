package app.gallium.wallet.core.chain

import java.text.Normalizer

/**
 * Text written by someone else (a contract's revert message, a contract name on the explorer) made fit to show.
 *
 * Anyone can deploy a contract, so such text may try to steer the person: "Visit claim-usdc.xyz to fix this", a
 * thousand characters, right-to-left overrides that make a name read backwards. Control and format characters are
 * removed, whitespace is collapsed, and the text is cut to [maxLength]. Text with a link in it is dropped
 * altogether: the screen then says what it says when there is no text at all.
 */
object ForeignText {

    const val NAME_LENGTH = 40
    const val MESSAGE_LENGTH = 120

    /** A Latin, Greek or Cyrillic letter, a digit or a hyphen. */
    private const val DOTTED_LETTER = """[a-zA-Z0-9\u00C0-\u024F\u0370-\u04FF-]"""

    private val LINK = Regex(
        """(?i)(\b[a-z][a-z0-9+.-]*://|\bwww\.|\b[a-z0-9-]+\.(com|net|org|io|xyz|app|link|site|online|finance|top|info|co|me|cc|gg|to|ly|ru|cn|pro|live|click|wtf|fun|club|vip|shop|store|tech|dev|ai|win|bid|icu|cfd|work|space|website|network|world|today|cloud|page|zip|mov|sbs|buzz|rest|lol|gift|claims|airdrop|exchange|market|trade|money|cash|gold|bio|one|xxx|su|tk|ml|ga|cf|gq|pw|ws|in|us|uk|de|fr|eu|tv|id|is|it|nl|jp|kr|help|support|bot)\b|t\.me/)""",
    )

    /**
     * Any other web address, by its shape, since the endings that exist are too many to list: a name of two or more
     * characters, a dot, and an ending written all small (or all capitals, three or more). A sentence that runs into
     * the next one ("Thanks.See you"), "e.g.", "v1.2" and "10.50" don't have that shape.
     */
    private val DOMAIN = Regex("""[\p{L}\p{N}-]{2,}\.(?:\p{Ll}{2,}|\p{Lu}{3,}|xn--[a-zA-Z0-9-]+)(?![\p{L}\p{N}])""")

    /**
     * Characters that work as the dot of a web address without being one. Only between letters of the alphabets that
     * write with such dots: the same circle ends a sentence in Chinese and Japanese.
     */
    private val OTHER_DOT = Regex("""(?<=$DOTTED_LETTER)[\u3002\uA4F8](?=$DOTTED_LETTER)""")

    fun clean(text: String?, maxLength: Int): String? =
        cleanKeepingLinks(text, maxLength)?.takeUnless(::hasLink)

    /** [text] as a browser would read it: full-width letters and dots become plain ones. */
    private fun asTyped(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(OTHER_DOT, ".")

    private fun hasLink(text: String): Boolean = hasListedLink(text) || DOMAIN.containsMatchIn(asTyped(text))

    /** A link with a scheme, "www.", "t.me/" or one of the common endings, also when written with look-alike letters. */
    private fun hasListedLink(text: String): Boolean {
        val typed = asTyped(text)
        return LINK.containsMatchIn(typed) || LINK.containsMatchIn(TokenRisk.latinLookAlikes(typed))
    }

    /**
     * Like [clean], but text with a link in it is kept instead of dropped, for the one place where the person can choose
     * to look at it anyway (a payment note). Check it with [hasLinkOrAddress] before showing it by default.
     */
    fun cleanKeepingLinks(text: String?, maxLength: Int): String? {
        if (text == null) return null
        // Walked by code point, not by char: an emoji is two UTF-16 chars, and a lone half of one is junk.
        val visible = buildString {
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                when {
                    Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> append(' ')
                    cp == ZERO_WIDTH_JOINER && joinsEmoji(text, i) -> appendCodePoint(cp)
                    cp == ZERO_WIDTH_NON_JOINER && betweenLetters(text, i) -> appendCodePoint(cp)
                    isHidden(cp) -> Unit
                    else -> appendCodePoint(cp)
                }
                i += Character.charCount(cp)
            }
        }.replace(SPACES, " ").trim()
        if (visible.isEmpty()) return null
        if (visible.codePointCount(0, visible.length) <= maxLength) return visible
        return visible.substring(0, visible.offsetByCodePoints(0, maxLength - 1)).trimEnd() + "…"
    }

    /** Whether [text] has a web link or something that looks like a wallet address (a whole one, or its first digits). */
    fun hasLinkOrAddress(text: String): Boolean = hasLink(text) || ADDRESS.containsMatchIn(text)

    private fun isHidden(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED -> true
        else -> false
    }

    /** A zero-width joiner is kept only between two emoji (a family, a heart on fire); anywhere else it hides things. */
    private fun joinsEmoji(text: String, at: Int): Boolean {
        if (at == 0 || at + 1 >= text.length) return false
        return isEmojiPart(text.codePointBefore(at)) && isEmojiPart(text.codePointAt(at + 1))
    }

    /** The zero-width non-joiner is part of how Persian and some other scripts are written; kept only inside a word. */
    private fun betweenLetters(text: String, at: Int): Boolean {
        if (at == 0 || at + 1 >= text.length) return false
        return Character.isLetter(text.codePointBefore(at)) && Character.isLetter(text.codePointAt(at + 1))
    }

    private fun isEmojiPart(cp: Int): Boolean =
        cp == VARIATION_SELECTOR_16 || when (Character.getType(cp).toByte()) {
            Character.OTHER_SYMBOL, Character.MODIFIER_SYMBOL -> true
            else -> false
        }

    private const val ZERO_WIDTH_JOINER = 0x200D
    private const val ZERO_WIDTH_NON_JOINER = 0x200C
    private const val VARIATION_SELECTOR_16 = 0xFE0F

    private val SPACES = Regex(" {2,}")
    private val ADDRESS = Regex("""(?i)\b0x[0-9a-f]{6,}""")
}
