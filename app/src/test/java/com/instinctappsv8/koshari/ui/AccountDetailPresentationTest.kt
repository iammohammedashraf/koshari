package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What the account detail draws, asserted without a device.
 *
 * The builder tests assert the rows the builder produces. This asserts what the screen does with
 * them, which is where a narrowed period lost its list.
 */
class AccountDetailPresentationTest {

    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun row(id: String, name: String = "Food") = HistoryRow(
        eventId = id,
        date = LocalDate.of(2026, 12, 2),
        kind = EventKind.EXPENSE,
        amount = egp("-100.00"),
        counterpart = Counterpart.Category(name),
        note = null,
        reversed = false,
        isReversal = false,
    )

    private fun view(rows: List<HistoryRow>, periodRowCount: Int) = AccountDetailView(
        accountId = "acc-cash",
        accountName = "Cash",
        debitCard = null,
        period = null,
        rows = rows,
        periodRowCount = periodRowCount,
        netMovement = egp("0.00"),
        closingBalance = egp("0.00"),
    )

    @Test
    fun `a narrowed period draws its matching rows under the count`() {
        val narrowed = view(rows = listOf(row("ev-1")), periodRowCount = 3)
        assertEquals("the count says one of three", 1 to 3, narrowed.showingCount)
        assertEquals(
            "the matching row is drawn under the count",
            DetailList.Rows(listOf(row("ev-1"))),
            narrowed.detailList,
        )
    }

    @Test
    fun `a period with nothing surviving says there are no matches and still counts`() {
        val nothing = view(rows = emptyList(), periodRowCount = 3)
        assertEquals("the count says none of three", 0 to 3, nothing.showingCount)
        assertEquals("the screen says there are no matches", DetailList.NoMatches, nothing.detailList)
    }

    @Test
    fun `an unnarrowed period draws every row and no count`() {
        val all = view(rows = listOf(row("ev-1"), row("ev-2", "Fuel")), periodRowCount = 2)
        assertNull("no count when nothing is narrowed", all.showingCount)
        assertEquals("every row is drawn", DetailList.Rows(all.rows), all.detailList)
    }
}
