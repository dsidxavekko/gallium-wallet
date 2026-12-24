package app.gallium.wallet.feature.onboarding

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.ui.theme.GalliumTheme
import app.gallium.wallet.core.ui.R as CoreUiR

/** Callbacks of the import screen, grouped to keep the composable signature short. */
internal class ImportActions(
    val onKey: (Char) -> Unit,
    val onBackspace: () -> Unit,
    val onNext: () -> Unit,
    val onSuggestion: (String) -> Unit,
    val onSlot: (Int) -> Unit,
    val onWordCount: (Int) -> Unit,
    val onPaste: (String) -> Unit,
    val onContinue: () -> Unit,
)

/**
 * Phrase input with an in-app keyboard: the system keyboard is never opened, so third-party
 * keyboards cannot see or learn the words.
 */
@Composable
internal fun ImportStep(step: OnboardingStep.Import, actions: ImportActions) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.onboarding_import_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            WordCountSwitch(selected = step.entry.words.size, onSelect = actions.onWordCount)
        }

        WordSlots(step = step, onSlot = actions.onSlot, modifier = Modifier.weight(1f))

        StatusLine(step)

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            step.suggestions.forEach { word ->
                SuggestionChip(
                    onClick = { actions.onSuggestion(word) },
                    label = { Text(word, fontFamily = FontFamily.Monospace) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { readAndClearClipboard(context)?.let(actions.onPaste) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(painterResource(CoreUiR.drawable.ic_content_paste), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.onboarding_import_paste))
            }
            Button(
                onClick = actions.onContinue,
                enabled = step.canContinue,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.onboarding_import_continue)) }
        }

        PhraseKeyboard(onKey = actions.onKey, onBackspace = actions.onBackspace, onNext = actions.onNext)
    }
}

@Composable
private fun WordCountSwitch(selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        listOf(12, 24).forEachIndexed { i, count ->
            SegmentedButton(
                selected = selected == count,
                onClick = { onSelect(count) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
                label = { Text(count.toString()) },
            )
        }
    }
}

@Composable
private fun WordSlots(step: OnboardingStep.Import, onSlot: (Int) -> Unit, modifier: Modifier) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(step.entry.current) { gridState.animateScrollToItem(step.entry.current) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(step.entry.words) { index, word ->
            val isCurrent = index == step.entry.current
            val isInvalid = index in step.invalid
            val colors = MaterialTheme.colorScheme
            OutlinedCard(
                onClick = { onSlot(index) },
                border = BorderStroke(
                    width = if (isCurrent) 2.dp else 1.dp,
                    color = when {
                        isInvalid -> colors.error
                        isCurrent -> colors.primary
                        else -> colors.outlineVariant
                    },
                ),
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                    Text(
                        "${index + 1}",
                        modifier = Modifier.width(22.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        text = if (isCurrent) "$word▏" else word,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = if (isInvalid) colors.error else colors.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(step: OnboardingStep.Import) {
    val text = when {
        step.invalid.isNotEmpty() -> stringResource(
            R.string.onboarding_import_unknown_words,
            step.invalid.sorted().joinToString(", ") { "#${it + 1}" },
        )
        step.badChecksum -> stringResource(R.string.onboarding_import_bad_checksum)
        else -> null
    }
    if (text != null) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun PhraseKeyboard(onKey: (Char) -> Unit, onBackspace: () -> Unit, onNext: () -> Unit) {
    val delete = stringResource(CoreUiR.string.pin_delete)
    val nextWord = stringResource(R.string.onboarding_import_next_word)
    // The words are English: the keyboard reads left to right in every app language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("qwertyuiop", "asdfghjkl").forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { c -> Key(c.toString(), Modifier.weight(1f)) { onKey(c) } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Key("⌫", Modifier.weight(1.5f), description = delete, onClick = onBackspace)
                "zxcvbnm".forEach { c -> Key(c.toString(), Modifier.weight(1f)) { onKey(c) } }
                Key("→", Modifier.weight(1.5f), description = nextWord, onClick = onNext)
            }
        }
    }
}

@Composable
private fun Key(label: String, modifier: Modifier, description: String? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .height(44.dp)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        }
    }
}

/** Reads the clipboard once and clears it, so the phrase does not stay there for other apps. */
private fun readAndClearClipboard(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
    // Wiped only when it looks like a phrase (several words): a single copied word or address is not worth destroying.
    if (text != null && text.trim().split(Regex("\\s+")).size >= MIN_WORDS_TO_CLEAR) clipboard.clearPrimaryClip()
    return text
}

@Composable
internal fun ConfirmImportStep(address: EvmAddress, onImport: () -> Unit, onEdit: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(32.dp))
            Text(stringResource(R.string.onboarding_confirm_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.onboarding_confirm_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedCard(Modifier.fillMaxWidth()) {
                Text(
                    address.checksummed,
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onImport, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.onboarding_confirm_import), style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = onEdit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                contentPadding = PaddingValues(),
            ) { Text(stringResource(R.string.onboarding_confirm_edit)) }
        }
    }
}

@Preview(showBackground = true, heightDp = 780)
@Composable
private fun ImportStepPreview() {
    val entry = PhraseEntry.empty().paste("legal winner thank year wave sausag").select(5)
    GalliumTheme {
        ImportStep(
            step = OnboardingStep.Import(entry, listOf("sausage"), invalid = emptySet(), badChecksum = false),
            actions = ImportActions({}, {}, {}, {}, {}, {}, {}, {}),
        )
    }
}

/** A paste of at least this many words is taken for a recovery phrase, and the clipboard is wiped after it. */
private const val MIN_WORDS_TO_CLEAR = 3
