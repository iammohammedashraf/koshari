package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-102's screen value. What the pie, the totals and the trend say is decided here, so the screen
 * itself only draws; these tests are the ones that would catch a wrong month, a missing category
 * name, a share that does not add up, or a drill-down that reads the wrong category.
 */
class InsightsViewTest {
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, food, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 6, 1), t())
        return l
    }

    private fun fixture(): Ledger = ledger().apply {
        postExpense(cash.id, food.id, egp("300.00"), LocalDate.of(2026, 11, 10), t())
        postExpense(cash.id, fuel.id, egp("100.00"), LocalDate.of(2026, 11, 12), t())
        postExpense(bank.id, food.id, egp("50.00"), LocalDate.of(2026, 12, 2), t())
        postIncome(bank.id, salary.id, egp("5000.00"), LocalDate.of(2026, 12, 1), t())
    }

    @Test fun `a month names its categories with their amounts and shares`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 11), YearMonth.of(2026, 12))
        assertEquals(egp("400.00"), view.spending)
        assertEquals(egp("0.00"), view.income)
        assertEquals(listOf(food.id, fuel.id), view.slices.map { it.categoryId })
        assertEquals(listOf("Food", "Fuel"), view.slices.map { it.name })
        assertEquals(listOf(75, 25), view.slices.map { it.sharePercent })
        assertEquals(100, view.slices.sumOf { it.sharePercent ?: 0 })
        assertFalse(view.isEmpty)
    }

    @Test fun `income is shown beside spending and a month with nothing recorded says so`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12))
        assertEquals(egp("50.00"), view.spending)
        assertEquals(egp("5000.00"), view.income)
        val empty = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 9), YearMonth.of(2026, 12))
        assertTrue(empty.isEmpty)
        assertEquals(egp("0.00"), empty.spending)
    }

    @Test fun `the trend is six months ending at the month on screen and the bars are relative`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12))
        assertEquals(InsightsViewBuilder.TREND_MONTHS, view.trend.size)
        assertEquals(YearMonth.of(2026, 7), view.trend.first().month)
        assertEquals(YearMonth.of(2026, 12), view.trend.last().month)
        assertEquals(1f, view.trend.single { it.month == YearMonth.of(2026, 11) }.bar, 0.0001f)
        assertEquals(0f, view.trend.single { it.month == YearMonth.of(2026, 9) }.bar, 0.0001f)
    }

    @Test fun `the screen may not walk into a month that has not happened`() {
        val today = YearMonth.of(2026, 12)
        assertFalse(InsightsViewBuilder.build(fixture(), today, today).canGoForward)
        assertTrue(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 11), today).canGoForward)
    }

    @Test fun `drilling into a category gives that category's own months`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12), food.id)
        val drill = view.drillDown!!
        assertEquals(food.id, drill.categoryId)
        assertEquals("Food", drill.name)
        assertEquals(egp("300.00"), drill.months.single { it.month == YearMonth.of(2026, 11) }.spending)
        assertEquals(egp("50.00"), drill.months.single { it.month == YearMonth.of(2026, 12) }.spending)
        assertEquals(egp("0.00"), drill.months.single { it.month == YearMonth.of(2026, 10) }.spending)
        assertEquals(1f, drill.months.single { it.month == YearMonth.of(2026, 11) }.bar, 0.0001f)
        assertNull(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12), "cat-missing").drillDown)
        assertNull(InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 12), YearMonth.of(2026, 12)).drillDown)
    }

    @Test fun `the month label follows the language and the digit setting`() {
        assertEquals("December 2026", monthLabel(YearMonth.of(2026, 12), Locale.ENGLISH, arabicDigits = false))
        assertEquals("December ٢٠٢٦", monthLabel(YearMonth.of(2026, 12), Locale.ENGLISH, arabicDigits = true))
        val arabic = monthLabel(YearMonth.of(2026, 12), Locale("ar"), arabicDigits = true)
        assertTrue(arabic.contains("٢٠٢٦"))
        assertEquals("ديسمبر 2026", monthLabel(YearMonth.of(2026, 12), Locale("ar"), arabicDigits = false))
    }

    // ---- F-103: the year view over the same engine ----

    @Test fun `a year counts twelve months and totals every category in it`() {
        val view = InsightsViewBuilder.buildYear(fixture(), 2026, YearMonth.of(2026, 12))
        assertEquals(2026, view.year)
        assertEquals(egp("450.00"), view.spending)
        assertEquals(egp("5000.00"), view.income)
        assertEquals(12, view.monthsCounted)
        assertEquals(listOf(food.id, fuel.id), view.slices.map { it.categoryId })
        assertEquals(listOf(egp("350.00"), egp("100.00")), view.slices.map { it.amount })
        assertEquals(listOf(78, 22), view.slices.map { it.sharePercent })
        // 450 over twelve months. The median of ten empty months, 50 and 400 is 0: with an even
        // count it is the mean of the two middle months, and both of those are empty.
        assertEquals(egp("37.50"), view.averageMonth)
        assertEquals(egp("0.00"), view.medianMonth)
        assertEquals(91, view.savingsRatePercent)
        assertFalse(view.isEmpty)
        assertFalse(view.canGoForward)
    }

    @Test fun `a year still in progress counts only the months that have happened`() {
        val view = InsightsViewBuilder.buildYear(fixture(), 2026, YearMonth.of(2026, 11))
        assertEquals(11, view.monthsCounted)
        // December's 50 has not happened yet in this reading, so it is not in the year either: the
        // total, the average and the bars all cover the same eleven months.
        assertEquals(egp("400.00"), view.spending)
        assertEquals(egp("0.00"), view.income)
        assertEquals(listOf(75, 25), view.slices.map { it.sharePercent })
        // No income in the counted months means no denominator, not a 0% rate.
        assertNull(view.savingsRatePercent)
        assertEquals(egp("36.36"), view.averageMonth)
        assertEquals(YearMonth.of(2026, 1), view.months.first().month)
        assertEquals(YearMonth.of(2026, 11), view.months.last().month)
    }

    /**
     * Issue 121, item 54: an empty month and an empty app are different screens. A month with
     * nothing recorded is a month to come back to; a ledger with no records at all is a screen that
     * should say how to start.
     */
    @Test fun `an empty month in a ledger with records is not an empty app`() {
        val view = InsightsViewBuilder.build(fixture(), YearMonth.of(2026, 9), YearMonth.of(2026, 12))
        assertTrue(view.isEmpty)
        assertTrue("September is empty, but the ledger has records", view.hasAnyRecords)

        val bare = InsightsViewBuilder.build(Ledger(emptyMap(), emptyMap()), YearMonth.of(2026, 9), YearMonth.of(2026, 12))
        assertTrue(bare.isEmpty)
        assertFalse("a ledger with no records at all has nothing to report", bare.hasAnyRecords)
    }

    /**
     * Issue 121, item 56: a month with income and no spending is not an empty month. It has a figure
     * to show, and calling it empty told the user nothing was recorded when money had come in.
     */
    @Test fun `a month with income and no spending is not empty`() {
        val l = ledger().apply {
            postIncome(bank.id, salary.id, egp("5000.00"), LocalDate.of(2026, 12, 1), t())
        }
        val view = InsightsViewBuilder.build(l, YearMonth.of(2026, 12), YearMonth.of(2026, 12))
        assertEquals(egp("5000.00"), view.income)
        assertTrue(view.slices.isEmpty())
        assertFalse(view.isEmpty)
    }

    /**
     * Issue 119, item 31: the rate is a signed number. A year that spent more than came in has a
     * negative saving, and the view must carry it through with its sign rather than falling into the
     * "no income recorded" case, which says something else: that the rate is unknown because there
     * was no denominator.
     */
    @Test fun `a year that spent more than it earned carries a negative savings rate to the view`() {
        val l = ledger().apply {
            postIncome(bank.id, salary.id, egp("1000.00"), LocalDate.of(2026, 12, 1), t())
            postExpense(cash.id, food.id, egp("1500.00"), LocalDate.of(2026, 12, 5), t())
        }
        val view = InsightsViewBuilder.buildYear(l, 2026, YearMonth.of(2026, 12))
        assertEquals(egp("1000.00"), view.income)
        assertEquals(egp("1500.00"), view.spending)
        assertEquals(-50, view.savingsRatePercent)
    }

    @Test fun `a year before this one counts all twelve months and can move forward`() {
        val view = InsightsViewBuilder.buildYear(fixture(), 2025, YearMonth.of(2026, 12))
        assertEquals(12, view.monthsCounted)
        assertEquals(12, view.months.size)
        assertTrue(view.isEmpty)
        assertEquals(egp("0.00"), view.spending)
        assertTrue(view.canGoForward)
    }

    @Test fun `the year's bars are relative to its own most expensive month`() {
        val view = InsightsViewBuilder.buildYear(fixture(), 2026, YearMonth.of(2026, 12))
        assertEquals(12, view.months.size)
        assertEquals(1f, view.months.first { it.month == YearMonth.of(2026, 11) }.bar, 0.0001f)
        assertEquals(0.125f, view.months.first { it.month == YearMonth.of(2026, 12) }.bar, 0.0001f)
        assertEquals(0f, view.months.first { it.month == YearMonth.of(2026, 1) }.bar, 0.0001f)
    }

    @Test fun `the year label follows the digit setting`() {
        assertEquals("2026", yearLabel(2026, arabicDigits = false))
        assertEquals("٢٠٢٦", yearLabel(2026, arabicDigits = true))
    }

    @Test fun `the year's categories are the same rolled-up tree the month draws`() {
        // A folder with a sub: the folder's card is its whole subtree, the sub's is its own, and the
        // roots' shares add up to the year's spending, exactly as the month's summary asserts.
        val folder = Category("cat-folder", "Food and drink", CategoryKind.EXPENSE)
        val cafe = Category("cat-cafe", "Cafe", CategoryKind.EXPENSE, parentId = "cat-folder")
        val l = Ledger(
            listOf(cash, bank).associateBy { it.id },
            listOf(opening, folder, cafe, fuel, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("6000.00"), opening.id, LocalDate.of(2026, 6, 1), t())
        l.postExpense(cash.id, cafe.id, egp("120.00"), LocalDate.of(2026, 11, 10), t())
        l.postExpense(cash.id, folder.id, egp("80.00"), LocalDate.of(2026, 11, 11), t())
        l.postExpense(cash.id, fuel.id, egp("200.00"), LocalDate.of(2026, 12, 2), t())

        val view = InsightsViewBuilder.buildYear(l, 2026, YearMonth.of(2026, 12))
        val folderNode = view.tree.node("cat-folder")!!
        assertEquals("the folder is everything under it", egp("200.00"), folderNode.amount)
        assertEquals("and keeps its own postings apart", egp("80.00"), folderNode.ownAmount)
        assertEquals(egp("120.00"), view.tree.node("cat-cafe")!!.amount)
        val roots = view.tree.nodes.filter { it.parentId == null }
        assertEquals(
            "the roots' shares add up to the year's spending",
            view.spending,
            roots.fold(egp("0.00")) { acc, node -> acc + node.amount },
        )
        // And the postings a card opens to are the same set its count names.
        assertEquals(folderNode.postingCount, view.postings["cat-folder"]!!.size)
        // The pie's sectors are the tree's roots, so a container is one sector of its subtree
        // rather than a sector beside its children's.
        assertEquals("two roots, not three categories", 2, view.pieSlices.size)
        assertEquals(egp("200.00"), view.pieSlices.first { it.categoryId == "cat-folder" }.amount)
        assertEquals(egp("200.00"), view.pieSlices.first { it.categoryId == "cat-fuel" }.amount)
    }

    @Test fun `a year in progress puts the same months in its tree as in its totals`() {
        val l = fixture()
        // A month after the cutoff, so a tree that counted the whole year would be caught.
        l.postExpense(cash.id, fuel.id, egp("70.00"), LocalDate.of(2027, 8, 9), t())
        // June 2027 is today: the year counts January to June, and December 2026 is not in it.
        val view = InsightsViewBuilder.buildYear(l, 2027, YearMonth.of(2027, 6))
        assertEquals(6, view.monthsCounted)
        assertEquals(egp("0.00"), view.tree.spending)
        assertTrue(
            "nothing from a later month is counted",
            view.tree.nodes.all { it.postingCount == 0 },
        )
    }
}
