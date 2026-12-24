package app.gallium.wallet.core.ui.pin

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.R
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.pressScale
import app.gallium.wallet.core.ui.motion.shakeOn
import app.gallium.wallet.core.ui.theme.GalliumTheme

/** One dot per PIN digit; filled dots show how many are typed. */
@Composable
fun PinDots(entered: Int, length: Int, modifier: Modifier = Modifier, error: Boolean = false) {
    val description = stringResource(R.string.pin_progress, entered, length)
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val animatedColor by animateColorAsState(color, tween(Motion.SHORT), label = "dots")
    Row(
        modifier
            .shakeOn(error && entered == 0)
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        repeat(length) { i -> PinDot(filled = i < entered, color = animatedColor) }
    }
}

/** An outlined ring; a typed digit fills it from the centre with a small bounce. */
@Composable
private fun PinDot(filled: Boolean, color: Color) {
    val fill by animateFloatAsState(if (filled) 1f else 0f, Motion.bouncy(), label = "dot")
    Box(Modifier.size(16.dp).border(2.dp, color, CircleShape), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(16.dp)
                .graphicsLayer {
                    scaleX = fill
                    scaleY = fill
                }
                .background(color, CircleShape),
        )
    }
}

/** Big digit keys for PIN entry. The system keyboard is never used, so keyboard apps can't see the PIN. */
@Composable
fun PinPad(
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    NumberPad(onKey = onDigit, onBackspace = onBackspace, modifier = modifier, enabled = enabled)
}

/**
 * Digit keys with backspace; [decimalPoint] adds a "." key bottom left (for amounts).
 * Amounts use it too: it stays in place, unlike the system keyboard, and can't type letters.
 */
@Composable
fun NumberPad(
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    decimalPoint: Boolean = false,
    keyHeight: Dp = 64.dp,
) {
    val rows = listOf("123", "456", "789")
    // A keypad keeps its 1-2-3 order in right-to-left languages, as on every phone.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier.widthIn(max = 360.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { c -> PinKey(c.toString(), enabled, Modifier.weight(1f), keyHeight) { onKey(c) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (decimalPoint) {
                    PinKey(".", enabled, Modifier.weight(1f), keyHeight, description = stringResource(R.string.pad_decimal_point)) { onKey('.') }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                PinKey("0", enabled, Modifier.weight(1f), keyHeight) { onKey('0') }
                PinKey(
                    label = "⌫",
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    height = keyHeight,
                    description = stringResource(R.string.pin_delete),
                    onClick = onBackspace,
                )
            }
        }
    }
}

@Composable
private fun PinKey(
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    height: Dp,
    description: String? = null,
    onClick: () -> Unit,
) {
    // Pressed keys shrink and round into a pill, like the M3 Expressive keypads.
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) 32.dp else 16.dp, Motion.snappy(), label = "corner")
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .height(height)
            .pressScale(interaction, pressedScale = 0.92f)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        interactionSource = interaction,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PinPadPreview() {
    GalliumTheme {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(32.dp)) {
            PinDots(entered = 2, length = 6)
            PinPad(onDigit = {}, onBackspace = {})
        }
    }
}
