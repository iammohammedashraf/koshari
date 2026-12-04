package com.instinctappsv8.koshari.ledger

import java.time.LocalDate
import java.time.YearMonth

/**
 * P-13: the statement cycle of a credit or pay-later account.
 *
 * The closing day is fixed per account (1 to 31). A day of 29 to 31 in a shorter
 * month closes on that month's last day, so a closing day of 31 closes February
 * 2027 on the 28th and April on the 30th. A purchase made ON the closing day
 * belongs to the statement that closes that day, not the next one.
 *
 * Dates are local calendar dates; this class never looks at a clock or a zone, so
 * a daylight-saving change cannot move a purchase into another statement.
 *
 * The due date is deliberately NOT computed here. P-13 fixes the closing day and
 * says a due date that lands on a weekend or holiday is shown as stated with a
 * note, but it does not say which month the due day falls in. That is a money
 * rule, so it is escalated rather than guessed.
 */
data class CardCycle(val closingDay: Int) {
    init {
        require(closingDay in 1..31) { "a closing day must be between 1 and 31, got $closingDay" }
    }

    /** The day this cycle closes in [month], clamped to that month's length. */
    fun closingDate(month: YearMonth): LocalDate =
        month.atDay(minOf(closingDay, month.lengthOfMonth()))

    /**
     * The statement a purchase on [date] belongs to: the cycle whose closing date
     * is on or after the purchase. A purchase on the closing day closes with that
     * statement (P-13).
     */
    fun statementClosingFor(date: LocalDate): LocalDate {
        val thisMonth = closingDate(YearMonth.from(date))
        return if (!date.isAfter(thisMonth)) thisMonth else closingDate(YearMonth.from(date).plusMonths(1))
    }

    /** True when [date] is the closing day of its own statement. */
    fun isClosingDay(date: LocalDate): Boolean = closingDate(YearMonth.from(date)) == date
}
