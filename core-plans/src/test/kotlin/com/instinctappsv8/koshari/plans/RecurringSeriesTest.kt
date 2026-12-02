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
        RecurringSeries.create(kind, day, YearMonth.of(2027, 1), 6, egp("6200"))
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

    private val jan = YearMonth.of(2027, 1)
    private fun restore(
        revisions: Map<YearMonth, Money> = mapOf(jan to egp("6200")),
        overrides: Map<YearMonth, Money> = emptyMap(),
        posted: Map<YearMonth, Money> = emptyMap(),
        skipped: Map<YearMonth, Money> = emptyMap(),
    ) = RecurringSeries.restore(SeriesKind.EXPENSE, 1, jan, 6, revisions, overrides, posted, skipped)

    @Test fun restored_money_is_validated() {
        val usd = Currency.entries.first { it != Currency.EGP }
        assertFailsWith<IllegalArgumentException> { restore(posted = mapOf(jan to Money.ofMajor("-100", Currency.EGP))) }
        assertFailsWith<IllegalArgumentException> { restore(posted = mapOf(jan to Money.ofMajor("0", Currency.EGP))) }
        assertFailsWith<IllegalArgumentException> { restore(posted = mapOf(jan to Money.ofMajor("5", usd))) }
        assertFailsWith<IllegalArgumentException> { restore(overrides = mapOf(jan to Money.ofMajor("5", usd))) }
        assertFailsWith<IllegalArgumentException> { restore(skipped = mapOf(jan to Money.ofMajor("5", usd))) }
        assertFailsWith<IllegalArgumentException> { restore(revisions = mapOf(jan to Money.ofMajor("5", usd))) }
    }

    @Test fun revisions_keys_outside_series_are_rejected() {
        assertFailsWith<IllegalArgumentException> {
            restore(revisions = mapOf(jan to egp("6200"), YearMonth.of(2028, 1) to egp("1")))
        }
    }

    @Test fun restore_round_trips_history() {
        val s = restore(posted = mapOf(jan to egp("6200")))
        assertEquals(OccurrenceState.POSTED, s.occurrences()[0].state)
        assertEquals(s, restore(posted = mapOf(jan to egp("6200"))))
    }

    @Test fun non_egp_base_series_is_rejected() {
        val usd = Currency.entries.first { it != Currency.EGP }
        assertFailsWith<IllegalArgumentException> {
            RecurringSeries.create(SeriesKind.EXPENSE, 1, jan, 6, Money.ofMajor("6200", usd))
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

    @Test fun override_then_post_keeps_posted_amount_and_restore_rejects_overlap() {
        val s = rent().edit(EditScope.THIS_OCCURRENCE, d("2027-03-01"), egp("7000")).post(d("2027-03-01"))
        assertEquals(7000L, s.occurrences()[2].amount.minor / 100)
        val m = YearMonth.of(2027, 3)
        assertFailsWith<IllegalArgumentException> {
            restore(posted = mapOf(m to egp("7000")), overrides = mapOf(m to egp("7000")))
        }
    }

    @Test fun whole_series_on_fully_settled_series_changes_nothing() {
        var s = rent()
        for (i in 1..6) s = s.post(d("2027-0$i-01"))
        assertEquals(s, s.edit(EditScope.WHOLE_SERIES, d("2027-06-01"), egp("1")))
    }

    @Test fun later_changes_to_a_callers_map_do_not_change_the_series() {
        val posted = mutableMapOf(jan to egp("6200"))
        val revisions = mutableMapOf(jan to egp("6200"))
        val s = restore(revisions = revisions, posted = posted)
        posted[jan] = egp("1")
        revisions[jan] = egp("1")
        assertEquals(6200L, s.occurrences()[0].amount.minor / 100)
        assertEquals(6200L, s.occurrences()[1].amount.minor / 100)
    }
}
