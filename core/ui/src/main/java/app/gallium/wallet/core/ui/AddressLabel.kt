package app.gallium.wallet.core.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily

/** "To 0x7099…79C8" with only the [address] in the fixed-width font; the words around it look like any other text. */
fun addressLabel(text: String, address: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val start = text.indexOf(address)
    if (start >= 0) addStyle(SpanStyle(fontFamily = FontFamily.Monospace), start, start + address.length)
}
