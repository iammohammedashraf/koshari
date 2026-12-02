package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RecurringSeriesTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun egp(s: String) = Money.ofMajor(s, Currency.EGP)
    private fun rent(kind: SeriesKind = SeriesKind.EXPENSE, day: Int = 1) =
        RecurringSeries(kind, day, YearMonth.of(2027, 1), 6, mapOf(YearMonth.of(2027, 1) to egp("6200")))
    private fun amounts(s: RecurringSeries) = s.occurrences().map { it.amount.minor / 100 }

    // P-14 worked example: rent 6,200 -> 6,500 from March, "this and future" on 1 March.
    @Test fun rent_example_this_and_future_keeps_january_and_february() {
        val s = rent().post(d("2027-01-01")).post(d("2027-02-01"))
            .edit(EditScope.THIS_AND_FUTURE, d("2027-03-01"), egp("6500"))
        assertEquals(listOf(6200L, 6200, 6500, 6500, 6500, 6500), amounts(s))
        assertEquals(OccurrenceState.POSTED, s.occurrences()[0].state)
    }

    @Test fun this_occurrence_only_changes_one_month() {
        val s = rent().edit(EditScope.THIS_OCCURRENCE, d("2027-03-01"), egp("7000"))
        assertEquals(listOf(6200L, 6200, 7000, 6200, 6200, 6200), amounts(s))
    }

    @Test fun whole_series_never_changes_posted_occurrences() {
        val s = rent().post(d("2027-01-01")).post(d("2027-02-01"))
            .edit(EditScope.WHOLE_SERIES, d("2027-04-01"), egp("6500"))
        assertEquals(listOf(6200L, 6200, 6500, 6500, 6500, 6500), amounts(s))
    }

    @Test fun whole_series_with_nothing_posted_changes_all() {
        val s = rent().edit(EditScope.WHOLE_SERIES, d("2027-03-01"), egp("6500"))
        assertEquals(List(6) { 6500L }, amounts(s))
    }

    @Test fun whole_series_replaces_earlier_future_edits() {
        val s = rent().edit(EditScope.THIS_OCCURRENCE, d("2027-05-01"), egp("9000"))
            .edit(EditScope.WHOLE_SERIES, d("2027-02-01"), egp("6500"))
        assertEquals(List(6) { 6500L }, amounts(s))
    }

    @Test fun this_and_future_clears_later_single_overrides() {
        val s = rent().edit(EditScope.THIS_OCCURRENCE, d("2027-05-01"), egp("9000"))
            .edit(EditScope.THIS_AND_FUTURE, d("2027-03-01"), egp("6500"))
        assertEquals(List(4) { 6500L }, amounts(s).drop(2))
    }

    @Test fun later_this_and_future_after_earlier_one() {
        val s = rent().edit(EditScope.THIS_AND_FUTURE, d("2027-03-01"), egp("6500"))
            .edit(EditScope.THIS_AND_FUTURE, d("2027-05-01"), egp("7000"))
        assertEquals(listOf(6200L, 6200, 6500, 6500, 7000, 7000), amounts(s))
    }

    @Test fun posted_occurrence_cannot_be_edited_or_reposted() {
        val s = rent().post(d("2027-01-01"))
        assertFailsWith<IllegalArgumentException> { s.edit(EditScope.THIS_OCCURRENCE, d("2027-01-01"), egp("1")) }
        assertFailsWith<IllegalArgumentException> { s.edit(EditScope.THIS_AND_FUTURE, d("2027-01-01"), egp("1")) }
        assertFailsWith<IllegalArgumentException> { s.post(d("2027-01-01")) }
        assertFailsWith<IllegalArgumentException> { s.skip(d("2027-01-01")) }
    }

    @Test fun skipped_counts_as_progress_for_instalments_and_loans_only() {
        for (k in listOf(SeriesKind.INSTALMENT, SeriesKind.LOAN)) {
            val s = rent(k).post(d("2027-01-01")).skip(d("2027-02-01"))
            assertEquals(2, s.paidProgress())
            assertEquals(OccurrenceState.SKIPPED, s.occurrences()[1].state)
        }
        val e = rent().post(d("2027-01-01")).skip(d("2027-02-01"))
        assertEquals(1, e.paidProgress())
        assertEquals(OccurrenceState.SKIPPED, e.occurrences()[1].state)
    }

    @Test fun posted_amount_is_frozen_even_if_series_edited_from_earlier_date() {
        val s = rent().edit(EditScope.THIS_AND_FUTURE, d("2027-03-01"), egp("6500")).post(d("2027-03-01"))
            .edit(EditScope.THIS_AND_FUTURE, d("2027-02-01"), egp("5000"))
        assertEquals(6500L, s.occurrences()[2].amount.minor / 100)
        assertEquals(listOf(6200L, 5000, 6500, 5000, 5000, 5000), amounts(s))
    }

    @Test fun day_31_clamps_and_dates_must_be_occurrences() {
        val s = rent(day = 31)
        assertEquals(d("2027-02-28"), s.occurrences()[1].date)
        assertFailsWith<IllegalArgumentException> { s.post(d("2027-02-27")) }
        assertFailsWith<IllegalArgumentException> { s.post(d("2028-01-31")) }
    }

    @Test fun rejects_non_positive_and_foreign_currency() {
        assertFailsWith<IllegalArgumentException> { rent().edit(EditScope.THIS_OCCURRENCE, d("2027-01-01"), egp("0")) }
        assertFailsWith<IllegalArgumentException> {
            rent().edit(EditScope.THIS_OCCURRENCE, d("2027-01-01"), Money.ofMajor("5", Currency.entries.first { it != Currency.EGP }))
        }
    }

    @Test fun forged_posted_or_override_money_is_rejected() {
        val usd = Currency.entries.first { it != Currency.EGP }
        val s = rent()
        val jan = YearMonth.of(2027, 1)
        assertFailsWith<IllegalArgumentException> { s.copy(posted = mapOf(jan to Money.ofMajor("-100", Currency.EGP))) }
        assertFailsWith<IllegalArgumentException> { s.copy(posted = mapOf(jan to Money.ofMajor("0", Currency.EGP))) }
        assertFailsWith<IllegalArgumentException> { s.copy(posted = mapOf(jan to Money.ofMajor("5", usd))) }
        assertFailsWith<IllegalArgumentException> { s.copy(overrides = mapOf(jan to Money.ofMajor("5", usd))) }
        assertFailsWith<IllegalArgumentException> { s.copy(skipped = mapOf(jan to Money.ofMajor("5", usd))) }
    }

    @Test fun non_egp_base_series_is_rejected() {
        val usd = Currency.entries.first { it != Currency.EGP }
        assertFailsWith<IllegalArgumentException> {
            RecurringSeries(SeriesKind.EXPENSE, 1, YearMonth.of(2027, 1), 6, mapOf(YearMonth.of(2027, 1) to Money.ofMajor("6200", usd)))
        }
    }

    @Test fun skipped_amounts_are_frozen_and_not_edit_targets() {
        val s = rent(SeriesKind.INSTALMENT).post(d("2027-01-01")).skip(d("2027-02-01"))
        assertFailsWith<IllegalArgumentException> { s.edit(EditScope.THIS_AND_FUTURE, d("2027-02-01"), egp("5000")) }
        assertFailsWith<IllegalArgumentException> { s.edit(EditScope.THIS_OCCURRENCE, d("2027-02-01"), egp("5000")) }
        val w = s.edit(EditScope.WHOLE_SERIES, d("2027-03-01"), egp("6500"))
        assertEquals(listOf(6200L, 6200, 6500, 6500, 6500, 6500), amounts(w))
        val e = s.edit(EditScope.THIS_AND_FUTURE, d("2027-03-01"), egp("6500"))
        assertEquals(OccurrenceState.SKIPPED, e.occurrences()[1].state)
        assertEquals(2, e.paidProgress())
    }

    @Test fun earlier_edit_cannot_change_a_later_skipped_amount() {
        val s = rent().post(d("2027-01-01")).skip(d("2027-03-01"))
            .edit(EditScope.THIS_AND_FUTURE, d("2027-02-01"), egp("5000"))
        assertEquals(listOf(6200L, 5000, 6200, 5000, 5000, 5000), amounts(s))
    }
}
