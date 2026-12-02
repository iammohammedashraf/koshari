package com.instinctappsv8.koshari.plans

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.LocalDate
import java.time.YearMonth

/**
 * P-14 recurring payments: what an edit changes.
 *
 * A monthly series is an immutable value. Every edit returns a new series and asks
 * for one scope: this occurrence only, this and future, or the whole series.
 * A posted occurrence keeps the amount it was posted with and is never changed by
 * any edit. A skipped occurrence is recorded as skipped. It counts as paid progress
 * for instalments and loans only, never for expenses.
 */
enum class SeriesKind(val skipCountsAsPaid: Boolean) { EXPENSE(false), INSTALMENT(true), LOAN(true) }

enum class EditScope { THIS_OCCURRENCE, THIS_AND_FUTURE, WHOLE_SERIES }

enum class OccurrenceState { SCHEDULED, POSTED, SKIPPED }

data class Occurrence(val date: LocalDate, val amount: Money, val state: OccurrenceState)

class RecurringSeries private constructor(
    val kind: SeriesKind,
    val dayOfMonth: Int,
    val firstMonth: YearMonth,
    val count: Int,
    /** Base amount, effective from each [revisions] key. Always holds the first month. */
    revisionsIn: Map<YearMonth, Money>,
    overridesIn: Map<YearMonth, Money> = emptyMap(),
    postedIn: Map<YearMonth, Money> = emptyMap(),
    /** Skipped months keep the amount they carried when skipped; later edits never change them. */
    skippedIn: Map<YearMonth, Money> = emptyMap(),
) {
    // Owned snapshots: a caller's mutable map can never change an existing series later.
    private val revisions: Map<YearMonth, Money> = revisionsIn.toMap()
    private val overrides: Map<YearMonth, Money> = overridesIn.toMap()
    private val posted: Map<YearMonth, Money> = postedIn.toMap()
    private val skipped: Map<YearMonth, Money> = skippedIn.toMap()

    private fun copy(
        revisions: Map<YearMonth, Money> = this.revisions,
        overrides: Map<YearMonth, Money> = this.overrides,
        posted: Map<YearMonth, Money> = this.posted,
        skipped: Map<YearMonth, Money> = this.skipped,
    ) = RecurringSeries(kind, dayOfMonth, firstMonth, count, revisions, overrides, posted, skipped)

    override fun equals(other: Any?) = other is RecurringSeries && kind == other.kind &&
        dayOfMonth == other.dayOfMonth && firstMonth == other.firstMonth && count == other.count &&
        revisions == other.revisions && overrides == other.overrides && posted == other.posted && skipped == other.skipped

    override fun hashCode() = listOf(kind, dayOfMonth, firstMonth, count, revisions, overrides, posted, skipped).hashCode()

    init {
        require(dayOfMonth in 1..31) { "day of month must be 1..31" }
        require(count in 1..1200) { "count must be 1..1200" }
        require(firstMonth in revisions.keys) { "series needs an amount for its first month" }
        require(revisions.values.all { it.minor > 0 }) { "amount must be positive" }
        require(overrides.values.all { it.minor > 0 }) { "amount must be positive" }
        require(revisions.keys.all { inRange(it) }) { "revision month outside the series" }
        require(posted.values.all { it.minor > 0 } && skipped.values.all { it.minor > 0 }) { "amount must be positive" }
        require((revisions.values + overrides.values + posted.values + skipped.values).all { it.currency == Currency.EGP }) {
            "EGP only in 1.0"
        }
        require(posted.keys.all { inRange(it) } && skipped.keys.all { inRange(it) } && overrides.keys.all { inRange(it) }) {
            "month outside the series"
        }
        require(overrides.keys.none { it in posted.keys || it in skipped.keys }) { "override on a settled month" }
        require(posted.keys.intersect(skipped.keys).isEmpty()) { "an occurrence cannot be both posted and skipped" }
    }

    private val lastMonth: YearMonth get() = firstMonth.plusMonths((count - 1).toLong())
    private fun inRange(m: YearMonth) = m >= firstMonth && m <= lastMonth

    private fun scheduledAmount(m: YearMonth): Money =
        overrides[m] ?: revisions.entries.filter { it.key <= m }.maxByOrNull { it.key }!!.value

    private fun monthOf(date: LocalDate): YearMonth {
        val m = YearMonth.from(date)
        require(inRange(m)) { "date is outside the series" }
        require(CardCycle.clampDay(dayOfMonth, m) == date) { "date is not an occurrence of this series" }
        return m
    }

    fun occurrences(): List<Occurrence> = (0 until count).map { i ->
        val m = firstMonth.plusMonths(i.toLong())
        val date = CardCycle.clampDay(dayOfMonth, m)
        when {
            m in posted -> Occurrence(date, posted.getValue(m), OccurrenceState.POSTED)
            m in skipped -> Occurrence(date, skipped.getValue(m), OccurrenceState.SKIPPED)
            else -> Occurrence(date, scheduledAmount(m), OccurrenceState.SCHEDULED)
        }
    }

    /** Record an occurrence as posted at the amount it carries now. Posting twice is refused. */
    fun post(date: LocalDate): RecurringSeries {
        val m = monthOf(date)
        require(m !in posted && m !in skipped.keys) { "occurrence already settled" }
        return copy(posted = posted + (m to scheduledAmount(m)), overrides = overrides - m)
    }

    fun skip(date: LocalDate): RecurringSeries {
        val m = monthOf(date)
        require(m !in posted && m !in skipped.keys) { "occurrence already settled" }
        return copy(skipped = skipped + (m to scheduledAmount(m)), overrides = overrides - m)
    }

    /** Occurrences that count as paid progress: posted ones, plus skipped ones for instalments and loans. */
    fun paidProgress(): Int = posted.size + if (kind.skipCountsAsPaid) skipped.size else 0

    /**
     * Change the amount. [from] is the occurrence the user is editing.
     * Posted and skipped occurrences are never touched and are not edit targets.
     */
    fun edit(scope: EditScope, from: LocalDate, newAmount: Money): RecurringSeries {
        require(newAmount.minor > 0) { "amount must be positive" }
        require(newAmount.currency == revisions.getValue(firstMonth).currency) { "currency mismatch" }
        val m = monthOf(from)
        return when (scope) {
            EditScope.THIS_OCCURRENCE -> {
                require(m !in posted && m !in skipped.keys) { "occurrence already settled" }
                copy(overrides = overrides + (m to newAmount))
            }
            EditScope.THIS_AND_FUTURE -> {
                require(m !in posted && m !in skipped.keys) { "a settled occurrence never changes" }
                copy(
                    revisions = revisions.filterKeys { it < m } + (m to newAmount),
                    overrides = overrides.filterKeys { it < m },
                )
            }
            EditScope.WHOLE_SERIES -> {
                val firstOpen = (0 until count).map { firstMonth.plusMonths(it.toLong()) }
                    .firstOrNull { it !in posted && it !in skipped.keys }
                    ?: return this // every occurrence is settled: nothing left to change
                copy(
                    revisions = revisions.filterKeys { it < firstOpen } + (firstOpen to newAmount),
                    overrides = overrides.filterKeys { it < firstOpen },
                )
            }
        }
    }

    companion object {
        /** A new series with no history. This is the only way app code starts one. */
        fun create(kind: SeriesKind, dayOfMonth: Int, firstMonth: YearMonth, count: Int, amount: Money) =
            RecurringSeries(kind, dayOfMonth, firstMonth, count, mapOf(firstMonth to amount))

        /**
         * Data-layer rehydration of a saved series. Every value is validated (positive, EGP, in range),
         * but posted and skipped amounts are recorded history: binding them to the ledger events they
         * came from is the persistence layer's job (carried criterion), as with the ledger's own restore.
         */
        internal fun restore(
            kind: SeriesKind, dayOfMonth: Int, firstMonth: YearMonth, count: Int,
            revisions: Map<YearMonth, Money>, overrides: Map<YearMonth, Money>,
            posted: Map<YearMonth, Money>, skipped: Map<YearMonth, Money>,
        ) = RecurringSeries(kind, dayOfMonth, firstMonth, count, revisions, overrides, posted, skipped)
    }
}
