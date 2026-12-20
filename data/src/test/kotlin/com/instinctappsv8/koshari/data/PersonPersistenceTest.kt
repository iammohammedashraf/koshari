package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddPerson
import com.instinctappsv8.koshari.domain.LendMoney
import com.instinctappsv8.koshari.domain.ListDebts
import com.instinctappsv8.koshari.domain.ListPeople
import com.instinctappsv8.koshari.domain.RenamePerson
import com.instinctappsv8.koshari.domain.SetPersonFolder
import com.instinctappsv8.koshari.domain.SettleDebt
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerInternalApi
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.DebtStatus
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Debts journey A1 (F-060, F-061) against the REAL file-backed store: a person, the person a debt
 * names, and the day it is due all survive close and reopen; the derived status and the overdue
 * rule read correctly through the listing; a debt that names a person who is not there fails the
 * load closed; and the backup carries people with their debts.
 *
 * The pack's shape is docs/03-architecture.md 3.3 (`person | id, name, folder`,
 * `receivable | ..., person_id, ..., due_date, status`), which this converges on rather than
 * redefining.
 */
@OptIn(LedgerInternalApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PersonPersistenceTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dbName = "person-persistence-test.db"
    private val targetName = "person-persistence-target.db"
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val recv = Account("acc-recv", "Owed by Sara", AccountKind.WALLET)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val t0: Instant = Instant.parse("2026-03-10T10:00:00Z")
    private val d1 = LocalDate.of(2026, 3, 1)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private var db: KoshariDatabase? = null
    private var target: KoshariDatabase? = null

    @Before
    fun clean() {
        ctx.deleteDatabase(dbName)
        ctx.deleteDatabase(targetName)
    }

    @After
    fun tearDown() {
        db?.close()
        target?.close()
        ctx.deleteDatabase(dbName)
        ctx.deleteDatabase(targetName)
    }

    private fun open(): Pair<KoshariDatabase, LedgerStore> {
        val d = Room.databaseBuilder(ctx, KoshariDatabase::class.java, dbName).allowMainThreadQueries().build()
        db = d
        return d to LedgerStore(d)
    }

    private fun seeded(): LedgerStore {
        val s = open().second
        val ledger = Ledger(listOf(cash, recv).associateBy { it.id }, listOf(opening).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        s.saveAccounts(listOf(cash, recv), mapOf(cash.id to ev.id))
        s.saveCategories(listOf(opening))
        s.savePosting(ledger, -1)
        return s
    }

    @Test
    fun `a person and the debt's person and due date survive reopen`() {
        var (d, store) = open()
        store = seeded()
        val sara = AddPerson(store)("Sara", folder = "Family", id = "per-sara")
        AddPerson(store)("  Omar  ", id = "per-omar")
        val debt = LendMoney(store)(
            "Sara", recv.id, cash.id, egp("300.00"), d1, t0,
            personId = sara.id, dueDate = LocalDate.of(2026, 3, 20),
        )
        d.close()

        open().let { d = it.first; store = it.second }
        val people = store.loadPeople().sortedBy { it.id }
        assertEquals(listOf("per-omar", "per-sara"), people.map { it.id })
        assertEquals("Omar", people.first().name, "a typed name is trimmed at the edge, not stored with spaces")
        assertEquals("Family", people.last().folder)
        assertNull(people.first().folder, "an unfiled person belongs to no folder")

        val restored = store.loadDebts().single()
        assertEquals(sara.id, restored.personId)
        assertEquals(LocalDate.of(2026, 3, 20), restored.dueDate)
        assertEquals(DebtStatus.OPEN, restored.status)
        // P-08's figures are untouched by the person and the due date.
        assertEquals(egp("700.00"), store.readStored().balanceOf(cash.id))
        assertEquals(egp("300.00"), store.readStored().balanceOf(recv.id))
        assertEquals(emptyList(), store.readStored().integrityCheck())
    }

    @Test
    fun `status is derived from the money and the due date decides overdue`() {
        val store = seeded()
        val sara = AddPerson(store)("Sara", id = "per-sara")
        val debt = LendMoney(store)(
            "Sara", recv.id, cash.id, egp("300.00"), d1, t0,
            personId = sara.id, dueDate = LocalDate.of(2026, 3, 20),
        )
        // The day before it is due: open, not overdue.
        assertEquals(DebtStatus.OPEN, ListDebts(store)(today = LocalDate.of(2026, 3, 19)).single().status)
        assertFalse(ListDebts(store)(today = LocalDate.of(2026, 3, 19)).single().overdue)
        // The day it is due: due, and still not overdue.
        assertFalse(ListDebts(store)(today = LocalDate.of(2026, 3, 20)).single().overdue)
        // The day after: overdue.
        assertTrue(ListDebts(store)(today = LocalDate.of(2026, 3, 21)).single().overdue)
        // No reference day: nothing is called overdue, because this layer has no clock.
        assertFalse(ListDebts(store)().single().overdue)
        // Settled in full: closed, and a closed debt is never overdue however late the day.
        SettleDebt(store)(debt.id, egp("300.00"), cash.id, LocalDate.of(2026, 3, 25), t0.plusSeconds(60))
        val closed = ListDebts(store)(today = LocalDate.of(2026, 4, 30)).single()
        assertEquals(DebtStatus.CLOSED, closed.status)
        assertTrue(closed.closed)
        assertFalse(closed.overdue)
    }

    @Test
    fun `renaming a person leaves the debt and the ledger exactly as they were`() {
        val store = seeded()
        val sara = AddPerson(store)("Sara", id = "per-sara")
        val debt = LendMoney(store)("Sara", recv.id, cash.id, egp("300.00"), d1, t0, personId = sara.id)
        val eventsBefore = store.readStored().events.size
        val balancesBefore = listOf(cash.id, recv.id).map { store.readStored().balanceOf(it) }

        RenamePerson(store)("per-sara", "Sara Ahmed")
        SetPersonFolder(store)("per-sara", "  Friends  ")

        val people = ListPeople(store)()
        assertEquals("Sara Ahmed", people.single().name)
        assertEquals("Friends", people.single().folder)
        // A person is not money: no event, no balance, and the debt still names the same person.
        assertEquals(eventsBefore, store.readStored().events.size)
        assertEquals(balancesBefore, listOf(cash.id, recv.id).map { store.readStored().balanceOf(it) })
        assertEquals(sara.id, store.loadDebts().single().personId)
        assertEquals(debt.id, store.loadDebts().single().id)
        // Renaming someone who is not there is refused rather than creating a row.
        assertFailsWith<IllegalArgumentException> { RenamePerson(store)("per-ghost", "Nobody") }
        assertEquals(1, store.loadPeople().size)
    }

    @Test
    fun `an unknown person is refused before anything is posted`() {
        val store = seeded()
        val eventsBefore = store.readStored().events.size
        assertFailsWith<IllegalArgumentException> {
            LendMoney(store)("Sara", recv.id, cash.id, egp("300.00"), d1, t0, personId = "per-nobody")
        }
        assertEquals(eventsBefore, store.readStored().events.size)
        assertTrue(store.loadDebts().isEmpty())
        assertTrue(store.loadPeople().isEmpty())
    }

    @Test
    fun `a debt naming a person who is not stored fails the load closed with ids only`() {
        val store = seeded()
        val sara = AddPerson(store)("Sara", id = "per-sara")
        LendMoney(store)("Sara", recv.id, cash.id, egp("300.00"), d1, t0, personId = sara.id)
        // Tamper with the row directly, the way a hand-edited file or a bad write would.
        db!!.openHelper.writableDatabase.execSQL("UPDATE `debt` SET `person_id` = 'per-ghost'")
        val failure = assertFailsWith<LedgerIntegrityException> { store.loadDebts() }
        assertTrue(failure.message!!.contains("names a person who is not stored"))
        assertFalse(failure.message!!.contains("Sara"), "a load failure names ids, never people")
    }

    @Test
    fun `backup carries people and the due date, and a copy without debts refuses to carry them`() {
        val store = seeded()
        val sara = AddPerson(store)("Sara", folder = "Family", id = "per-sara")
        LendMoney(store)(
            "Sara", recv.id, cash.id, egp("300.00"), d1, t0,
            personId = sara.id, dueDate = LocalDate.of(2026, 3, 20),
        )
        val source = db!!

        // A selective copy that leaves the debts group out must not carry the people either: a
        // person exists to be owed or to owe, so the names travel with the debts or not at all.
        val withoutDebts = KoshariBackup.Group.ALL - KoshariBackup.Group.DEBTS
        val selective = KoshariBackup.export(source, "0.1.0-phase1", 1L, passphrase = null, groups = withoutDebts)
        val selectivePayload = Json.parseToJsonElement(selective).jsonObject.getValue("payload").jsonObject
        assertFalse(selectivePayload.containsKey("persons"), "a copy without debts carries no people")
        assertFalse(selectivePayload.containsKey("debts"), "a copy without debts carries no debts")

        // A file that claims to leave the debts out while still carrying the people is refused on
        // restore, not trusted: the hash covers the payload, so editing the group list alone must
        // not turn a partial copy into a silent one.
        val withDebts = KoshariBackup.export(
            source, "0.1.0-phase1", 1L, passphrase = null, groups = KoshariBackup.Group.ALL - KoshariBackup.Group.TRASH,
        )
        assertTrue(withDebts.contains("\"debts\","), "the selective file lists the debts group it carries")
        val edited = withDebts.replace("\"debts\",", "")
        val refusalTarget = Room.databaseBuilder(ctx, KoshariDatabase::class.java, targetName)
            .allowMainThreadQueries().build()
        target = refusalTarget
        val refused = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(edited, null, refusalTarget)
        }
        assertTrue(refused.message!!.contains("leaves out debts"), refused.message!!)
        refusalTarget.close()
        target = null
        ctx.deleteDatabase(targetName)

        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val persons = Json.parseToJsonElement(backup).jsonObject.getValue("payload").jsonObject
            .getValue("persons").let { it.toString() }
        assertTrue(persons.contains("per-sara"), "the payload must carry the person row")

        val restoreInto = Room.databaseBuilder(ctx, KoshariDatabase::class.java, targetName)
            .allowMainThreadQueries().build()
        target = restoreInto
        KoshariBackup.restore(backup, null, restoreInto)

        val restoredStore = LedgerStore(restoreInto)
        assertEquals("Sara", restoredStore.loadPeople().single().name)
        assertEquals("Family", restoredStore.loadPeople().single().folder)
        assertEquals("per-sara", restoredStore.loadDebts().single().personId)
        assertEquals(LocalDate.of(2026, 3, 20), restoredStore.loadDebts().single().dueDate)
    }
}
