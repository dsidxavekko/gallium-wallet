package app.gallium.wallet.core.ui.qr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Always black on white, also in dark theme: many scanners can't read inverted codes. */
@Composable
fun QrCode(qr: QrMatrix, description: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.aspectRatio(1f).semantics { contentDescription = description },
        shape = MaterialTheme.shapes.large,
        color = Color.White,
    ) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val cell = size.minDimension / qr.size
            // Whole cells overlap by a hair so no seams show between neighbouring dark modules.
            val cellSize = Size(cell + 0.5f, cell + 0.5f)
            for (y in 0 until qr.size) {
                for (x in 0 until qr.size) {
                    if (qr.isDark(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), cellSize)
                }
            }
        }
    }
}
