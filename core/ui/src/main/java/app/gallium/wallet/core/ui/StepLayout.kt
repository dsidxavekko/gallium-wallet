package app.gallium.wallet.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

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

/** The main action of a step: full width, tall, with a spinner while [busy]. */
@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    Button(onClick = onClick, enabled = enabled && !busy, modifier = modifier.fillMaxWidth().height(56.dp)) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** A large icon on a tinted circle: the top of a result ("Sent", "Failed") or welcome screen. */
@Composable
fun BadgeIcon(@DrawableRes icon: Int, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.size(96.dp), shape = CircleShape, color = container, contentColor = content) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(48.dp))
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
