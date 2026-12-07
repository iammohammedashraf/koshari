package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.money.Money
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * P-13 card statement cycles and dates.
 *
 * All dates are local calendar dates (Africa/Cairo); nothing here touches a time
 * zone, so daylight saving can never shift a purchase to another day.
 */
object CardCycle {

    /** Default Egyptian weekend. The app shows a note on such a due date; it never moves it. */
    val DEFAULT_WEEKEND: Set<DayOfWeek> = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)

    /** A closing or due day of 29 to 31 moves to the last day of a shorter month. */
    fun clampDay(day: Int, month: YearMonth): LocalDate {
        require(day in 1..31) { "day of month must be 1..31, got $day" }
        return month.atDay(minOf(day, month.lengthOfMonth()))
    }

    /**
     * The closing date of the statement a purchase belongs to. A purchase on the
     * closing day belongs to the statement that closes that day.
     */
    fun statementClosingFor(purchaseDate: LocalDate, closingDay: Int): LocalDate {
        val thisMonth = clampDay(closingDay, YearMonth.from(purchaseDate))
        return if (purchaseDate <= thisMonth) thisMonth
        else clampDay(closingDay, YearMonth.from(purchaseDate).plusMonths(1))
    }

    /**
     * The most recent closing date on or before [date]: the statement that has actually
     * closed. [statementClosingFor] gives the closing of the period a date falls in, which
     * is still in the future until the closing day arrives.
     */
    /**
     * D-044: the most recent closing date that has fully ended. The closing day itself is never
     * returned: on that day this is the previous cycle's closing date, because a statement may
     * only be issued once its closing date is behind the user, not on the morning of it.
     */
    fun closingBefore(date: LocalDate, closingDay: Int): LocalDate {
        val candidate = closingOnOrBefore(date, closingDay)
        return if (candidate == date) closingOnOrBefore(date.minusDays(1), closingDay) else candidate
    }

    fun closingOnOrBefore(date: LocalDate, closingDay: Int): LocalDate {
        val next = statementClosingFor(date, closingDay)
        return if (next <= date) next else previousClosing(next, closingDay)
    }

    /** The closing date of the statement before the one that closes on [closing]. */
    fun previousClosing(closing: LocalDate, closingDay: Int): LocalDate =
        clampDay(closingDay, YearMonth.from(closing).minusMonths(1))

    /** A statement covers purchases after the previous closing date up to and including [closing]. */
    fun periodOf(closing: LocalDate, closingDay: Int): ClosedRange<LocalDate> =
        previousClosing(closing, closingDay).plusDays(1)..closing

    /**
     * The due date for the statement that closes on [closing]: the first due-day
     * date strictly after the closing date.
     */
    fun dueDateFor(closing: LocalDate, dueDay: Int): LocalDate {
        val sameMonth = clampDay(dueDay, YearMonth.from(closing))
        return if (sameMonth > closing) sameMonth
        else clampDay(dueDay, YearMonth.from(closing).plusMonths(1))
    }

    /**
     * The due date exactly as stated, with a flag when it falls on a weekend.
     * Holidays are not known to the app, so no holiday note is ever invented;
     * the date is never moved to guess the bank's rule.
     */
    data class DueDate(val date: LocalDate, val fallsOnWeekend: Boolean)

    fun dueDateWithNote(
        closing: LocalDate,
        dueDay: Int,
        weekend: Set<DayOfWeek> = DEFAULT_WEEKEND,
    ): DueDate = noteFor(dueDateFor(closing, dueDay), weekend)

    /**
     * The weekend note for a date already fixed (D-017: an issued statement's due date is
     * frozen, so the note is applied to the stored date instead of a recomputed one).
     */
    fun noteFor(date: LocalDate, weekend: Set<DayOfWeek> = DEFAULT_WEEKEND): DueDate =
        DueDate(date, date.dayOfWeek in weekend)

    /**
     * A card never shows "available" above its limit. A card balance is <= 0 when
     * money is owed; an overpaid (positive) balance does not raise availability
     * above the limit, and a balance beyond the limit shows zero, never negative.
     */
    fun available(limit: Money, balance: Money): Money {
        require(limit.minor >= 0) { "card limit cannot be negative, got ${limit.format()}" }
        val raw = limit + balance
        return when {
            raw > limit -> limit
            raw < Money.zero(limit.currency) -> Money.zero(limit.currency)
            else -> raw
        }
    }
}
