package app.gallium.wallet.core.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.motion.Motion

/**
 * A group of rows on tinted tiles, like Android's own settings: big corners on the outside of the group,
 * small ones between tiles, a thin gap showing the background. Separates content without lines or borders.
 * [animateSize] is off for a group whose content animates its own height: two animations would chase each other.
 */
@Composable
fun ListGroup(modifier: Modifier = Modifier, animateSize: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(
        // Rows that appear or go away (a contact match, a removed permission) grow and shrink the group smoothly.
        modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
            .then(if (animateSize) Modifier.animateContentSize(Motion.snappy()) else Modifier),
        verticalArrangement = Arrangement.spacedBy(GroupGap),
        content = content,
    )
}

/** One tile of a [ListGroup] with free-form content. */
@Composable
fun GroupedTile(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(TileShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        color = groupTileColor(),
        content = content,
    )
}

/**
 * One row of a [ListGroup] on a tile, laid out like a standard list item, but the icon and the trailing part are always
 * centred: the standard one moves them to the top as soon as the text takes three lines, so neighbours don't line up.
 */
@Composable
fun GroupedItem(
    headline: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    overline: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    GroupedTile(modifier = modifier, onClick = onClick) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (supporting != null || overline != null) 72.dp else 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            leading?.let { Slot(muted, LocalTextStyle.current, it) }
            Column(Modifier.weight(1f)) {
                overline?.let { Slot(muted, MaterialTheme.typography.labelSmall, it) }
                Slot(MaterialTheme.colorScheme.onSurface, MaterialTheme.typography.bodyLarge, headline)
                supporting?.let { Slot(muted, MaterialTheme.typography.bodyMedium, it) }
            }
            trailing?.let { Slot(muted, MaterialTheme.typography.labelSmall, it) }
        }
    }
}

@Composable
private fun Slot(color: Color, style: TextStyle, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color) { ProvideTextStyle(style, content) }

/**
 * One tile of label → value rows ("Date · Today, 11:50 AM"): short facts read at a glance,
 * without a tile per fact. Put [DetailRow]s inside.
 */
@Composable
fun DetailRows(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GroupedTile(modifier) {
        Column(Modifier.padding(vertical = 8.dp), content = content)
    }
}

/**
 * A label on the left, its value on the right; an optional [note] under the label explains it, and [explain]
 * (a [TermIds] id) adds a "What is this?" link to that glossary term.
 */
@Composable
fun DetailRow(label: String, value: @Composable () -> Unit, modifier: Modifier = Modifier, note: String? = null, explain: String? = null) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            explain?.let { ExplainLink(it, Modifier.offset(x = (-12).dp)) }
        }
        ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.End)) { value() }
    }
}

/** A small coloured title over a group ("Assets", "Today"), with an optional action on the right ("See all"). */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

/** Tile colour: a step above the background in every theme (Black keeps tinted tiles on true black). */
@Composable
fun groupTileColor(): Color = MaterialTheme.colorScheme.surfaceContainer

private val GroupGap = 2.dp
private val TileShape = RoundedCornerShape(4.dp)
