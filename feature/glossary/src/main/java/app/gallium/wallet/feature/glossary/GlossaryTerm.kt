package app.gallium.wallet.feature.glossary

import androidx.annotation.StringRes

/**
 * A word the app uses that a beginner may not know, with a plain-language meaning.
 * [id] is stable: it goes into the navigation route, so other screens can open the glossary at one term.
 */
enum class GlossaryTerm(val id: String, @StringRes val title: Int, @StringRes val meaning: Int) {
    WALLET("wallet", R.string.term_wallet, R.string.term_wallet_meaning),
    RECOVERY_PHRASE("recovery-phrase", R.string.term_recovery_phrase, R.string.term_recovery_phrase_meaning),
    PIN("pin", R.string.term_pin, R.string.term_pin_meaning),
    ADDRESS("address", R.string.term_address, R.string.term_address_meaning),
    USDC("usdc", R.string.term_usdc, R.string.term_usdc_meaning),
    EURC("eurc", R.string.term_eurc, R.string.term_eurc_meaning),
    USYC("usyc", R.string.term_usyc, R.string.term_usyc_meaning),
    ARC("arc", R.string.term_arc, R.string.term_arc_meaning),
    NETWORK_FEE("network-fee", R.string.term_network_fee, R.string.term_network_fee_meaning),
    TESTNET("testnet", R.string.term_testnet, R.string.term_testnet_meaning),
    MAINNET("mainnet", R.string.term_mainnet, R.string.term_mainnet_meaning),
    TOKEN("token", R.string.term_token, R.string.term_token_meaning),
    PERMISSION("permission", R.string.term_permission, R.string.term_permission_meaning),
    TRANSACTION("transaction", R.string.term_transaction, R.string.term_transaction_meaning),
    CONTRACT("contract", R.string.term_contract, R.string.term_contract_meaning),
    FAUCET("faucet", R.string.term_faucet, R.string.term_faucet_meaning),
    LOOK_ALIKE("look-alike-address", R.string.term_look_alike, R.string.term_look_alike_meaning),
    ;

    companion object {
        /** Navigation argument that carries a term's [id]. */
        const val ARG = "term"

        /** The term with this [id], or null for an unknown or missing one (a stale link opens the plain list). */
        fun byId(id: String?): GlossaryTerm? = entries.firstOrNull { it.id == id }
    }
}
