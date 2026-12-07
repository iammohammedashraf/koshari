package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardCycleTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)

    // P-13 worked example: closing day 31. February 2027 closes on 28 February, April on 30 April.
    @Test fun closing_day_31_clamps_to_short_months() {
        assertEquals(d("2027-02-28"), CardCycle.clampDay(31, YearMonth.of(2027, 2)))
        assertEquals(d("2027-04-30"), CardCycle.clampDay(31, YearMonth.of(2027, 4)))
        assertEquals(d("2028-02-29"), CardCycle.clampDay(31, YearMonth.of(2028, 2)))
        assertEquals(d("2027-01-31"), CardCycle.clampDay(31, YearMonth.of(2027, 1)))
    }

    @Test fun purchase_on_closing_day_belongs_to_that_statement() {
        assertEquals(d("2027-02-28"), CardCycle.statementClosingFor(d("2027-02-28"), 31))
        assertEquals(d("2027-04-30"), CardCycle.statementClosingFor(d("2027-04-30"), 31))
        assertEquals(d("2027-03-31"), CardCycle.statementClosingFor(d("2027-03-01"), 31))
    }

    @Test fun day_after_closing_belongs_to_next_statement() {
        assertEquals(d("2027-03-15"), CardCycle.statementClosingFor(d("2027-02-16"), 15))
        assertEquals(d("2027-02-15"), CardCycle.statementClosingFor(d("2027-02-15"), 15))
        assertEquals(d("2027-02-15"), CardCycle.statementClosingFor(d("2027-01-16"), 15))
    }

    @Test fun december_rolls_into_next_year() {
        assertEquals(d("2027-01-15"), CardCycle.statementClosingFor(d("2026-12-20"), 15))
    }

    @Test fun period_runs_from_day_after_previous_closing() {
        val p = CardCycle.periodOf(d("2027-02-28"), 31)
        assertEquals(d("2027-02-01"), p.start)
        assertEquals(d("2027-02-28"), p.endInclusive)
        val p2 = CardCycle.periodOf(d("2027-05-31"), 31)
        assertEquals(d("2027-05-01"), p2.start)
    }

    @Test fun every_day_of_a_year_falls_in_exactly_one_period() {
        for (closingDay in listOf(1, 15, 29, 30, 31)) {
            var day = d("2027-01-01")
            while (day < d("2027-12-31")) {
                val closing = CardCycle.statementClosingFor(day, closingDay)
                assertTrue(day in CardCycle.periodOf(closing, closingDay), "day $day closing $closing day $closingDay")
                day = day.plusDays(1)
            }
        }
    }

    @Test fun due_date_is_first_due_day_after_closing() {
        assertEquals(d("2027-03-10"), CardCycle.dueDateFor(d("2027-02-28"), 10))
        assertEquals(d("2027-03-20"), CardCycle.dueDateFor(d("2027-02-28"), 20))
        assertEquals(d("2027-02-28"), CardCycle.dueDateFor(d("2027-02-10"), 31))
        assertEquals(d("2027-05-02"), CardCycle.dueDateFor(d("2027-04-30"), 2))
    }

    @Test fun weekend_due_date_is_flagged_not_moved() {
        // 2027-03-12 is a Friday
        val due = CardCycle.dueDateWithNote(d("2027-02-28"), 12)
        assertEquals(d("2027-03-12"), due.date)
        assertTrue(due.fallsOnWeekend)
        val weekday = CardCycle.dueDateWithNote(d("2027-02-28"), 10)
        assertFalse(weekday.fallsOnWeekend)
    }

    @Test fun available_never_exceeds_limit_or_goes_negative() {
        val limit = egp("10000")
        assertEquals(egp("7000"), CardCycle.available(limit, egp("-3000")))
        assertEquals(limit, CardCycle.available(limit, egp("500")))
        assertEquals(egp("0"), CardCycle.available(limit, egp("-12000")))
        assertEquals(limit, CardCycle.available(limit, egp("0")))
    }

    @Test fun invalid_day_rejected() {
        assertFailsWith<IllegalArgumentException> { CardCycle.clampDay(0, YearMonth.of(2027, 1)) }
        assertFailsWith<IllegalArgumentException> { CardCycle.clampDay(32, YearMonth.of(2027, 1)) }
    }

    // DS-B5 (pass B Medium): a negative card limit must never produce negative available credit.
    @Test fun available_rejects_negative_limit() {
        assertFailsWith<IllegalArgumentException> { CardCycle.available(egp("-100"), egp("200")) }
        val limit = egp("10000")
        assertEquals(egp("0"), CardCycle.available(limit, egp("-12000")))
        assertEquals(limit, CardCycle.available(limit, egp("500")))
        assertEquals(egp("7000"), CardCycle.available(limit, egp("-3000")))
    }

    // Pass B policy test: a clamped due day equal to the closing date moves to next month.
    @Test fun due_date_clamp_equal_to_closing_goes_to_next_month() {
        // closing day 28, due day 31: February's clamped due date (28 Feb) is not after the
        // closing (28 Feb), so the due date is 31 March.
        assertEquals(d("2027-03-31"), CardCycle.dueDateFor(d("2027-02-28"), 31))
        assertEquals(d("2027-02-28"), CardCycle.dueDateFor(d("2027-02-27"), 31))
    }

    @Test
    fun closing_on_or_before_returns_the_statement_that_has_closed() {
        // Closing day 15: on the 20th the closed statement is the 15th, not the 15th of next month.
        assertEquals(LocalDate.of(2027, 1, 15), CardCycle.closingOnOrBefore(LocalDate.of(2027, 1, 20), 15))
        // On the closing day itself the statement that closes that day has closed.
        assertEquals(LocalDate.of(2027, 1, 15), CardCycle.closingOnOrBefore(LocalDate.of(2027, 1, 15), 15))
        // Before the closing day, the previous month's statement is the latest closed one.
        assertEquals(LocalDate.of(2026, 12, 15), CardCycle.closingOnOrBefore(LocalDate.of(2027, 1, 10), 15))
        // Clamping still applies at month ends: closing day 31 in February.
        assertEquals(LocalDate.of(2027, 2, 28), CardCycle.closingOnOrBefore(LocalDate.of(2027, 3, 5), 31))
    }

    /** D-044: the closing date itself is never returned as a closing date that has fully ended. */
    @Test
    fun closingBeforeNeverReturnsTheClosingDayItself() {
        assertEquals(LocalDate.of(2026, 12, 15), CardCycle.closingBefore(LocalDate.of(2027, 1, 15), 15))
        assertEquals(LocalDate.of(2027, 1, 15), CardCycle.closingBefore(LocalDate.of(2027, 1, 16), 15))
        assertEquals(LocalDate.of(2027, 1, 15), CardCycle.closingBefore(LocalDate.of(2027, 1, 20), 15))
        assertEquals(LocalDate.of(2027, 1, 31), CardCycle.closingBefore(LocalDate.of(2027, 2, 1), 31))
    }
}
