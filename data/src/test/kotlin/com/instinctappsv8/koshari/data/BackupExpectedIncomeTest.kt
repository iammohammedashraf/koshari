package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.ConfirmExpectedIncome
import com.instinctappsv8.koshari.domain.RegisterExpectedIncome
import com.instinctappsv8.koshari.domain.UnconfirmExpectedIncome
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.ExpectedIncome
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PR 1c: backup and restore carry expected income and protected-event owners (T8),
 * old-format backups still restore, and inconsistent files are rejected whole.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BackupExpectedIncomeTest {
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val salary = Category("cat-sal", "Salary", CategoryKind.INCOME)
    private val t0: Instant = Instant.parse("2026-03-10T10:00:00Z")
    private val clock: Clock = Clock.fixed(t0, ZoneOffset.UTC)
    private fun egp(m: String) = Money.ofMajor(m, Currency.EGP)
    private val json = Json { explicitNulls = false }

    private fun newDb(): KoshariDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun seeded(confirm: Boolean): Pair<KoshariDatabase, LedgerStore> {
        val db = newDb()
        val store = LedgerStore(db)
        val ledger = Ledger(listOf(cash).associateBy { it.id }, listOf(opening, salary).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0.minusSeconds(86400))
        store.saveAccounts(listOf(cash), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening, salary))
        store.savePosting(ledger, -1)
        RegisterExpectedIncome(store)(ExpectedIncome("ei-1", LocalDate.of(2026, 3, 1), egp("500.00"), "Salary"))
        if (confirm) ConfirmExpectedIncome(store, clock)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9))
        return db to store
    }

    private fun sha(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    /** Re-signs an edited payload with an honest hash, so only the content checks can reject it. */
    private fun rewrap(backup: String, dbVersion: Int? = null, edit: (JsonObject) -> JsonObject): String {
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = edit(container.getValue("payload").jsonObject)
        val text = json.encodeToString(JsonObject.serializer(), payload)
        var c = container + ("payload" to payload) + ("payloadSha256" to JsonPrimitive(sha(text)))
        if (dbVersion != null) c = c + ("dbVersion" to JsonPrimitive(dbVersion))
        return json.encodeToString(JsonObject.serializer(), JsonObject(c))
    }

    private fun assertEmpty(db: KoshariDatabase) {
        assertEquals(0, db.accountDao().count())
        assertEquals(0, db.eventDao().count())
        assertEquals(0, db.expectedIncomeDao().allRows().size)
        assertEquals(0, db.expectedIncomeDao().allOwners().size)
    }

    @Test fun t8_backup_after_confirmation_keeps_ownership_so_unconfirm_works() {
        for (passphrase in listOf<CharArray?>(null, "correct horse".toCharArray())) {
            val (source, srcStore) = seeded(confirm = true)
            val backup = KoshariBackup.export(source, "0.1.0", 1L, passphrase)
            val target = newDb()
            KoshariBackup.restore(backup, passphrase, target)
            val store = LedgerStore(target)
            assertEquals(srcStore.readStored().events, store.readStored().events)
            assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
            assertEquals(source.expectedIncomeDao().allOwners(), target.expectedIncomeDao().allOwners())
            assertEquals(source.versionDao().all(), target.versionDao().all())
            assertTrue(store.loadExpectedIncomes().single().isReceived)
            UnconfirmExpectedIncome(store, clock)("ei-1")
            assertEquals(egp("1000.00"), store.readStored().balanceOf(cash.id))
            assertFalse(store.loadExpectedIncomes().single().isReceived)
            source.close(); target.close()
        }
    }

    @Test fun registered_but_unconfirmed_row_round_trips_and_can_be_confirmed_once() {
        val (source, _) = seeded(confirm = false)
        val backup = KoshariBackup.export(source, "0.1.0", 1L)
        val target = newDb()
        KoshariBackup.restore(backup, null, target)
        val store = LedgerStore(target)
        ConfirmExpectedIncome(store, clock)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9))
        assertFailsWith<IllegalArgumentException> {
            ConfirmExpectedIncome(store, clock)("ei-1", cash.id, salary.id, egp("500.00"), LocalDate.of(2026, 3, 9))
        }
        assertEquals(egp("1500.00"), store.readStored().balanceOf(cash.id))
        source.close(); target.close()
    }

    /**
     * F-130: the expected-income group can only be left out while nothing has been confirmed.
     *
     * A confirmation posts income into an account, so its event is ledger data, and the integrity
     * check refuses a protected income without its owner. A selective file that dropped the group
     * anyway would be a file that cannot be restored, so the export refuses to write one.
     */
    @Test fun a_selective_backup_cannot_leave_out_a_confirmed_expected_income() {
        val (confirmed, _) = seeded(confirm = true)
        val failure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.export(
                confirmed, appVersion = "", createdAtUtcMs = 0L, passphrase = null,
                groups = setOf(KoshariBackup.Group.DEBTS),
            )
        }
        assertTrue(
            failure.message!!.contains("confirm or unconfirm"),
            failure.message!!,
        )

        // A pending registration is refused too (issue 119, item 11; D-097): the file that used to
        // be written here dropped the row, and nothing downstream could tell that from a row the
        // user never had. The way out is named in the message.
        val (pending, _) = seeded(confirm = false)
        val pendingFailure = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.export(
                pending, appVersion = "", createdAtUtcMs = 0L, passphrase = null,
                groups = setOf(KoshariBackup.Group.DEBTS),
            )
        }
        assertTrue(
            pendingFailure.message!!.contains("confirm or unconfirm"),
            pendingFailure.message!!,
        )
        confirmed.close()
        pending.close()
    }

    @Test fun a_backup_without_expected_income_keeps_the_pre_1c_payload_shape_and_old_format_restores() {
        val source = newDb()
        val store = LedgerStore(source)
        val ledger = Ledger(listOf(cash).associateBy { it.id }, listOf(opening).associateBy { it.id })
        val ev = ledger.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveAccounts(listOf(cash), mapOf(cash.id to ev.id))
        store.saveCategories(listOf(opening))
        store.savePosting(ledger, -1)
        val backup = KoshariBackup.export(source, "0.1.0", 1L)
        val payload = json.parseToJsonElement(backup).jsonObject.getValue("payload").jsonObject
        assertFalse(payload.containsKey("expectedIncomes"))
        assertFalse(payload.containsKey("protectedEventOwners"))
        // The same bytes labelled as a schema-2 backup (the oldest accepted shape) restore unchanged.
        val old = rewrap(backup, dbVersion = 2) { it }
        val target = newDb()
        KoshariBackup.restore(old, null, target)
        assertEquals(egp("1000.00"), LedgerStore(target).readStored().balanceOf(cash.id))
        assertEquals(0, target.expectedIncomeDao().allRows().size)
        source.close(); target.close()
    }

    @Test fun a_schema_2_backup_carrying_expected_income_data_is_rejected() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L), dbVersion = 2) { it }
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertTrue(e.message!!.contains("expected-income"))
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_newer_schema_than_the_app_is_rejected() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L), dbVersion = KoshariDatabase.DB_VERSION + 1) { it }
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_backup_with_the_owner_binding_removed_is_rejected_and_leaves_nothing() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L)) {
            JsonObject(it + ("protectedEventOwners" to JsonArray(emptyList())))
        }
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertTrue(e.message!!.contains("integrity"), e.message)
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_backup_whose_owner_names_a_missing_event_is_rejected_and_leaves_nothing() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L)) { p ->
            val owner = p.getValue("protectedEventOwners").jsonArray.first().jsonObject
            JsonObject(p + ("protectedEventOwners" to JsonArray(listOf(JsonObject(owner + ("eventId" to JsonPrimitive("ghost")))))))
        }
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_backup_with_a_duplicate_owner_binding_is_rejected_and_leaves_nothing() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L)) { p ->
            val owners = p.getValue("protectedEventOwners").jsonArray
            JsonObject(p + ("protectedEventOwners" to JsonArray(owners + owners)))
        }
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_backup_whose_row_points_at_no_event_is_rejected_and_leaves_nothing() {
        val (source, _) = seeded(confirm = true)
        val bad = rewrap(KoshariBackup.export(source, "0.1.0", 1L)) { p ->
            val row = p.getValue("expectedIncomes").jsonArray.first().jsonObject
            JsonObject(p + ("expectedIncomes" to JsonArray(listOf(JsonObject(row + ("receivedEventId" to JsonPrimitive("ghost")))))))
        }
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(bad, null, target) }
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_tampered_expected_income_payload_fails_the_hash_check() {
        val (source, _) = seeded(confirm = true)
        val backup = KoshariBackup.export(source, "0.1.0", 1L)
        val tampered = backup.replaceFirst("\"label\":\"Salary\"", "\"label\":\"Bonus\"")
        assertTrue(tampered != backup)
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(tampered, null, target) }
        assertTrue(e.message!!.contains("hash mismatch"))
        assertEmpty(target)
        source.close(); target.close()
    }

    @Test fun a_target_holding_only_a_registered_expected_income_is_not_empty() {
        val (source, _) = seeded(confirm = true)
        val backup = KoshariBackup.export(source, "0.1.0", 1L)
        val target = newDb()
        RegisterExpectedIncome(LedgerStore(target))(ExpectedIncome("ei-x", LocalDate.of(2026, 4, 1), egp("10.00"), "Gig"))
        val e = assertFailsWith<KoshariBackup.BackupException> { KoshariBackup.restore(backup, null, target) }
        assertTrue(e.message!!.contains("must be empty"))
        assertEquals(1, target.expectedIncomeDao().allRows().size)
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }
}
