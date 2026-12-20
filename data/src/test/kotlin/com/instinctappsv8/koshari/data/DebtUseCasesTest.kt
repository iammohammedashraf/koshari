package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.ArchiveAccount
import com.instinctappsv8.koshari.domain.BorrowMoney
import com.instinctappsv8.koshari.domain.CorrectDebtSettlement
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.domain.ListDebts
import com.instinctappsv8.koshari.domain.PreviewDebtCorrection
import com.instinctappsv8.koshari.domain.SettleDebt
import com.instinctappsv8.koshari.domain.WriteOffDebt
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerInternalApi
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.DebtDirection
import com.instinctappsv8.koshari.plans.SettlementKind
import com.instinctappsv8.koshari.plans.settleDebt
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Step 2.2b: the debt use cases against the REAL store (file-backed Room), each in a fresh
 * ledger read, as the app will run them. Also the PR 28/29 follow-ups: archiving a debt-bound
 * account is refused, a tampered debt never reaches storage, and a re-signed tampered backup
 * is rejected by the integrity check (not just by the hash).
 */
@OptIn(LedgerInternalApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DebtUseCasesTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "debt-usecases-test.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val recv = Account("acc-recv", "Owed by Sara", AccountKind.WALLET)
    private val recv2 = Account("acc-recv2", "Owed by Khaled", AccountKind.WALLET)
    private val liab = Account("acc-liab", "Owed to Omar", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val bad = Category("cat-bad", "Bad debt", CategoryKind.EXPENSE)
    private val t0: Instant = Instant.parse("2026-03-10T10:00:00Z")
    private fun at(m: Long) = t0.plusSeconds(m * 60)
    private val d1 = LocalDate.of(2026, 3, 1)
    private fun day(n: Int) = LocalDate.of(2026, 3, n)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private var db: KoshariDatabase? = null

    @Before fun clean() { ctx.deleteDatabase(dbName) }
    @After fun tearDown() { db?.close(); ctx.deleteDatabase(dbName) }

    private fun store(): LedgerStore {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return LedgerStore(d)
    }

    private fun seeded(): LedgerStore {
        val s = store()
        val ledger = Ledger(listOf(cash, recv, recv2, liab).associateBy { it.id }, listOf(opening, bad).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        s.saveAccounts(listOf(cash, recv, recv2, liab), mapOf(cash.id to ev.id))
        s.saveCategories(listOf(opening, bad))
        s.savePosting(ledger, -1)
        return s
    }

    @Test fun lend_settle_and_list_through_the_use_cases() {
        val s = seeded()
        val debt = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        assertEquals(egp("700.00"), s.readStored().balanceOf(cash.id))
        SettleDebt(s)(debt.id, egp("100.00"), cash.id, day(5), at(2))
        val listed = ListDebts(s)().single()
        assertEquals(egp("200.00"), listed.outstanding)
        assertEquals(false, listed.closed)
        assertEquals(egp("800.00"), s.readStored().balanceOf(cash.id))
        // Net worth never moved: lending and collecting are not income or expense.
        assertEquals(egp("1000.00"), s.readStored().netWorth())
        assertEquals(egp("0.00"), s.readStored().totalSpending())
    }

    @Test fun overpaying_is_rejected_and_nothing_is_posted() {
        val s = seeded()
        val debt = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        val before = s.readStored().events.size
        assertFailsWith<IllegalArgumentException> { SettleDebt(s)(debt.id, egp("300.01"), cash.id, day(5), at(2)) }
        assertEquals(before, s.readStored().events.size)
        assertEquals(egp("300.00"), ListDebts(s)().single().outstanding)
    }

    @Test fun borrow_repay_and_filter_by_direction() {
        val s = seeded()
        val lent = LendMoney(s)("Sara", recv.id, cash.id, egp("100.00"), d1, at(1))
        val borrowed = BorrowMoney(s)("Omar", liab.id, cash.id, egp("400.00"), d1, at(2))
        assertEquals(egp("1300.00"), s.readStored().balanceOf(cash.id))
        SettleDebt(s)(borrowed.id, egp("400.00"), cash.id, day(6), at(3))
        assertEquals(1, ListDebts(s)(DebtDirection.BORROWED).size)
        assertEquals(listOf(lent.id), ListDebts(s)(includeClosed = false).map { it.debt.id })
        assertTrue(ListDebts(s)(DebtDirection.BORROWED).single().closed)
        assertEquals(egp("900.00"), s.readStored().balanceOf(cash.id))
    }

    @Test fun write_off_expenses_the_loss_and_only_for_lent_debts() {
        val s = seeded()
        val lent = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        val borrowed = BorrowMoney(s)("Omar", liab.id, cash.id, egp("50.00"), d1, at(2))
        WriteOffDebt(s)(lent.id, egp("120.00"), bad.id, day(7), at(3))
        assertEquals(egp("180.00"), ListDebts(s)(DebtDirection.LENT).single().outstanding)
        assertEquals(egp("120.00"), s.readStored().totalSpending())
        assertEquals(egp("880.00"), s.readStored().netWorth())
        assertFailsWith<IllegalArgumentException> { WriteOffDebt(s)(borrowed.id, egp("10.00"), bad.id, day(7), at(4)) }
    }

    @Test fun correction_needs_the_preview_the_user_saw_and_works_across_fresh_reads() {
        val s = seeded()
        val debt = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        val settled = SettleDebt(s)(debt.id, egp("100.00"), cash.id, day(5), at(2))
        val settlementId = settled.settlements.single { it.kind == SettlementKind.PAYMENT }.id
        val preview = PreviewDebtCorrection(s)(debt.id, settlementId, day(8), "wrong amount")
        assertEquals(egp("200.00"), preview.outstandingBefore)
        assertEquals(egp("300.00"), preview.outstandingAfter)
        // Nothing posted by previewing.
        assertEquals(egp("200.00"), ListDebts(s)().single().outstanding)
        // Another settlement lands: the preview the user saw is stale and must be refused.
        SettleDebt(s)(debt.id, egp("50.00"), cash.id, day(6), at(3))
        assertFailsWith<IllegalArgumentException> { CorrectDebtSettlement(s)(preview, at(4)) }
        val fresh = PreviewDebtCorrection(s)(debt.id, settlementId, day(8), "wrong amount")
        val corrected = CorrectDebtSettlement(s)(fresh, at(5))
        assertEquals(1, corrected.corrections.size)
        assertEquals(egp("250.00"), ListDebts(s)().single().outstanding)
        assertEquals(egp("750.00"), s.readStored().balanceOf(cash.id))
        // A settlement is corrected once.
        assertFailsWith<IllegalArgumentException> { PreviewDebtCorrection(s)(debt.id, settlementId, day(9), "again") }
        assertEquals(emptyList(), s.readStored().integrityCheck())
    }

    @Test fun unknown_debt_is_rejected() {
        val s = seeded()
        assertFailsWith<IllegalArgumentException> { SettleDebt(s)("nope", egp("1.00"), cash.id, day(5), at(2)) }
    }

    @Test fun lend_into_a_used_account_is_rejected_and_a_second_debt_needs_its_own_account() {
        val s = seeded()
        LendMoney(s)("Sara", recv.id, cash.id, egp("100.00"), d1, at(1))
        assertFailsWith<IllegalArgumentException> { LendMoney(s)("Khaled", recv.id, cash.id, egp("50.00"), d1, at(2)) }
        LendMoney(s)("Khaled", recv2.id, cash.id, egp("50.00"), d1, at(3))
        assertEquals(2, ListDebts(s)().size)
    }

    // ---- PR 28 follow-up ----

    @Test fun archiving_a_debt_tracking_account_is_refused_with_a_clear_message() {
        val s = seeded()
        LendMoney(s)("Sara", recv.id, cash.id, egp("100.00"), d1, at(1))
        val ex = assertFailsWith<IllegalArgumentException> { ArchiveAccount(s)(recv.id) }
        assertTrue(ex.message!!.contains("tracking account"))
        assertEquals(false, s.readStored().accounts.getValue(recv.id).archived)
        // An ordinary account still archives.
        ArchiveAccount(s)(recv2.id)
        assertTrue(s.readStored().accounts.getValue(recv2.id).archived)
    }

    // ---- PR 29 follow-ups ----

    @Test fun a_tampered_debt_copy_never_reaches_storage() {
        val s = seeded()
        val debt = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        val ledger = s.readStored()
        val from = ledger.events.size - 1
        val settled = ledger.settleDebt(s.loadDebts().single(), egp("10.00"), cash.id, day(5), at(2))
        val forged = settled.copy(counterparty = "Someone else")
        assertFailsWith<IllegalArgumentException> { s.savePostingWithDebt(ledger, from, forged) }
        assertEquals(1, s.readStored().events.count { it.note?.startsWith("Lent to") == true })
        assertEquals(egp("300.00"), ListDebts(s)().single().outstanding)
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    @Test fun a_re_signed_backup_with_a_tampered_debt_is_rejected_by_the_integrity_check() {
        val s = seeded()
        val debt = LendMoney(s)("Sara", recv.id, cash.id, egp("300.00"), d1, at(1))
        SettleDebt(s)(debt.id, egp("100.00"), cash.id, day(5), at(2))
        val backup = KoshariBackup.export(db!!, "test", 1L)
        db!!.close()
        ctx.deleteDatabase(dbName)

        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val debts = payload.getValue("debts").jsonArray
        val forgedDebt = JsonObject(debts[0].jsonObject + ("counterparty" to JsonPrimitive("Someone else")))
        val newPayload = JsonObject(payload + ("debts" to JsonArray(listOf(forgedDebt))))
        val text = json.encodeToString(JsonObject.serializer(), newPayload)
        val resigned = json.encodeToString(
            JsonObject.serializer(),
            JsonObject(container + ("payload" to newPayload) + ("payloadSha256" to JsonPrimitive(sha(text)))),
        )
        val target = store().let { db!! }
        val ex = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(resigned, null, target) }
        assertTrue(ex.message!!.contains("integrity"), ex.message)
        // Rolled back whole.
        assertEquals(0, target.debtDao().allDebts().size)
        assertEquals(0, target.eventDao().count())
        assertEquals(0, target.accountDao().count())
    }
}
