package app.gallium.wallet.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.motion.AnimatedCheck
import app.gallium.wallet.core.ui.motion.SuccessBurst
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.motion.LocalEntranceAnimations
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.motion.popIn
import app.gallium.wallet.core.ui.motion.pressScale

/**
 * A step screen: the content scrolls, the actions stay at the bottom — the same place on every screen.
 * [centered] puts short content (a result, a welcome) in the middle of the free space.
 */
@Composable
fun StepLayout(
    modifier: Modifier = Modifier,
    centered: Boolean = false,
    bottom: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = if (centered) {
                Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
            } else {
                Arrangement.spacedBy(16.dp)
            },
            content = content,
        )
        Column(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = bottom,
        )
    }
}

/**
 * A column centred in the space it is given that scrolls once its content no longer fits (a large font size, a long
 * translation): the top of the lock screen and of a PIN approval, above a pad of fixed height.
 */
@Composable
fun CenteredScrollColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        Column(
            // At least as tall as the space, so short content stays centred; taller content scrolls.
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            content = content,
        )
    }
}

/** The main action of a step: full width, at least 56 dp tall (taller when the label wraps), with a spinner while [busy]. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).pressScale(interaction, pressedScale = 0.97f),
        interactionSource = interaction,
    ) {
        Crossfade(busy, animationSpec = tween(Motion.SHORT), label = "busy") { spinning ->
            Box(contentAlignment = Alignment.Center) {
                if (spinning) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                } else {
                    // Grows instead of clipping at a large font size or with a long translation.
                    Text(text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/**
 * A large icon on a tinted circle: the top of a result ("Sent", "Failed") or welcome screen.
 * It pops in when shown; a check mark then draws itself while rings and dots burst out behind it.
 */
@Composable
fun BadgeIcon(@DrawableRes icon: Int, container: Color, content: Color, modifier: Modifier = Modifier) {
    val success = icon == R.drawable.ic_check && LocalEntranceAnimations.current
    Box(modifier.size(96.dp), contentAlignment = Alignment.Center) {
        if (success) {
            val scheme = MaterialTheme.colorScheme
            SuccessBurst(
                colors = listOf(GalliumTheme.colors.success, scheme.primary, scheme.tertiary),
                modifier = Modifier.matchParentSize(),
                delayMillis = 150,
            )
        }
        Surface(modifier = Modifier.matchParentSize().popIn(), shape = CircleShape, color = container, contentColor = content) {
            Box(contentAlignment = Alignment.Center) {
                if (success) {
                    AnimatedCheck(content, Modifier.size(48.dp), delayMillis = 150)
                } else {
                    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

/** Badge, title and optional subtitle, centred: the top of a result screen. */
@Composable
fun ResultHeader(
    @DrawableRes icon: Int,
    container: Color,
    content: Color,
    title: String,
    subtitle: (@Composable () -> Unit)? = null,
) {
    BadgeIcon(icon, container, content)
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    subtitle?.invoke()
}
