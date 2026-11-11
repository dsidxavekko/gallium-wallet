package app.gallium.wallet.feature.split

import app.gallium.wallet.core.chain.Asset
import app.gallium.wallet.core.crypto.EvmAddress
import app.gallium.wallet.core.data.Contact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewSplitTest {

    private val anna = EvmAddress("0x70997970C51812dc3A010C7d01b50e0d17dc79C8")
    private val bob = EvmAddress("0x58A57ed9d8d624cBD12e2C467D34787555bB1b25")
    private val mom = EvmAddress("0x15d34AAf54267DB7D7c367839AAf71A00a2C6A65")
    private val contacts = listOf(Contact("Anna", anna), Contact("Bob", bob), Contact("Mom", mom))

    private fun usd(text: String) = Asset.USDC.parse(text)!!

    private fun typed(keys: String, from: NewSplitState = NewSplit.contacts(NewSplitState(), contacts)) =
        keys.fold(from) { state, key -> NewSplit.key(state, key) }

    /** $40 typed, on the people step. */
    private fun people() = NewSplit.toPeople(typed("40"))

    @Test
    fun cannotContinueWithoutAnAmount() {
        assertEquals(NewSplitStep.Amount, NewSplit.toPeople(typed("")).step)
        assertEquals(NewSplitStep.Amount, NewSplit.toPeople(typed("0.00")).step)
        assertEquals(NewSplitStep.People, NewSplit.toPeople(typed("40.")).step)
        assertEquals(usd("40"), typed("40.").total)
    }

    @Test
    fun tickedFriendsShareEquallyWithMe() {
        val state = NewSplit.toggle(NewSplit.toggle(NewSplit.toggle(people(), anna), bob), mom)
        assertEquals(usd("10"), state.shareOf(anna))
        assertEquals(usd("10"), state.parts!!.mine)
        // Without me the three of them cover it all.
        val withoutMe = NewSplit.includeMe(state, false)
        assertEquals(usd("13.33"), withoutMe.shareOf(bob))
        assertEquals(usd("0.01"), withoutMe.parts!!.mine)
    }

    @Test
    fun nobodyTickedMeansNoSplit() {
        assertNull(people().parts)
        assertNull(people().shareOf(anna))
    }

    @Test
    fun untickingAFriendForgetsTheirTypedAmount() {
        var state = NewSplit.toggle(NewSplit.toggle(people(), anna), bob)
        state = NewSplit.confirmShare(typed("5", NewSplit.editShare(state, anna).let { it.copy(step = NewSplitStep.Share(anna, "")) }))
        assertEquals(usd("5"), state.custom[anna])
        state = NewSplit.toggle(state, anna)
        assertEquals(listOf(bob), state.chosen)
        assertTrue(state.custom.isEmpty())
    }

    @Test
    fun editingStartsFromTheCurrentShare() {
        val state = NewSplit.editShare(NewSplit.toggle(people(), anna), anna)
        assertEquals(NewSplitStep.Share(anna, "20"), state.step)
        // Somebody who isn't ticked can't be edited.
        assertEquals(NewSplitStep.People, NewSplit.editShare(people(), bob).step)
    }

    @Test
    fun aTypedShareChangesEveryoneElsesPart() {
        var state = NewSplit.toggle(NewSplit.toggle(people(), anna), bob)
        state = NewSplit.editShare(state, anna).copy(step = NewSplitStep.Share(anna, ""))
        state = NewSplit.confirmShare(typed("20", state))
        assertEquals(NewSplitStep.People, state.step)
        assertEquals(usd("20"), state.shareOf(anna))
        assertEquals(usd("10"), state.shareOf(bob))
        assertEquals(usd("10"), state.parts!!.mine)
    }

    @Test
    fun aShareBiggerThanTheBillIsNotAccepted() {
        var state = NewSplit.toggle(people(), anna)
        state = typed("40.01", state.copy(step = NewSplitStep.Share(anna, "")))
        assertNull(state.typedShare)
        assertTrue(NewSplit.confirmShare(state).step is NewSplitStep.Share)
        // Exactly the bill is fine when nobody else needs a part.
        val whole = typed("40", NewSplit.toggle(people(), anna).copy(step = NewSplitStep.Share(anna, "")))
        assertEquals(usd("40"), whole.typedShare)
        // But not when Bob would be left with nothing.
        val twoPeople = NewSplit.toggle(NewSplit.toggle(people(), anna), bob)
        assertNull(typed("40", twoPeople.copy(step = NewSplitStep.Share(anna, ""))).typedShare)
    }

    @Test
    fun splitEquallyDropsTheTypedAmount() {
        var state = NewSplit.toggle(people(), anna)
        state = NewSplit.confirmShare(typed("5", state.copy(step = NewSplitStep.Share(anna, ""))))
        state = NewSplit.clearShare(NewSplit.editShare(state, anna))
        assertTrue(state.custom.isEmpty())
        assertEquals(usd("20"), state.shareOf(anna))
    }

    @Test
    fun changingTheAssetDropsTypedAmounts() {
        var state = NewSplit.toggle(people(), anna)
        state = NewSplit.confirmShare(typed("5", state.copy(step = NewSplitStep.Share(anna, ""))))
        assertEquals(state, NewSplit.asset(state, Asset.USDC))
        val euros = NewSplit.asset(state, Asset.EURC)
        assertTrue(euros.custom.isEmpty())
        assertEquals(Asset.EURC.parse("20"), euros.shareOf(anna))
    }

    @Test
    fun backGoesOneStepAndThenOut() {
        val share = NewSplit.editShare(NewSplit.toggle(people(), anna), anna)
        val toPeople = NewSplit.back(share)!!
        assertEquals(NewSplitStep.People, toPeople.step)
        val toAmount = NewSplit.back(toPeople)!!
        assertEquals(NewSplitStep.Amount, toAmount.step)
        // The amount and the ticks survive going back.
        assertEquals("40", toAmount.amountText)
        assertEquals(listOf(anna), toAmount.chosen)
        assertNull(NewSplit.back(toAmount))
    }

    @Test
    fun aDeletedContactIsNoLongerChosen() {
        val state = NewSplit.toggle(NewSplit.toggle(people(), anna), bob)
        val after = NewSplit.contacts(state, contacts.filter { it.address != anna })
        assertEquals(listOf(bob), after.chosen)
    }

    @Test
    fun noMoreThanTheLimitCanBeTicked() {
        val many = (1..NewSplit.MAX_PEOPLE + 5).map { EvmAddress.fromAnyCase("0x" + it.toString(16).padStart(40, '0')) }
        val state = many.fold(people()) { state, person -> NewSplit.toggle(state, person) }
        assertEquals(NewSplit.MAX_PEOPLE, state.chosen.size)
    }

    @Test
    fun buildsTheBill() {
        var state = NewSplit.toggle(NewSplit.toggle(people(), bob), anna)
        state = NewSplit.confirmShare(typed("12.5", state.copy(step = NewSplitStep.Share(anna, ""))))
        val bill = NewSplit.bill(state, "id-1", 5042002, now = 777)!!
        assertEquals("id-1", bill.id)
        assertEquals(5042002L, bill.chainId)
        assertEquals(777L, bill.createdAt)
        assertEquals(usd("40"), bill.total)
        // In the order they were ticked, with the names from contacts, nobody paid yet.
        assertEquals(listOf("Bob" to usd("13.75"), "Anna" to usd("12.5")), bill.shares.map { it.name to it.amount })
        assertTrue(bill.shares.all { it.paid == null })
    }

    @Test
    fun noBillWhileTheSplitDoesNotWork() {
        assertNull(NewSplit.bill(people(), "id", 1, 1))
        assertNull(NewSplit.bill(typed(""), "id", 1, 1))
    }

    @Test
    fun billViewUsesCurrentNamesAndBuildsALinkPerShare() {
        val state = NewSplit.toggle(NewSplit.toggle(people(), anna), bob)
        val bill = NewSplit.bill(state, "id", 5042002, 1)!!
        val me = EvmAddress("0xf39Fd6e51aad88F6F4ce6aB8827279cffFb92266")
        // Anna was renamed, Bob was deleted from contacts.
        val view = billView(bill, listOf(Contact("Anna K", anna)), app.gallium.wallet.core.chain.ArcNetwork.TESTNET, me)
        assertEquals(listOf("Anna K", "Bob"), view.people.map { it.name })
        assertEquals("ethereum:${me.checksummed}@5042002?value=13330000000000000000", view.people[0].link)
        assertEquals(usd("13.34"), view.mine)
    }
}
