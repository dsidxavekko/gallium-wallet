package app.gallium.wallet.core.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * Stable glossary term ids, shared by the glossary (which owns the texts) and every screen that links to one.
 * They live here because feature modules can't depend on each other.
 */
object TermIds {
    const val WALLET = "wallet"
    const val RECOVERY_PHRASE = "recovery-phrase"
    const val PIN = "pin"
    const val ADDRESS = "address"
    const val USDC = "usdc"
    const val EURC = "eurc"
    const val USYC = "usyc"
    const val ARC = "arc"
    const val NETWORK_FEE = "network-fee"
    const val TESTNET = "testnet"
    const val MAINNET = "mainnet"
    const val TOKEN = "token"
    const val PERMISSION = "permission"
    const val TRANSACTION = "transaction"
    const val CONTRACT = "contract"
    const val FAUCET = "faucet"
    const val LOOK_ALIKE = "look-alike-address"
    const val STABLECOIN = "stablecoin"
    const val SWAP = "swap"
    const val EXPLORER = "block-explorer"
    const val JUNK_TOKEN = "junk-token"
    const val PAYMENT_NOTE = "payment-note"
    const val UNLIMITED_PERMISSION = "unlimited-permission"
}

/**
 * Opens the glossary at a term (by its [TermIds] id). The app provides it; where nothing does (previews, tests)
 * the "What is this?" links simply don't show.
 */
val LocalExplain = compositionLocalOf<((String) -> Unit)?> { null }

/** A quiet "What is this?" link to the glossary entry [termId]; shows nothing when no glossary is available. */
@Composable
fun ExplainLink(termId: String, modifier: Modifier = Modifier) {
    val explain = LocalExplain.current ?: return
    TextButton(onClick = { explain(termId) }, modifier = modifier.heightIn(min = 40.dp)) {
        Text(stringResource(R.string.explain_link), style = MaterialTheme.typography.labelLarge)
    }
}
