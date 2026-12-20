package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * D-077: a credit limit belongs to a card or pay-later account. The write boundary refuses one on
 * any other kind; a row written before that boundary was closed is read without it rather than
 * failing the load. The strip is read-time only, so the stored row keeps what it has and the ruling
 * stays reversible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class StrayCreditLimitTest {
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun newDb() = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    private val t = Instant.parse("2027-01-01T08:00:00Z")

    @Test
    fun `a credit limit on a non-liability account is refused at the write boundary`() {
        val store = LedgerStore(newDb())
        store.saveCategories(listOf(Category("o", "Opening", CategoryKind.OPENING_BALANCE)))
        assertFailsWith<IllegalArgumentException> {
            AddAccount(store)("CIB", AccountKind.BANK, egp("1000"), "o", LocalDate.of(2027, 1, 1), t,
                creditLimit = egp("5000"))
        }
    }

    @Test
    fun `a stored limit its kind does not offer is not surfaced, and the stored row keeps it`() {
        val db = newDb()
        val store = LedgerStore(db)
        // Written straight to the table, the way a ledger from before the boundary would look.
        db.accountDao().upsertAll(
            listOf(
                AccountEntity(
                    id = "legacy-bank", name = "Old bank", kind = AccountKind.BANK.name,
                    currency = Currency.EGP.code, creditLimitMinor = egp("5000").minor,
                    phoneNumber = "01000000000",
                ),
            ),
        )

        val loaded = store.readStored().accounts.getValue("legacy-bank")
        assertNull(loaded.creditLimit, "the read declines to surface a limit the kind does not offer")
        // Everything else about the account is intact: this is a strip, not a rejection.
        assertEquals("Old bank", loaded.name)
        assertEquals(AccountKind.BANK, loaded.kind)
        assertEquals("01000000000", loaded.phoneNumber)

        // And the row itself is untouched: no rewrite, no migration.
        assertEquals(egp("5000").minor, db.accountDao().all().single { it.id == "legacy-bank" }.creditLimitMinor)
        db.close()
    }

    @Test
    fun `a card keeps its limit through the same read`() {
        val db = newDb()
        val store = LedgerStore(db)
        db.accountDao().upsertAll(
            listOf(
                AccountEntity(
                    id = "visa", name = "Visa", kind = AccountKind.CARD.name,
                    currency = Currency.EGP.code, creditLimitMinor = egp("20000").minor,
                    statementDay = 15, dueDay = 5,
                ),
            ),
        )
        assertEquals(egp("20000"), store.readStored().accounts.getValue("visa").creditLimit)
        db.close()
    }
}
