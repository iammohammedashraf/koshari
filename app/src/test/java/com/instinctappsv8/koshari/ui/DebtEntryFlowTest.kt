package com.instinctappsv8.koshari.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddPerson
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.DebtDirection
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-061's entry form: what it writes, what it refuses, and what it leaves behind when it refuses.
 *
 * The person, the tracking account and the debt are one write, so a refusal has to leave the store
 * exactly as it was. The tests that matter most here are the refusals: a refused entry that left a
 * person and a zero-balance account behind would be visible in the app and impossible to remove.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DebtEntryFlowTest {

    @get:Rule
    val rule = createComposeRule()

    private val t = Instant.parse("2027-01-01T08:00:00Z")
    private val day = LocalDate.of(2026, 11, 1)

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build(),
    )

    /** A ledger with one bank account and nothing else. */
    private fun seeded(): LedgerStore {
        val s = store()
        s.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        AddAccount(s)("CIB", AccountKind.BANK, egp("10000"), "o", day, t)
        return s
    }

    private fun cib(s: LedgerStore) = s.readStored().accounts.values.first { it.name == "CIB" }

    private fun form(name: String, amount: String, funding: String, personId: String? = null) = DebtEntryForm(
        personId = personId,
        personName = name,
        direction = DebtDirection.LENT,
        amountText = amount,
        fundingAccountId = funding,
        dueDate = null,
    )

    @Test
    fun aRefusedEntryLeavesNoPersonAndNoAccount() {
        val s = seeded()
        // A debt whose tracking account is bound: the ledger will not lend from it, so the entry is
        // refused after the person and the tracking account would have been created.
        val sara = AddPerson(s)("Sara")
        val tracking = AddAccount(s)("Sara", AccountKind.CASH, egp("0"), "", day, t)
        LendMoney(s)("Sara", tracking.id, cib(s).id, egp("150"), day, t, sara.id, null)
        val peopleBefore = s.loadPeople()
        val accountsBefore = s.readStored().accounts.size
        val debtsBefore = s.loadDebts().size

        val outcome = DebtEntryFlow.submit(s, form("Hala", "50", tracking.id), peopleBefore, day, t)

        assertEquals(DebtEntryOutcome.Refused(listOf(DebtEntryError.REFUSED)), outcome)
        assertEquals("a refused entry must not add a person", peopleBefore, s.loadPeople())
        assertEquals("a refused entry must not add an account", accountsBefore, s.readStored().accounts.size)
        assertEquals(debtsBefore, s.loadDebts().size)
    }

    @Test
    fun aSavedEntryWritesThePersonTheAccountAndTheDebt() {
        val s = seeded()
        val outcome = DebtEntryFlow.submit(s, form("Hala", "50", cib(s).id), s.loadPeople(), day, t)

        val debt = (outcome as DebtEntryOutcome.Saved).debt
        val hala = s.loadPeople().single()
        assertEquals("Hala", hala.name)
        assertEquals(hala.id, debt.personId)
        assertEquals(listOf("Hala"), s.readStored().accounts.values.filter { it.id == debt.trackingAccountId }.map { it.name })
        assertEquals(1, s.loadDebts().size)
    }

    @Test
    fun aTypedNameTwoPeopleShareIsRefusedRatherThanBoundToTheFirst() {
        val s = seeded()
        val first = AddPerson(s)("Sara", "Family")
        AddPerson(s)("Sara", "Work")
        val peopleBefore = s.loadPeople()

        val outcome = DebtEntryFlow.submit(s, form("Sara", "50", cib(s).id), peopleBefore, day, t)

        assertEquals(DebtEntryOutcome.Refused(listOf(DebtEntryError.PERSON_AMBIGUOUS)), outcome)
        assertEquals(peopleBefore, s.loadPeople())
        assertEquals(0, s.loadDebts().size)
        // The picked id is never ambiguous: the user chose one of the two by tapping it.
        val picked = DebtEntryFlow.submit(s, form("Sara", "50", cib(s).id, first.id), peopleBefore, day, t)
        assertEquals(first.id, (picked as DebtEntryOutcome.Saved).debt.personId)
    }

    @Test
    fun aTypedNameOnePersonHasReusesThatPerson() {
        val s = seeded()
        val sara = AddPerson(s)("Sara")
        val outcome = DebtEntryFlow.submit(s, form(" sara ", "50", cib(s).id), s.loadPeople(), day, t)

        assertEquals(sara.id, (outcome as DebtEntryOutcome.Saved).debt.personId)
        assertEquals(listOf("Sara"), s.loadPeople().map { it.name })
    }

    @Test
    fun thePickerOffersEveryPersonNotTheFirstEight() {
        val s = seeded()
        (1..10).forEach { AddPerson(s)("Person $it") }
        rule.setContent { MaterialTheme { Surface { DebtEntryScreen(repo = s, onSaved = {}, onCancel = {}) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Person 1").fetchSemanticsNodes().isNotEmpty()
        }
        // Every one of the ten, not just the last: a picker that dropped one in the middle would
        // still show the tenth and would still hide a person.
        (1..10).forEach { n ->
            assertTrue(
                "the picker must offer Person $n",
                rule.onAllNodesWithText("Person $n").fetchSemanticsNodes().isNotEmpty(),
            )
        }
    }

    /**
     * 294 gap 3: the fixture used to seed only Cash, which is also the account the screen loads by
     * default, so the assertion held whether or not the choice was restored. A second account sorts
     * after Cash, so choosing it can only survive the recreation if the choice was actually kept.
     */
    @Test
    fun theChosenAccountSurvivesAnActivityRecreation() {
        val s = seeded()
        AddAccount(s)("Cash", AccountKind.CASH, egp("0"), "", day, t)
        AddAccount(s)("Vodafone Cash", AccountKind.WALLET, egp("0"), "", day, t)
        val restorer = StateRestorationTester(rule)
        restorer.setContent { MaterialTheme { Surface { DebtEntryScreen(repo = s, onSaved = {}, onCancel = {}) } } }
        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Vodafone Cash").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Vodafone Cash").performClick()

        restorer.emulateSavedInstanceStateRestore()

        rule.waitUntil(timeoutMillis = UI_WAIT_MILLIS) {
            rule.onAllNodesWithText("Vodafone Cash").fetchSemanticsNodes().isNotEmpty()
        }
        // The load defaults the account to the first selectable one, which is Cash; the choice made
        // before the recreation has to win over that default, or a rotation moves the entry.
        rule.onNodeWithText("Vodafone Cash").assertIsSelected()
    }

    @Test
    fun aSharedNameIsLabelledWithTheFolderSoTheTwoCanBeToldApart() {
        val a = com.instinctappsv8.koshari.plans.Person("a", "Sara", "Family")
        val b = com.instinctappsv8.koshari.plans.Person("b", "Sara", "Work")
        val c = com.instinctappsv8.koshari.plans.Person("c", "Omar", null)
        assertEquals("Sara · Family", personChipLabel(a, listOf(a, b, c), "No folder"))
        assertEquals("Sara · Work", personChipLabel(b, listOf(a, b, c), "No folder"))
        assertEquals("Omar", personChipLabel(c, listOf(a, b, c), "No folder"))
    }

    @Test
    fun anEntryWithNoAmountIsRefusedBeforeAnythingIsRead() {
        val s = seeded()
        val outcome = DebtEntryFlow.submit(s, form("Hala", "", cib(s).id), s.loadPeople(), day, t)
        assertEquals(DebtEntryOutcome.Refused(listOf(DebtEntryError.AMOUNT_INVALID)), outcome)
        assertTrue(s.loadPeople().isEmpty())
    }
}
