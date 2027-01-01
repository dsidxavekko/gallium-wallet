package app.gallium.wallet.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Buttons side by side, equally wide and equally tall. When a label doesn't fit on one line that way (a long language, a
 * large font), they go under each other at full width, so a word is never broken in the middle.
 */
@Composable
fun ButtonPair(modifier: Modifier = Modifier, gap: Dp = 8.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { buttons, constraints ->
        val space = gap.roundToPx()
        val width = constraints.maxWidth
        val share = (width - space * (buttons.size - 1)) / buttons.size.coerceAtLeast(1)
        val together = buttons.all { it.maxIntrinsicWidth(Constraints.Infinity) <= share }
        if (together) {
            val height = buttons.maxOfOrNull { it.minIntrinsicHeight(share) } ?: 0
            val placed = buttons.map { it.measure(Constraints(share, share, height, Constraints.Infinity)) }
            layout(width, placed.maxOfOrNull { it.height } ?: 0) {
                placed.forEachIndexed { i, button -> button.placeRelative(i * (share + space), 0) }
            }
        } else {
            val placed = buttons.map { it.measure(Constraints(minWidth = width, maxWidth = width)) }
            layout(width, placed.sumOf { it.height } + space * (placed.size - 1).coerceAtLeast(0)) {
                var y = 0
                placed.forEach { button ->
                    button.placeRelative(0, y)
                    y += button.height + space
                }
            }
        }
    }
}
