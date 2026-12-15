package com.instinctappsv8.koshari.ledger

import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * F-102: the summary's arithmetic, and the property that makes it safe to draw.
 *
 * A container's card shows its whole subtree, and a sub's card shows its own. Both are read from
 * one pass in which each posting is counted once per category it is reported under, so the roots'
 * shares add up to the period's spending exactly and nothing is counted twice on the way up.
 */
class CategorySummaryTest {

    private val opening = Category("open", "Opening", CategoryKind.OPENING_BALANCE)
    private val folder = Category("folder", "Food", CategoryKind.EXPENSE)
    private val parent = Category("parent", "Eating out", CategoryKind.EXPENSE, parentId = "folder")
    private val sub = Category("sub", "Cafe", CategoryKind.EXPENSE, parentId = "parent")
    private val leaf = Category("leaf", "Groceries", CategoryKind.EXPENSE)
    private val salary = Category("salary", "Salary", CategoryKind.INCOME)
    private val cash = Account("cash", "Cash", AccountKind.CASH)
    private var tick = 0L
    private fun t(): Instant = Instant.parse("2026-12-01T10:00:00Z").plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(): Ledger {
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, folder, parent, sub, leaf, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        return l
    }

    private val december = ReportPeriod.ofMonth(YearMonth.of(2026, 12))

    @Test
    fun `a container's card is its whole subtree and its own postings are kept apart`() {
        val l = ledger()
        l.postExpense(cash.id, sub.id, egp("30.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, parent.id, egp("20.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 4), t())

        val summary = l.categorySummary(december)
        val folderNode = summary.node("folder")!!
        assertEquals(egp("50.00"), folderNode.amount, "the folder is everything under it")
        assertEquals(egp("0.00"), folderNode.ownAmount, "nothing posted to the folder itself")
        assertEquals(2, folderNode.postingCount, "two postings under it, at any depth")

        val parentNode = summary.node("parent")!!
        assertEquals(egp("50.00"), parentNode.amount)
        assertEquals(egp("20.00"), parentNode.ownAmount)
        assertEquals(2, parentNode.postingCount)

        val subNode = summary.node("sub")!!
        assertEquals(egp("30.00"), subNode.amount)
        assertEquals(1, subNode.postingCount)
    }

    @Test
    fun `the roots' shares add up to the period's spending, with nothing counted twice`() {
        val l = ledger()
        l.postExpense(cash.id, sub.id, egp("30.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, parent.id, egp("20.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 4), t())

        val summary = l.categorySummary(december)
        assertEquals(egp("150.00"), summary.spending)
        val roots = summary.nodes.filter { it.parentId == null }
        assertEquals(egp("150.00"), roots.fold(Money.zero(Currency.EGP)) { acc, n -> acc + n.amount })
        assertEquals(1.0, roots.sumOf { it.share }, 1e-9)
        // And a container's share is not its own plus its children's again.
        assertEquals(50.0 / 150.0, summary.node("folder")!!.share, 1e-9)
    }

    @Test
    fun `income is reported beside spending and never inside it`() {
        val l = ledger()
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 4), t())
        l.postIncome(cash.id, salary.id, egp("5000.00"), LocalDate.of(2026, 12, 1), t())

        val summary = l.categorySummary(december)
        assertEquals(egp("100.00"), summary.spending)
        assertEquals(egp("5000.00"), summary.income)
        assertTrue(summary.nodes.none { it.categoryId == "salary" }, "income is not a spending card")
    }

    @Test
    fun `a period with nothing in it reports zero and no division`() {
        val summary = ledger().categorySummary(ReportPeriod.ofMonth(YearMonth.of(2027, 3)))
        assertEquals(egp("0.00"), summary.spending)
        assertTrue(summary.nodes.all { it.share == 0.0 && it.amount.isZero() })
    }

    @Test
    fun `the postings behind a card are the same set the card's figure counts`() {
        val l = ledger()
        l.postExpense(cash.id, sub.id, egp("30.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, parent.id, egp("20.00"), LocalDate.of(2026, 12, 3), t())
        l.postExpense(cash.id, leaf.id, egp("100.00"), LocalDate.of(2026, 12, 4), t())

        val postings = l.summaryPostings(december)
        // A container opens to its whole subtree, which is the set of rows its count named.
        assertEquals(2, postings["folder"]!!.size)
        assertEquals(2, postings["parent"]!!.size)
        assertEquals(1, postings["sub"]!!.size)
        assertEquals(1, postings["leaf"]!!.size)
        // Filed once per category on the way up: no event appears twice under the same card.
        assertEquals(postings["folder"]!!.distinctBy { it.event.id }.size, postings["folder"]!!.size)
        // And the count on the card is the number of rows the card opens to.
        val summary = l.categorySummary(december)
        for (node in summary.nodes) {
            assertEquals(
                node.postingCount,
                postings[node.categoryId]?.size ?: 0,
                "the card for ${node.categoryId} opens to the rows it counted",
            )
        }
    }

    @Test
    fun `a period's postings leave out what fell outside it`() {
        val l = ledger()
        l.postExpense(cash.id, sub.id, egp("30.00"), LocalDate.of(2026, 12, 2), t())
        l.postExpense(cash.id, sub.id, egp("45.00"), LocalDate.of(2026, 11, 29), t())
        assertEquals(1, l.summaryPostings(december)["folder"]!!.size)
    }

    @Test
    fun `a split across two subs is one row under their parent and one under each sub`() {
        val l = ledger()
        // One event, one transaction: 30 to Cafe and 20 to Groceries, out of the same account.
        l.post(
            LedgerEvent(
                id = "split-1",
                effectiveDate = LocalDate.of(2026, 12, 2),
                createdAt = t(),
                kind = EventKind.EXPENSE,
                groupId = "g-split-1",
                legs = listOf(
                    LedgerLeg(id = "l1", accountId = cash.id, amount = egp("-50.00")),
                    LedgerLeg(id = "l2", categoryId = sub.id, amount = egp("30.00")),
                    LedgerLeg(id = "l3", categoryId = parent.id, amount = egp("20.00")),
                ),
            ),
        )

        val postings = l.summaryPostings(december)
        // Under the parent the whole event is one row of 50, not two rows of 30 and 20.
        assertEquals(1, postings["folder"]!!.size)
        assertEquals(egp("50.00"), postings["folder"]!!.first().amount)
        // Under a sub, its own part; under the container, the whole of the event's part there.
        assertEquals(egp("30.00"), postings["sub"]!!.single().amount)
        assertEquals(egp("50.00"), postings["parent"]!!.single().amount)

        // And the count a card shows is the number of rows it opens to, split or not.
        val summary = l.categorySummary(december)
        assertEquals(1, summary.node("folder")!!.postingCount)
        assertEquals(egp("50.00"), summary.node("folder")!!.amount)
        for (node in summary.nodes) {
            assertEquals(
                node.postingCount,
                postings[node.categoryId]?.size ?: 0,
                "the card for ${node.categoryId} opens to the rows it counted",
            )
        }
    }

    @Test
    fun `a split across two sibling subs files one row under each and the whole under the parent`() {
        // Two children of the same parent, not a category and its ancestor: the paths diverge, so
        // an attribution bug confined to one branch cannot hide behind the other.
        val sibling = Category("sibling", "Delivery", CategoryKind.EXPENSE, parentId = "parent")
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, folder, parent, sub, sibling, leaf, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.post(
            LedgerEvent(
                id = "split-2",
                effectiveDate = LocalDate.of(2026, 12, 3),
                createdAt = t(),
                kind = EventKind.EXPENSE,
                groupId = "g-split-2",
                legs = listOf(
                    LedgerLeg(id = "m1", accountId = cash.id, amount = egp("-50.00")),
                    LedgerLeg(id = "m2", categoryId = sub.id, amount = egp("30.00")),
                    LedgerLeg(id = "m3", categoryId = sibling.id, amount = egp("20.00")),
                ),
            ),
        )

        val postings = l.summaryPostings(december)
        assertEquals(1, postings["parent"]!!.size)
        assertEquals(egp("50.00"), postings["parent"]!!.single().amount)
        assertEquals(egp("30.00"), postings["sub"]!!.single().amount)
        assertEquals(egp("20.00"), postings["sibling"]!!.single().amount)
        assertEquals(1, postings["folder"]!!.size)
        assertEquals(egp("50.00"), postings["folder"]!!.single().amount)
    }

    @Test
    fun `a parent that does not count as spending still carries its spending child`() {
        // AddCategory allows an expense parent that is not counted as spending with a spending
        // child. Dropping the parent left the child's spending with no card to open from.
        val group = Category("group", "Household", CategoryKind.EXPENSE, countsAsSpending = false)
        val inside = Category("inside", "Repairs", CategoryKind.EXPENSE, parentId = "group")
        val l = Ledger(
            listOf(cash).associateBy { it.id },
            listOf(opening, group, inside, salary).associateBy { it.id },
        )
        l.postOpeningBalance(cash.id, egp("1000.00"), opening.id, LocalDate.of(2026, 11, 30), t())
        l.postExpense(cash.id, inside.id, egp("30.00"), LocalDate.of(2026, 12, 2), t())

        val summary = l.categorySummary(december)
        val parent = summary.node("group")
        assertTrue(parent != null, "the parent is in the tree so its child has somewhere to hang")
        assertEquals(egp("30.00"), parent!!.amount, "the parent carries its subtree")
        assertEquals(1, parent.postingCount, "the count is the subtree's postings, as on any card")
        assertEquals(egp("30.00"), summary.node("inside")!!.amount)
    }

    @Test
    fun `a row under a category shows what posted to it, not the whole subtree`() {
        // One event: 20 to the parent and 30 to its child. The parent's card counts 50, but the
        // row it draws is the 20 that posted to the parent itself.
        val l = ledger()
        l.post(
            LedgerEvent(
                id = "split-3",
                effectiveDate = LocalDate.of(2026, 12, 4),
                createdAt = t(),
                kind = EventKind.EXPENSE,
                groupId = "g-split-3",
                legs = listOf(
                    LedgerLeg(id = "n1", accountId = cash.id, amount = egp("-50.00")),
                    LedgerLeg(id = "n2", categoryId = parent.id, amount = egp("20.00")),
                    LedgerLeg(id = "n3", categoryId = sub.id, amount = egp("30.00")),
                ),
            ),
        )
        val postings = l.summaryPostings(december)
        val parentRow = postings["parent"]!!.single()
        assertEquals(egp("20.00"), parentRow.ownAmount, "the row is what posted to the parent")
        assertEquals(egp("50.00"), parentRow.amount, "the subtree amount still covers both")
        assertTrue(parentRow.direct, "the parent was posted to directly")
        // The child's own row is its 30, and it is not a direct posting to the parent.
        assertEquals(egp("30.00"), postings["sub"]!!.single().ownAmount)
        assertEquals(egp("50.00"), postings["folder"]!!.single().amount)
        assertTrue(!postings["folder"]!!.single().direct, "nothing posted to the folder itself")
    }
}
