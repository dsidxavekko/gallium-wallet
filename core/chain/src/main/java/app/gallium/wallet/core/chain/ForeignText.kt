package app.gallium.wallet.core.chain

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

    private val LINK = Regex(
        """(?i)(\b[a-z][a-z0-9+.-]*://|\bwww\.|\b[a-z0-9-]+\.(com|net|org|io|xyz|app|link|site|online|finance|top|info|co|me|cc|gg|to|ly|ru|cn)\b|t\.me/)""",
    )

    fun clean(text: String?, maxLength: Int): String? {
        if (text == null) return null
        val visible = buildString {
            for (char in text) {
                when {
                    Character.isWhitespace(char) || Character.isSpaceChar(char) -> append(' ')
                    isHidden(char) -> Unit
                    else -> append(char)
                }
            }
        }.replace(SPACES, " ").trim()
        if (visible.isEmpty() || LINK.containsMatchIn(visible)) return null
        return if (visible.length <= maxLength) visible else visible.take(maxLength - 1).trimEnd() + "…"
    }

    private fun isHidden(char: Char): Boolean = when (Character.getType(char).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED -> true
        else -> false
    }

    private val SPACES = Regex(" {2,}")
}
