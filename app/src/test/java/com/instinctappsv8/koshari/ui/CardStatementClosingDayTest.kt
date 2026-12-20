package com.instinctappsv8.koshari.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.plans.CardStatements
import com.instinctappsv8.koshari.plans.IssuedStatement
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-044 (DR-005): a statement may be issued only after its closing date has fully ended. These
 * tests cover the refusal itself, the date the screen offers on the closing day, and the copy the
 * screen draws in both languages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CardStatementClosingDayTest {

    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    /** A card whose statement day is the 15th, with one purchase inside the January cycle. */
    private fun store(): LedgerStore {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val store = LedgerStore(db)
        store.saveCategories(
            listOf(
                Category("o", "Opening", CategoryKind.OPENING_BALANCE),
                Category("f", "Food", CategoryKind.EXPENSE),
            ),
        )
        AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)(
            "Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5,
        )
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        return store
    }

    private fun cardId(store: LedgerStore): String =
        store.readStored().accounts.values.first { it.statementDay != null }.id

    @Test
    fun theScreenOffersTheNextDayOnTheClosingDay() {
        assertEquals(LocalDate.of(2027, 1, 16), closingDayIssueDate(LocalDate.of(2027, 1, 15), 15))
    }

    @Test
    fun theScreenOffersNothingOnAnyOtherDay() {
        assertNull(closingDayIssueDate(LocalDate.of(2027, 1, 14), 15))
        assertNull(closingDayIssueDate(LocalDate.of(2027, 1, 16), 15))
        assertNull(closingDayIssueDate(LocalDate.of(2027, 1, 20), 15))
    }

    @Test
    fun issuingOnTheClosingDayIsRefused() {
        val store = store()
        try {
            IssueStatement(store)(cardId(store), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 15), 900L)
            fail("a statement closing today was issued")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message ?: "", (e.message ?: "").contains("2027-01-15"))
        }
        assertNull(store.loadIssuedStatement(cardId(store), LocalDate.of(2027, 1, 15)))
    }

    @Test
    fun issuingTheDayAfterTheClosingDayIsAccepted() {
        val store = store()
        IssueStatement(store)(cardId(store), LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 16), 901L)
        assertTrue(store.loadIssuedStatement(cardId(store), LocalDate.of(2027, 1, 15)) != null)
    }

    /**
     * DIR-08: the amount is read from the ledger and stored by a second step, and the store re-reads
     * the ledger inside the transaction that inserts the snapshot. When the ledger moved in between,
     * the refusal has to arrive as the error the screen already draws: CardStatementScreen catches
     * IllegalArgumentException around IssueStatement and shows its message. Nothing may be stored.
     */
    @Test
    fun aStatementTheLedgerMovedUnderIsRefusedWithTheMessageTheScreenDraws() {
        val store = store()
        val id = cardId(store)
        val closing = LocalDate.of(2027, 1, 15)
        val owed = CardStatements.statementFor(store.readStored(), id, closing, closing).owedAtClosing
        assertEquals(egp("2500.00"), owed)
        // A pre-closing entry lands after the amount was read.
        AddExpense(store)(id, "f", egp("100"), LocalDate.of(2027, 1, 12), t)
        try {
            store.saveIssuedStatement(
                IssuedStatement(id, closing, 15, 5, LocalDate.of(2027, 2, 5), 902L, owedAtClosing = owed),
            )
            fail("a statement the ledger no longer agrees with was stored")
        } catch (e: IllegalArgumentException) {
            assertTrue("the refusal carries no message for the screen to show", (e.message ?: "").isNotBlank())
        }
        assertNull(store.loadIssuedStatement(id, closing))
    }

    @Test
    @Config(qualifiers = "en-rGB")
    fun theClosingDayNoticeNamesTheNextDateInEnglish() {
        val text = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.statement_closes_today, "16 Jan 2027")
        assertTrue(text, text.contains("16 Jan 2027"))
        assertTrue(text, text.contains("closes today"))
    }

    @Test
    @Config(qualifiers = "ar")
    fun theClosingDayNoticeNamesTheNextDateInArabic() {
        val text = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.statement_closes_today, "16 يناير 2027")
        assertTrue(text, text.contains("16 يناير 2027"))
        assertTrue(text, text.contains("اليوم"))
    }
}
