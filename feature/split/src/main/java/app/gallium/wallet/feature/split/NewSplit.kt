package app.gallium.wallet.feature.split

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.chain.BillSplit
import app.gallium.wallet.core.chain.TokenAmount
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.BillShare
import app.gallium.wallet.core.data.Contact
import app.gallium.wallet.core.data.ContactRules
import app.gallium.wallet.core.data.SplitBill
import app.gallium.wallet.core.ui.amount.AmountKeys

/** Where the person is while making a bill. */
sealed interface NewSplitStep {
    /** "How much was the bill?" */
    data object Amount : NewSplitStep

    /** "Who shares it?" */
    data object People : NewSplitStep

    /** Typing one friend's own amount instead of an equal part. [text] is what is typed so far. */
    data class Share(val person: EvmAddress, val text: String) : NewSplitStep
}

/**
 * A bill being made. [chosen] keeps the order in which friends were ticked; [custom] holds the amounts typed by
 * hand (everyone else takes an equal part of the rest).
 */
data class NewSplitState(
    val step: NewSplitStep = NewSplitStep.Amount,
    val asset: Asset = Asset.USDC,
    val amountText: String = "",
    val contacts: List<Contact> = emptyList(),
    val chosen: List<EvmAddress> = emptyList(),
    val custom: Map<EvmAddress, TokenAmount> = emptyMap(),
    val includeMe: Boolean = true,
    val saving: Boolean = false,
    /** What the bill was for, as typed; optional. */
    val title: String = "",
) {
    /** The bill's amount, or null while it is empty, zero or not a number. A trailing "." ("40.") counts as "40". */
    val total: TokenAmount? get() = asset.parse(amountText.removeSuffix("."))?.takeIf { !it.isZero }

    /** Null while nobody is chosen or the amounts can't work (see [BillSplit.split]). */
    val parts: BillSplit.Parts?
        get() = total?.let { BillSplit.split(it, chosen.map(custom::get), includeMe) }

    /** What [person] would be asked for, if they are chosen and the split works. */
    fun shareOf(person: EvmAddress): TokenAmount? = chosen.indexOf(person).takeIf { it >= 0 }?.let { parts?.friends?.get(it) }

    /** The amount typed on the [NewSplitStep.Share] step, if it could be that friend's share. */
    val typedShare: TokenAmount?
        get() {
            val step = step as? NewSplitStep.Share ?: return null
            val amount = asset.parse(step.text.removeSuffix("."))?.takeIf { !it.isZero } ?: return null
            return amount.takeIf { copy(custom = custom + (step.person to it)).parts != null }
        }
}

/** Every change to [NewSplitState], as plain functions: easy to test without a ViewModel. */
internal object NewSplit {

    fun key(state: NewSplitState, key: Char): NewSplitState = when (val step = state.step) {
        NewSplitStep.Amount -> state.copy(amountText = AmountKeys.type(state.amountText, key))
        is NewSplitStep.Share -> state.copy(step = step.copy(text = AmountKeys.type(step.text, key)))
        NewSplitStep.People -> state
    }

    fun backspace(state: NewSplitState): NewSplitState = when (val step = state.step) {
        NewSplitStep.Amount -> state.copy(amountText = AmountKeys.backspace(state.amountText))
        is NewSplitStep.Share -> state.copy(step = step.copy(text = AmountKeys.backspace(step.text)))
        NewSplitStep.People -> state
    }

    /** Amounts typed for another asset mean nothing in this one (and have other decimals), so they are dropped. */
    fun asset(state: NewSplitState, asset: Asset): NewSplitState =
        if (asset == state.asset) state else state.copy(asset = asset, custom = emptyMap())

    fun toPeople(state: NewSplitState): NewSplitState = if (state.total == null) state else state.copy(step = NewSplitStep.People)

    fun toggle(state: NewSplitState, person: EvmAddress): NewSplitState =
        if (person in state.chosen) {
            state.copy(chosen = state.chosen - person, custom = state.custom - person)
        } else if (state.chosen.size >= MAX_PEOPLE) {
            state
        } else {
            state.copy(chosen = state.chosen + person)
        }

    fun title(state: NewSplitState, text: String): NewSplitState = state.copy(title = text.take(ContactRules.MAX_NAME))

    fun includeMe(state: NewSplitState, include: Boolean): NewSplitState = state.copy(includeMe = include)

    /** Opens the amount step for one chosen friend, starting from what they would pay now. */
    fun editShare(state: NewSplitState, person: EvmAddress): NewSplitState {
        if (person !in state.chosen) return state
        val current = state.custom[person] ?: state.shareOf(person)
        return state.copy(step = NewSplitStep.Share(person, current?.let(state.asset::plainText).orEmpty()))
    }

    fun confirmShare(state: NewSplitState): NewSplitState {
        val step = state.step as? NewSplitStep.Share ?: return state
        val amount = state.typedShare ?: return state
        return state.copy(step = NewSplitStep.People, custom = state.custom + (step.person to amount))
    }

    /** "Split equally": the friend goes back to an equal part. */
    fun clearShare(state: NewSplitState): NewSplitState {
        val step = state.step as? NewSplitStep.Share ?: return state
        return state.copy(step = NewSplitStep.People, custom = state.custom - step.person)
    }

    /** One step back; null when Back should leave the screen. */
    fun back(state: NewSplitState): NewSplitState? = when (state.step) {
        NewSplitStep.Amount -> null
        NewSplitStep.People -> state.copy(step = NewSplitStep.Amount)
        is NewSplitStep.Share -> state.copy(step = NewSplitStep.People)
    }

    /** Contacts that were deleted while the screen was open can't stay chosen. */
    fun contacts(state: NewSplitState, contacts: List<Contact>): NewSplitState {
        val known = contacts.mapTo(HashSet()) { it.address }
        return state.copy(contacts = contacts, chosen = state.chosen.filter { it in known }, custom = state.custom.filterKeys { it in known })
    }

    /** The finished bill, or null while the split doesn't work. */
    fun bill(state: NewSplitState, id: String, chainId: Long, now: Long): SplitBill? {
        val total = state.total ?: return null
        val parts = state.parts ?: return null
        val names = state.contacts.associate { it.address to it.name }
        val shares = state.chosen.mapIndexed { index, person ->
            BillShare(person, names[person] ?: return null, parts.friends[index])
        }
        return SplitBill(id, chainId, state.asset, total, now, shares, title = ContactRules.clean(state.title))
    }

    const val MAX_PEOPLE = 20
}
