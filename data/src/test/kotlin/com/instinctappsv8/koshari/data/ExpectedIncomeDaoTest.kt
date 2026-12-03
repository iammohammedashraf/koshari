package com.instinctappsv8.koshari.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the storage semantics PR 1a promises, before PR 1b builds on them:
 * round trip with null and boolean mapping, a duplicate owner binding aborts
 * instead of overwriting, an owner row for a missing event is rejected, and an
 * owned event cannot be deleted (RESTRICT).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExpectedIncomeDaoTest {
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    private fun event(id: String, seq: Int) = LedgerEventEntity(
        id = id, effectiveDate = "2026-01-01", createdAt = 1L, kind = "INCOME", groupId = "g-$id",
        reversesEventId = null, note = null, source = "MANUAL", seq = seq, reversed = false, nonReversible = true,
    )

    @Test fun rows_round_trip_with_nulls_booleans_and_stable_order() {
        val db = newDb()
        try {
            val dao = db.expectedIncomeDao()
            val b = ExpectedIncomeEntity("b", "2026-03-02", 100, "EGP", "later", true, 80, "ev-1")
            val a = ExpectedIncomeEntity("a", "2026-03-01", 200, "EGP", "earlier", false, 100, null)
            dao.upsertRows(listOf(b, a))
            assertEquals(listOf(a, b), dao.allRows())
            assertNull(dao.allRows().first().receivedEventId)
            dao.upsertRows(listOf(a.copy(receivedEventId = "ev-2")))
            assertEquals("ev-2", dao.allRows().first().receivedEventId)
        } finally { db.close() }
    }

    @Test fun owner_bindings_abort_on_duplicate_reject_missing_events_and_restrict_event_delete() {
        val db = newDb()
        try {
            val dao = db.expectedIncomeDao()
            // Owner for an event that does not exist is rejected (foreign key).
            assertFailsWith<SQLiteConstraintException> {
                dao.insertOwners(listOf(ProtectedEventOwnerEntity("ev-missing", "inc-1")))
            }
            db.eventDao().insertPosting(listOf(event("ev-1", 0)), emptyList(), flags = emptyList())
            dao.insertOwners(listOf(ProtectedEventOwnerEntity("ev-1", "inc-1")))
            // A second binding for the same event aborts, it never overwrites the owner.
            assertFailsWith<SQLiteConstraintException> {
                dao.insertOwners(listOf(ProtectedEventOwnerEntity("ev-1", "inc-OTHER")))
            }
            assertEquals(listOf(ProtectedEventOwnerEntity("ev-1", "inc-1")), dao.allOwners())
            // An owned event cannot be deleted out from under its binding.
            assertFailsWith<SQLiteConstraintException> {
                db.openHelper.writableDatabase.execSQL("DELETE FROM ledger_event WHERE id = 'ev-1'")
            }
        } finally { db.close() }
    }
}
