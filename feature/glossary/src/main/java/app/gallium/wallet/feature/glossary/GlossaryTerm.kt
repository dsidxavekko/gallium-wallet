package app.gallium.wallet.feature.glossary

import androidx.annotation.StringRes
import app.gallium.wallet.core.ui.TermIds

/**
 * A word the app uses that a beginner may not know, with a plain-language meaning.
 * [id] is stable: it goes into the navigation route, so other screens can open the glossary at one term.
 */
enum class GlossaryTerm(val id: String, @StringRes val title: Int, @StringRes val meaning: Int) {
    WALLET(TermIds.WALLET, R.string.term_wallet, R.string.term_wallet_meaning),
    RECOVERY_PHRASE(TermIds.RECOVERY_PHRASE, R.string.term_recovery_phrase, R.string.term_recovery_phrase_meaning),
    PIN(TermIds.PIN, R.string.term_pin, R.string.term_pin_meaning),
    ADDRESS(TermIds.ADDRESS, R.string.term_address, R.string.term_address_meaning),
    USDC(TermIds.USDC, R.string.term_usdc, R.string.term_usdc_meaning),
    EURC(TermIds.EURC, R.string.term_eurc, R.string.term_eurc_meaning),
    USYC(TermIds.USYC, R.string.term_usyc, R.string.term_usyc_meaning),
    ARC(TermIds.ARC, R.string.term_arc, R.string.term_arc_meaning),
    NETWORK_FEE(TermIds.NETWORK_FEE, R.string.term_network_fee, R.string.term_network_fee_meaning),
    TESTNET(TermIds.TESTNET, R.string.term_testnet, R.string.term_testnet_meaning),
    MAINNET(TermIds.MAINNET, R.string.term_mainnet, R.string.term_mainnet_meaning),
    TOKEN(TermIds.TOKEN, R.string.term_token, R.string.term_token_meaning),
    PERMISSION(TermIds.PERMISSION, R.string.term_permission, R.string.term_permission_meaning),
    TRANSACTION(TermIds.TRANSACTION, R.string.term_transaction, R.string.term_transaction_meaning),
    CONTRACT(TermIds.CONTRACT, R.string.term_contract, R.string.term_contract_meaning),
    FAUCET(TermIds.FAUCET, R.string.term_faucet, R.string.term_faucet_meaning),
    LOOK_ALIKE(TermIds.LOOK_ALIKE, R.string.term_look_alike, R.string.term_look_alike_meaning),
    STABLECOIN(TermIds.STABLECOIN, R.string.term_stablecoin, R.string.term_stablecoin_meaning),
    SWAP(TermIds.SWAP, R.string.term_swap, R.string.term_swap_meaning),
    EXPLORER(TermIds.EXPLORER, R.string.term_explorer, R.string.term_explorer_meaning),
    JUNK_TOKEN(TermIds.JUNK_TOKEN, R.string.term_junk_token, R.string.term_junk_token_meaning),
    PAYMENT_NOTE(TermIds.PAYMENT_NOTE, R.string.term_payment_note, R.string.term_payment_note_meaning),
    UNLIMITED_PERMISSION(TermIds.UNLIMITED_PERMISSION, R.string.term_unlimited_permission, R.string.term_unlimited_permission_meaning),
    ;

    companion object {
        /** Navigation argument that carries a term's [id]. */
        const val ARG = "term"

        /** The term with this [id], or null for an unknown or missing one (a stale link opens the plain list). */
        fun byId(id: String?): GlossaryTerm? = entries.firstOrNull { it.id == id }
    }
}
