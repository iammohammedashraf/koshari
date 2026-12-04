package com.instinctappsv8.koshari.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.data.CategoryEntity
import com.instinctappsv8.koshari.data.KoshariDatabase
import com.instinctappsv8.koshari.data.LedgerIntegrityException
import com.instinctappsv8.koshari.data.LedgerStore
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The opening-balance category belongs to the same transaction as the account it exists for.
 *
 * Written separately, it survived a rejected account write and showed up in the user's category
 * list as a category nothing uses. It now commits with the account and its opening posting, so a
 * refusal leaves nothing behind, and a ledger integrity fault comes back as the typed refusal the
 * screen already knows how to say instead of crashing it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class OpeningCategoryTransactionTest {

    private fun store(): LedgerStore = LedgerStore(
        Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KoshariDatabase::class.java)
            .allowMainThreadQueries().build(),
    )

    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun submit(
        repo: LedgerRepository,
        name: String = "CIB",
        kind: AccountKind = AccountKind.BANK,
        opening: String = "",
    ) = AddAccountFlow.submit(
        repo = repo,
        name = name,
        kind = kind,
        openingBalanceText = opening,
        creditLimitText = "",
        statementDayText = "",
        dueDayText = "",
        today = LocalDate.of(2026, 12, 1),
        createdAt = Instant.parse("2027-01-01T08:00:00Z"),
    )

    /** A ledger whose account write is rejected after the flow has decided what to write. */
    private class RejectingAccountWrite(private val delegate: LedgerStore) : LedgerRepository by delegate {
        override fun saveAccountWithOpening(
            account: Account,
            openingEventId: String?,
            ledger: Ledger,
            fromSeqExclusive: Int,
            newCategories: Collection<Category>,
        ) {
            throw LedgerIntegrityException("stale posting watermark")
        }
    }

    /** A ledger that fails its own integrity check when anything reads it. */
    private class FailingLoad(private val delegate: LedgerStore) : LedgerRepository by delegate {
        override fun load(): Ledger = throw LedgerIntegrityException("ledger integrity")
    }

    @Test
    fun the_opening_category_commits_with_the_account() {
        val s = store()
        val outcome = submit(s, opening = "10,000.00")
        assertTrue("expected creation, got $outcome", outcome is AddAccountOutcome.Created)
        val id = (outcome as AddAccountOutcome.Created).account.id
        val ledger = s.load()
        assertEquals(egp("10000"), ledger.balanceOf(id))
        val openingCategories = ledger.categories.values.filter { it.kind == CategoryKind.OPENING_BALANCE }
        assertEquals(1, openingCategories.size)
        assertEquals("Opening balance", openingCategories.single().name)
    }

    @Test
    fun a_second_account_reuses_the_one_opening_category() {
        val s = store()
        submit(s, opening = "500")
        submit(s, name = "Cash", kind = AccountKind.CASH, opening = "250")
        assertEquals(1, s.load().categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
    }

    @Test
    fun a_rejected_account_write_leaves_no_category_behind() {
        val s = store()
        val outcome = submit(RejectingAccountWrite(s), opening = "10,000.00")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.REFUSED, (outcome as AddAccountOutcome.Refused).error)
        val after = s.load()
        assertTrue("no category may survive a rejected account write", after.categories.isEmpty())
        assertTrue("no account may be created", after.accounts.isEmpty())
        assertTrue("no event may be posted", after.events.isEmpty())
    }

    @Test
    fun a_ledger_integrity_fault_is_a_typed_refusal_not_a_crash() {
        val s = store()
        val outcome = submit(FailingLoad(s), opening = "10,000.00")
        assertTrue("expected a refusal, got $outcome", outcome is AddAccountOutcome.Refused)
        assertEquals(AddAccountError.REFUSED, (outcome as AddAccountOutcome.Refused).error)
        assertTrue(s.load().accounts.isEmpty())
        assertTrue(s.load().categories.isEmpty())
    }

    /**
     * A ledger can already hold more than one opening-balance category (an older build, a restore
     * from a file). The flow then has to pick one deterministically and post against it, instead of
     * drifting between rows or creating a third.
     */
    @Test
    fun an_existing_duplicate_opening_category_is_resolved_deterministically() {
        // Legacy duplicates can only be seeded through raw SQL now: the entity mapping marks every
        // opening-balance row with the system key, so the unique index refuses a second one through
        // the normal write path. That refusal is the point of D-028; this test is about which of two
        // rows a database that already holds them resolves to.
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO category (id, name, kind, parent_id, counts_as_spending, system_key) " +
                "VALUES ('ccc', 'Opening balance', 'OPENING_BALANCE', NULL, 1, NULL)",
        )
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO category (id, name, kind, parent_id, counts_as_spending, system_key) " +
                "VALUES ('aaa', 'Opening balance', 'OPENING_BALANCE', NULL, 1, NULL)",
        )
        val s = LedgerStore(db)
        val outcome = submit(s, opening = "500")
        assertTrue("expected creation, got $outcome", outcome is AddAccountOutcome.Created)
        val ledger = s.load()
        assertEquals(2, ledger.categories.values.count { it.kind == CategoryKind.OPENING_BALANCE })
        val openingLeg = ledger.events.first().legs.first { it.categoryId != null }
        assertEquals("aaa", openingLeg.categoryId)
        db.close()
    }

    @Test
    fun a_zero_opening_balance_never_reads_the_ledger() {
        val s = store()
        val outcome = submit(FailingLoad(s))
        assertTrue("a zero balance needs no ledger read, got $outcome", outcome is AddAccountOutcome.Created)
        assertEquals(1, s.load().accounts.size)
        assertTrue(s.load().categories.isEmpty())
    }

    /**
     * D-028, the invariant Entry 016 asks for: two overlapping first submissions cannot leave two
     * canonical opening-balance categories. The database's unique index is the enforcement, so one
     * submission wins and the other either re-reads the canonical row or is refused as a typed
     * refusal - never a second system row, never an orphan category.
     */
    @Test
    fun two_overlapping_first_submissions_cannot_create_two_system_categories() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val repo = LedgerStore(db)
        val start = CountDownLatch(1)
        val outcomes = java.util.Collections.synchronizedList(mutableListOf<AddAccountOutcome>())
        val threads = (1..2).map { i ->
            Thread {
                start.await()
                outcomes += submit(repo, name = "Acct $i", opening = "100")
            }.apply { start() }
        }
        start.countDown()
        threads.forEach { it.join(20_000) }
        val categories = db.categoryDao().all().filter { it.kind == "OPENING_BALANCE" }
        assertEquals("the database allows exactly one opening-balance category", 1, categories.size)
        assertEquals(
            "the surviving category carries the system identity",
            CategoryEntity.OPENING_BALANCE_SYSTEM_KEY,
            categories.single().systemKey,
        )
        assertTrue(outcomes.isNotEmpty())
        outcomes.forEach { outcome ->
            if (outcome is AddAccountOutcome.Refused) {
                assertEquals("a refusal is typed, never a crash", AddAccountError.REFUSED, outcome.error)
            }
        }
        db.close()
    }

    /** A later submission reuses the canonical row instead of writing a second system category. */
    @Test
    fun a_second_account_reuses_the_canonical_system_category() {
        val db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            KoshariDatabase::class.java,
        ).allowMainThreadQueries().build()
        val repo = LedgerStore(db)
        assertTrue(submit(repo, name = "CIB", opening = "100") is AddAccountOutcome.Created)
        assertTrue(submit(repo, name = "Cash", kind = AccountKind.CASH, opening = "50") is AddAccountOutcome.Created)
        val categories = db.categoryDao().all().filter { it.kind == "OPENING_BALANCE" }
        assertEquals(1, categories.size)
        assertEquals(CategoryEntity.OPENING_BALANCE_SYSTEM_KEY, categories.single().systemKey)
        db.close()
    }
}
