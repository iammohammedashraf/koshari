package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddExpense
import com.instinctappsv8.koshari.domain.GetCardStatement
import com.instinctappsv8.koshari.domain.IssueStatement
import com.instinctappsv8.koshari.domain.SetStatementMinimum
import com.instinctappsv8.koshari.domain.SetCardCycle
import com.instinctappsv8.koshari.domain.SettleCard
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.CardStatements
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** F-003/F-070 (D-015): cycle days persist, change forward-only, survive backup; settling is a transfer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CardCyclePersistenceTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    @Test fun cycle_persists_changes_forward_only_and_round_trips_through_backup() {
        val db = newDb(); val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE), Category("f", "Food", CategoryKind.EXPENSE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
        assertEquals(15, store.readStored().accounts.getValue(card.id).statementDay)

        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        val eventsBefore = db.eventDao().count()
        val openingBefore = db.accountDao().all().first { it.id == bank.id }.openingEventId
        assertNotNull(openingBefore)

        // Change the cycle: only the two columns move, no event is touched.
        SetCardCycle(store)(card.id, 25, 12)
        val row = db.accountDao().all().first { it.id == card.id }
        assertEquals(25, row.statementDay); assertEquals(12, row.dueDay)
        assertEquals(egp("20000").minor, row.creditLimitMinor)
        assertEquals(eventsBefore, db.eventDao().count())
        // The 10 Jan purchase is read under the day now in force (D-015 limitation, forward-only).
        val s = CardStatements.statementContaining(store.readStored(), card.id, LocalDate.of(2027, 1, 10), LocalDate.of(2027, 1, 10))
        assertEquals(LocalDate.of(2027, 1, 25), s.closing)

        // Backup round trip keeps the cycle.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        val restored = target.accountDao().all().first { it.id == card.id }
        assertEquals(25, restored.statementDay); assertEquals(12, restored.dueDay)

        // Validation: both or neither, card kinds only, 1..31, unknown id.
        assertFailsWith<IllegalArgumentException> { SetCardCycle(store)(card.id, 10, null) }
        assertFailsWith<IllegalArgumentException> { SetCardCycle(store)(card.id, 32, 5) }
        assertFailsWith<IllegalArgumentException> { SetCardCycle(store)(bank.id, 10, 5) }
        assertFailsWith<IllegalArgumentException> { SetCardCycle(store)("missing", 10, 5) }
        SetCardCycle(store)(card.id, null, null)
        assertNull(db.accountDao().all().first { it.id == card.id }.statementDay)
        db.close(); target.close()
    }

    @Test fun old_backup_account_without_cycle_fields_still_decodes() {
        val old = """{"id":"a","name":"Cash","kind":"CASH","currency":"EGP","archived":false}"""
        val e = Json { explicitNulls = false }.decodeFromString(AccountEntity.serializer(), old)
        assertNull(e.statementDay); assertNull(e.dueDay)
    }

    @Test fun settle_card_is_a_transfer_with_no_expense_and_rejects_bad_input() {
        val db = newDb(); val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE), Category("f", "Food", CategoryKind.EXPENSE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        val before = store.readStored()
        val spendBefore = before.totalSpending(); val netBefore = before.netWorth()

        val settle = SettleCard(store)
        val closing = LocalDate.of(2027, 1, 15)
        assertEquals(egp("2500"), settle.suggestedAmount(card.id, closing, LocalDate.of(2027, 1, 16)))
        settle(card.id, bank.id, egp("1000"), LocalDate.of(2027, 1, 20), t.plusSeconds(5))
        val after = store.readStored()
        assertEquals(spendBefore, after.totalSpending())
        assertEquals(netBefore, after.netWorth())
        assertEquals(egp("9000"), after.balanceOf(bank.id))
        assertEquals(egp("-1500"), after.balanceOf(card.id))
        assertEquals(egp("1500"), settle.suggestedAmount(card.id, closing, LocalDate.of(2027, 1, 25)))
        assertEquals(emptyList(), after.integrityCheck())

        assertFailsWith<IllegalArgumentException> { settle(bank.id, card.id, egp("1"), closing, t) } // bank is not a card
        assertFailsWith<IllegalArgumentException> { settle(card.id, card.id, egp("1"), closing, t) } // card to itself
        assertFailsWith<IllegalArgumentException> { settle(card.id, bank.id, egp("0"), closing, t) }
        assertEquals(after.events.size, store.readStored().events.size)
        db.close()
    }

    // DR-002 option 3: the minimum is only what the user typed, stored per statement, never derived.
    @Test fun minimum_payment_is_user_entered_per_statement_and_never_computed() {
        val db = newDb(); val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE), Category("f", "Food", CategoryKind.EXPENSE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val bank = AddAccount(store)("CIB", AccountKind.BANK, egp("10000"), "o", LocalDate.of(2026, 12, 1), t)
        val card = AddAccount(store)("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)
        AddExpense(store)(card.id, "f", egp("900"), LocalDate.of(2027, 2, 10), t)
        val jan = LocalDate.of(2027, 1, 15); val feb = LocalDate.of(2027, 2, 15)
        val get = GetCardStatement(store)

        // Nothing entered: no minimum at all, however large the balance.
        assertNull(get(card.id, jan, jan).enteredMinimum)
        assertNull(get(card.id, feb, feb).enteredMinimum)

        val set = SetStatementMinimum(store)
        set(card.id, jan, egp("375.50"), 100L)
        assertEquals(egp("375.50"), get(card.id, jan, jan).enteredMinimum)
        assertNull(get(card.id, feb, feb).enteredMinimum) // per statement, not per card
        // Stored exactly as typed: it is not capped, rounded or compared with the balance.
        set(card.id, feb, egp("5000"), 101L)
        assertEquals(egp("5000"), get(card.id, feb, feb).enteredMinimum)
        // Re-entering replaces; zero is a valid figure; null clears.
        set(card.id, jan, egp("400"), 102L)
        assertEquals(egp("400"), get(card.id, jan, jan).enteredMinimum)
        set(card.id, jan, egp("0"), 103L)
        assertEquals(egp("0"), get(card.id, jan, jan).enteredMinimum)
        set(card.id, jan, null, 104L)
        assertNull(get(card.id, jan, jan).enteredMinimum)
        // Entering a minimum changes no ledger figure.
        assertEquals(egp("2500"), get(card.id, jan, jan).owedAtClosing)

        // Guards: closing date must be a closing date of the current cycle; EGP, non-negative; card with cycle.
        assertFailsWith<IllegalArgumentException> { set(card.id, LocalDate.of(2027, 1, 14), egp("1"), 1L) }
        assertFailsWith<IllegalArgumentException> { set(card.id, jan, Money(-1, Currency.EGP), 1L) }
        assertFailsWith<IllegalArgumentException> { set(bank.id, jan, egp("1"), 1L) }
        assertFailsWith<IllegalArgumentException> { set("missing", jan, egp("1"), 1L) }

        // Backup round trip keeps the entered figure; it is restored, not recomputed.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        assertEquals(egp("5000"), GetCardStatement(LedgerStore(target))(card.id, feb, feb).enteredMinimum)
        db.close(); target.close()
    }

    /**
     * D-017 (DR-003 option 3): an issued statement keeps its cycle basis and due date when the
     * card's statement day and due day change afterwards; only statements issued after the change
     * use the new settings. The freeze is stored, survives backup, and cannot be reissued.
     */
    @Test fun issued_statement_keeps_its_cycle_and_due_date_when_card_settings_change() {
        val db = newDb(); val store = LedgerStore(db)
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE), Category("f", "Food", CategoryKind.EXPENSE)))
        val t = Instant.parse("2027-01-01T08:00:00Z")
        val card = AddAccount(store)("Visa", AccountKind.CARD, egp("0"), "o", LocalDate.of(2026, 12, 1), t,
            creditLimit = egp("20000"), statementDay = 15, dueDay = 5)
        AddExpense(store)(card.id, "f", egp("2500"), LocalDate.of(2027, 1, 10), t)

        val jan = LocalDate.of(2027, 1, 15)
        val get = GetCardStatement(store)
        // Before issue the statement is read with the card's current cycle: closing 15 Jan, due 5 Feb.
        assertEquals(LocalDate.of(2026, 12, 16), get(card.id, jan, jan).periodStart)
        assertEquals(LocalDate.of(2027, 2, 5), get(card.id, jan, jan).dueDate.date)

        // Issue it. The snapshot stores the days in force and the due date worked out then.
        val issued = IssueStatement(store)(card.id, jan, LocalDate.of(2027, 1, 20), 500L)
        assertEquals(15, issued.statementDay); assertEquals(5, issued.dueDay)
        assertEquals(LocalDate.of(2027, 2, 5), issued.dueDate)

        // Change the cycle afterwards: 20th statement day, 25th due day.
        SetCardCycle(store)(card.id, 20, 25)

        // The issued statement is unchanged: same period basis, same due date, same figures.
        val after = get(card.id, jan, jan)
        assertEquals(LocalDate.of(2026, 12, 16), after.periodStart)
        assertEquals(LocalDate.of(2027, 1, 15), after.closing)
        assertEquals(LocalDate.of(2027, 2, 5), after.dueDate.date)
        assertEquals(egp("2500"), after.owedAtClosing)
        // Settling still suggests the issued statement's remaining due.
        assertEquals(egp("2500"), SettleCard(store).suggestedAmount(card.id, jan, jan))

        // A statement issued AFTER the change uses the new settings (D-015 stays forward-only).
        val feb = LocalDate.of(2027, 2, 20)
        assertEquals(LocalDate.of(2027, 1, 21), get(card.id, feb, feb).periodStart)
        assertEquals(LocalDate.of(2027, 2, 25), get(card.id, feb, feb).dueDate.date) // first due day strictly after the 20 Feb close
        val febIssued = IssueStatement(store)(card.id, feb, LocalDate.of(2027, 2, 25), 501L)
        assertEquals(20, febIssued.statementDay); assertEquals(25, febIssued.dueDay)

        // Guards: reissue is refused (never a rewrite); future statement refused; non-closing date refused.
        assertFailsWith<IllegalArgumentException> { IssueStatement(store)(card.id, jan, LocalDate.of(2027, 3, 1), 502L) }
        assertFailsWith<IllegalArgumentException> {
            IssueStatement(store)(card.id, LocalDate.of(2027, 3, 20), LocalDate.of(2027, 3, 1), 503L)
        }
        assertFailsWith<IllegalArgumentException> {
            IssueStatement(store)(card.id, LocalDate.of(2027, 3, 19), LocalDate.of(2027, 3, 25), 504L)
        }
        // Issuing posts no ledger event.
        val eventsBefore = db.eventDao().count()
        assertFailsWith<IllegalArgumentException> { IssueStatement(store)(card.id, feb, LocalDate.of(2027, 2, 25), 505L) }
        assertEquals(eventsBefore, db.eventDao().count())

        // The freeze survives backup and restore, and the restored statement stays frozen.
        val target = newDb()
        KoshariBackup.restore(KoshariBackup.export(db, "0.1.0", 1L), null, target)
        val restored = GetCardStatement(LedgerStore(target))(card.id, jan, jan)
        assertEquals(LocalDate.of(2027, 2, 5), restored.dueDate.date)
        assertEquals(LocalDate.of(2026, 12, 16), restored.periodStart)
        db.close(); target.close()
    }
}
