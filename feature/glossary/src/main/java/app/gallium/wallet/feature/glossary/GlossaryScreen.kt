package app.gallium.wallet.feature.glossary

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.ui.GroupedTile
import app.gallium.wallet.core.ui.ListGroup
import app.gallium.wallet.core.ui.R as CoreUiR
import app.gallium.wallet.core.ui.motion.Motion
import app.gallium.wallet.core.ui.theme.GalliumTheme

/**
 * The glossary: every term with a one-line title; a tap opens its plain-language meaning.
 * [open] is the term to show opened and scrolled into view (a link from another screen); null = all closed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlossaryScreen(onBack: () -> Unit, modifier: Modifier = Modifier, open: GlossaryTerm? = null) {
    val listState = rememberLazyListState()
    val terms = GlossaryTerm.entries
    LaunchedEffect(open) {
        // +1: the intro line is the first item.
        open?.let { listState.scrollToItem(terms.indexOf(it) + 1) }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.glossary_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(CoreUiR.drawable.ic_arrow_back), stringResource(CoreUiR.string.navigate_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "intro") {
                Text(
                    stringResource(R.string.glossary_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            // One tile per term, each its own group so a tile can grow without moving the shape of its neighbours.
            items(terms, key = { it.id }) { term ->
                ListGroup(animateSize = false) { TermTile(term, startOpen = term == open) }
            }
        }
    }
}

@Composable
private fun TermTile(term: GlossaryTerm, startOpen: Boolean) {
    var expanded by rememberSaveable(term.id) { mutableStateOf(startOpen) }
    val title = stringResource(term.title)
    val state = stringResource(if (expanded) R.string.glossary_collapse else R.string.glossary_expand)
    GroupedTile(onClick = { expanded = !expanded }) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .semantics(mergeDescendants = true) { stateDescription = state },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(
                    painterResource(if (expanded) CoreUiR.drawable.ic_expand_less else CoreUiR.drawable.ic_expand_more),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
            AnimatedVisibility(
                expanded,
                // Opens downwards from the title, so the first line is the first one to show.
                enter = expandVertically(Motion.snappy(), expandFrom = Alignment.Top) + fadeIn(Motion.snappy()),
                exit = shrinkVertically(Motion.snappy(), shrinkTowards = Alignment.Top) + fadeOut(Motion.snappy()),
            ) {
                Text(
                    stringResource(term.meaning),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GlossaryPreview() {
    GalliumTheme { GlossaryScreen(onBack = {}, open = GlossaryTerm.NETWORK_FEE) }
}
