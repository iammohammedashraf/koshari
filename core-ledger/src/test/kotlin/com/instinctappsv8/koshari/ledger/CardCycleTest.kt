package com.instinctappsv8.koshari.ledger

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P-13: closing days 29 to 31 fall back to the last day of shorter months. */
class CardCycleTest {
    private val cycle31 = CardCycle(31)
    private val cycle29 = CardCycle(29)

    @Test fun `a closing day of 31 closes february on the 28th and april on the 30th`() {
        // The pack's own example (docs/02-policy-register.md P-13).
        assertEquals(LocalDate.of(2027, 2, 28), cycle31.closingDate(YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2027, 4, 30), cycle31.closingDate(YearMonth.of(2027, 4)))
        assertEquals(LocalDate.of(2027, 1, 31), cycle31.closingDate(YearMonth.of(2027, 1)))
    }

    @Test fun `a leap february closes on the 29th`() {
        assertEquals(LocalDate.of(2028, 2, 29), cycle31.closingDate(YearMonth.of(2028, 2)))
    }

    @Test fun `a closing day of 29 clamps in february only`() {
        assertEquals(LocalDate.of(2027, 2, 28), cycle29.closingDate(YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2027, 3, 29), cycle29.closingDate(YearMonth.of(2027, 3)))
    }

    @Test fun `a purchase on the closing day belongs to the statement that closes that day`() {
        val closing = LocalDate.of(2027, 4, 30)
        assertEquals(closing, cycle31.statementClosingFor(closing))
        assertTrue(cycle31.isClosingDay(closing))
    }

    @Test fun `a purchase before the closing day belongs to this month's statement`() {
        assertEquals(LocalDate.of(2027, 4, 30), cycle31.statementClosingFor(LocalDate.of(2027, 4, 1)))
        assertEquals(LocalDate.of(2027, 4, 30), cycle31.statementClosingFor(LocalDate.of(2027, 4, 29)))
    }

    @Test fun `a purchase after the closing day belongs to next month's statement`() {
        assertEquals(LocalDate.of(2027, 5, 31), cycle31.statementClosingFor(LocalDate.of(2027, 5, 1)))
        // 31 December is the closing day of the December statement, not January's.
        assertEquals(LocalDate.of(2027, 12, 31), cycle31.statementClosingFor(LocalDate.of(2027, 12, 31)))
        // A closing day of 1 rolls the year over: 31 December closes on 1 January.
        assertEquals(LocalDate.of(2028, 1, 1), CardCycle(1).statementClosingFor(LocalDate.of(2027, 12, 31)))
    }

    @Test fun `february 28 is a closing day only in the short month`() {
        assertTrue(cycle31.isClosingDay(LocalDate.of(2027, 2, 28)))
        assertFalse(cycle31.isClosingDay(LocalDate.of(2027, 3, 28)))
        // A purchase on 28 February closes that same day, because the cycle closes on
        // the 28th in February; it does not spill into March.
        assertEquals(LocalDate.of(2027, 2, 28), cycle31.statementClosingFor(LocalDate.of(2027, 2, 28)))
    }

    @Test fun `a closing day outside 1 to 31 is refused`() {
        assertFailsWith<IllegalArgumentException> { CardCycle(0) }
        assertFailsWith<IllegalArgumentException> { CardCycle(32) }
    }
}
