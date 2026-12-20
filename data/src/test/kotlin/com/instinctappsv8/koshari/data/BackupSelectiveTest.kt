package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.ExpectedIncome
import com.instinctappsv8.koshari.plans.FeeMode
import com.instinctappsv8.koshari.plans.createInstalmentPlan
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.domain.RegisterExpectedIncome
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * F-130: a selective backup carries the ledger plus the groups the user chose, and restore treats
 * the list of groups as a promise.
 *
 * The ledger is never optional, so every case here starts from a database that has one: an account
 * with an opening balance and an expense, plus a loan and an instalment plan, which are the two
 * optional groups that carry real money rows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BackupSelectiveTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val card = Account("acc-card", "Card", AccountKind.CARD)
    private val valu = Account("acc-valu", "ValU", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun newDb(): KoshariDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    /** A ledger with an expense, a loan and an instalment plan: every group has rows. */
    private fun seeded(): KoshariDatabase {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveAccounts(listOf(cash, card, valu))
        store.saveCategories(listOf(opening, food, interest))
        val ledger = Ledger(
            accounts = listOf(cash, card, valu).associateBy { it.id },
            categories = listOf(opening, food, interest).associateBy { it.id },
        )
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("20000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveAccounts(listOf(cash), mapOf(cash.id to openingEvent.id))
        ledger.postExpense(cash.id, food.id, egp("25.00"), LocalDate.of(2026, 1, 2), tick(1), "koshari")
        store.savePosting(ledger, fromSeqExclusive = -1)

        val loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = interest.id,
            principal = egp("12000.00"), interest = LoanInterest.Fixed(egp("1200.00")),
            timing = InterestTiming.SPREAD_EVENLY, count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1), date = LocalDate.of(2026, 1, 10),
            createdAt = tick(2),
        )
        store.savePostingWithLoan(ledger, fromSeqExclusive = 1, loan)

        val plan = ledger.createInstalmentPlan(
            paylaterAccountId = valu.id, purchaseCategoryId = food.id,
            financeChargeCategoryId = interest.id, price = egp("6000.00"),
            feeMode = FeeMode.Fixed(egp("600.00")), count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1), purchaseDate = LocalDate.of(2026, 1, 5),
            createdAt = tick(5),
        )
        store.savePostingWithInstalmentPlan(ledger, fromSeqExclusive = 2, plan)
        return db
    }

    private fun export(
        db: KoshariDatabase,
        passphrase: CharArray? = null,
        groups: Set<KoshariBackup.Group> = KoshariBackup.Group.ALL,
    ): String = KoshariBackup.export(
        db, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L, passphrase = passphrase, groups = groups,
    )

    private fun container(text: String): JsonObject =
        Json.parseToJsonElement(text).jsonObject

    private fun payload(text: String): JsonObject =
        container(text).getValue("payload").jsonObject

    /** Rewrites only the container's group list, leaving the hashed payload untouched. */
    private fun withGroups(text: String, groups: List<String>?): String {
        val root = container(text).toMutableMap()
        if (groups == null) root.remove("groups")
        else root["groups"] = kotlinx.serialization.json.JsonArray(groups.map { kotlinx.serialization.json.JsonPrimitive(it) })
        return JsonObject(root).toString()
    }

    @Test
    fun `a complete backup carries no group list and restores`() {
        val source = seeded()
        val text = export(source)
        assertFalse(container(text).containsKey("groups"))
        val target = newDb()
        KoshariBackup.restore(text, null, target)
        assertEquals(1, target.planDao().allLoans().size)
        assertEquals(1, target.planDao().allInstalmentPlans().size)
        source.close()
        target.close()
    }

    @Test
    fun `a selective backup leaves out the groups it was not given and names the ones it carries`() {
        val source = seeded()
        val text = export(source, groups = setOf(KoshariBackup.Group.DEBTS))
        assertEquals(listOf("debts"), container(text).getValue("groups").jsonArray.map { it.jsonPrimitive.content })
        val body = payload(text)
        assertTrue(body.getValue("loans").jsonArray.isEmpty())
        assertTrue(body.getValue("instalmentPlans").jsonArray.isEmpty())
        assertTrue(body.getValue("events").jsonArray.isNotEmpty(), "the ledger itself is never optional")
        assertTrue(body.getValue("accounts").jsonArray.isNotEmpty())

        val target = newDb()
        KoshariBackup.restore(text, null, target)
        assertEquals(0, target.planDao().allLoans().size)
        assertEquals(0, target.planDao().allInstalmentPlans().size)
        // The ledger came through whole: the same events, the same balance, a clean integrity check.
        assertEquals(source.eventDao().maxSeq(), target.eventDao().maxSeq())
        // 20000 opening, less the 25 expense, plus the 12000 the loan paid into cash.
        assertEquals(egp("31975.00"), LedgerStore(target).readStored().balanceOf(cash.id))
        assertEquals(emptyList(), LedgerStore(target).readStored().integrityCheck())
        source.close()
        target.close()
    }

    @Test
    fun `a ledger-only backup restores the ledger and nothing else`() {
        val source = seeded()
        val text = export(source, groups = emptySet())
        assertEquals(emptyList(), container(text).getValue("groups").jsonArray.map { it.jsonPrimitive.content })
        val target = newDb()
        KoshariBackup.restore(text, null, target)
        assertEquals(0, target.planDao().allLoans().size)
        assertEquals(0, target.debtDao().allDebts().size)
        assertEquals(source.eventDao().maxSeq(), target.eventDao().maxSeq())
        source.close()
        target.close()
    }

    /**
     * Issue 119, item 11, and D-097: a selective backup that would leave out expected income is
     * refused while a registration is still waiting to be confirmed, not only once it is confirmed.
     * A file that dropped a pending row would restore into a device with the row gone and nothing
     * downstream could tell that from a row the user never had.
     */
    @Test
    fun `a selective backup is refused while an expected income is still unconfirmed`() {
        val db = seeded()
        RegisterExpectedIncome(LedgerStore(db))(
            ExpectedIncome("ei-pending", LocalDate.of(2026, 3, 1), egp("500.00"), "Salary"),
        )
        val e = assertFailsWith<KoshariBackup.BackupException> {
            export(db, groups = setOf(KoshariBackup.Group.PLANS))
        }
        assertTrue(e.message!!.contains("confirm or unconfirm"))
        // Carrying the group is fine, and so is a full backup.
        val carried = export(db, groups = setOf(KoshariBackup.Group.EXPECTED_INCOME))
        assertTrue(container(carried).getValue("payload").jsonObject.containsKey("expectedIncomes"))
        export(db, groups = KoshariBackup.Group.ALL)
        db.close()
    }

    @Test
    fun `an encrypted selective backup keeps its groups and round trips`() {
        val source = seeded()
        val phrase = "s3cret phrase".toCharArray()
        val text = export(source, passphrase = phrase, groups = setOf(KoshariBackup.Group.PLANS))
        assertEquals(listOf("plans"), container(text).getValue("groups").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(text.contains("acc-cash"), "nothing readable leaks from an encrypted file")
        val target = newDb()
        KoshariBackup.restore(text, "s3cret phrase".toCharArray(), target)
        assertEquals(1, target.planDao().allLoans().size)
        assertEquals(0, target.debtDao().allDebts().size)
        source.close()
        target.close()
    }

    @Test
    fun `restore refuses a file that carries data from a group it does not list`() {
        val source = seeded()
        // A complete file relabelled as ledger-only: the payload still holds the loan rows.
        val tampered = withGroups(export(source), emptyList())
        val target = newDb()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(tampered, null, target)
        }
        assertTrue(failure.message!!.contains("plans"), failure.message!!)
        assertEquals(-1, target.eventDao().maxSeq(), "a refused restore writes nothing")
        source.close()
        target.close()
    }

    @Test
    fun `restore refuses an unknown group name`() {
        val source = seeded()
        val tampered = withGroups(export(source), listOf("plans", "everything"))
        val target = newDb()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(tampered, null, target)
        }
        assertTrue(failure.message!!.contains("everything"), failure.message!!)
        source.close()
        target.close()
    }

    @Test
    fun `restore refuses a group listed twice`() {
        val source = seeded()
        val tampered = withGroups(export(source), listOf("plans", "plans"))
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(tampered, null, target) }
        source.close()
        target.close()
    }

    @Test
    fun `a selective file is still refused when its payload was edited`() {
        val source = seeded()
        val text = export(source, groups = setOf(KoshariBackup.Group.PLANS))
        // Any edit to the payload breaks the hash before the group list is even considered.
        val broken = text.replace("\"koshari\"", "\"tampered\"")
        val target = newDb()
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(broken, null, target)
        }
        assertTrue(failure.message!!.contains("hash"), failure.message!!)
        source.close()
        target.close()
    }
}
