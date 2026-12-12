package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.SplitPart
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postSplitExpense
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * F-108 / D-079: the version-1 transaction export. The file is the ledger and only the ledger, one
 * row per leg, and every rule the ruling fixes is checked here against a ledger built for it.
 */
class TransactionCsvTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val bank = Account("acc-bank", "Bank", AccountKind.BANK)
    private val excludedCash = Account("acc-excluded", "Old wallet", AccountKind.CASH, excluded = true)
    private val archivedCash = Account("acc-archived", "Closed wallet", AccountKind.CASH, archived = true)

    private val opening = Category("cat-open", "Opening", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val fuel = Category("cat-fuel", "Fuel", CategoryKind.EXPENSE)
    private val salary = Category("cat-salary", "Salary", CategoryKind.INCOME)

    private val t0: Instant = Instant.parse("2026-12-01T10:00:00Z")
    private var tick = 0L
    private fun t(): Instant = t0.plusSeconds(++tick * 60)
    private fun egp(m: String): Money = Money.ofMajor(m, Currency.EGP)

    private fun ledger(
        categories: List<Category> = listOf(opening, food, fuel, salary),
        accounts: List<Account> = listOf(cash, bank, excludedCash, archivedCash),
    ) = Ledger(accounts.associateBy { it.id }, categories.associateBy { it.id })

    private fun written(result: TransactionExport): TransactionExport.Written {
        assertIs<TransactionExport.Written>(result, "expected a file, got $result")
        return result
    }

    /** The file's lines, header included, without the byte-order mark and with CRLF respected. */
    private fun lines(text: String): List<String> {
        assertTrue(text.startsWith("\uFEFF"), "the file opens with a byte-order mark")
        assertTrue(text.endsWith("\r\n"), "every line ends CRLF, the last one included")
        return text.removePrefix("\uFEFF").split("\r\n").dropLast(1)
    }

    private fun header(text: String): List<String> = splitCsv(lines(text).first())

    private fun row(text: String, index: Int): List<String> = splitCsv(lines(text)[index + 1])

    /** RFC 4180, as a reader of the file would implement it. */
    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { out.add(cell.toString()); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        out.add(cell.toString())
        return out
    }

    @Test
    fun `an empty range is the header alone, and the header is the contract`() {
        val result = written(TransactionCsv.render(ledger(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        assertEquals(0, result.rowCount)
        assertEquals(1, lines(result.text).size, "no events, no data rows, and still the header")
        assertEquals(
            listOf(
                "event_id", "leg_id", "group_id", "effective_date", "created_at", "kind", "source",
                "account_id", "account", "category_id", "root_category_id", "parent_category_folder",
                "main_category", "subcategory", "amount_minor", "currency", "note",
                "reverses_event_id", "excluded_from_totals", "contract_version",
            ),
            header(result.text),
            "D-079 fixes the column set and its order, and the header is what identifies the version",
        )
    }

    @Test
    fun `one row per leg, with the signs the ledger holds and the version on every row`() {
        val l = ledger()
        l.postTransfer(cash.id, bank.id, egp("100.00"), LocalDate.of(2026, 12, 2), t())
        l.postSplitExpense(
            accountParts = listOf(SplitPart(cash.id, egp("100.00"))),
            categoryParts = listOf(SplitPart(food.id, egp("60.00")), SplitPart(fuel.id, egp("40.00"))),
            date = LocalDate.of(2026, 12, 3),
            createdAt = t(),
        )

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        // A transfer is two legs and a split is one leg per part, plus the cash leg each time.
        assertEquals(2 + 3, result.rowCount)
        val rows = (0 until result.rowCount).map { row(result.text, it) }
        assertEquals(setOf("1"), rows.map { it[19] }.toSet(), "contract_version is 1 on every row")

        // The transfer's two rows carry opposite signs and each names its own account.
        val transferRows = rows.filter { it[5] == "TRANSFER" }
        assertEquals(2, transferRows.size)
        assertEquals(listOf("-10000", "10000"), transferRows.map { it[14] }.sorted())
        assertEquals(listOf("acc-bank", "acc-cash"), transferRows.map { it[7] }.sorted())
        assertEquals(transferRows[0][2], transferRows[1][2], "one user action, one group")

        // The split's category legs are opposite in sign to the account leg, and are never summed
        // with it.
        val splitRows = rows.filter { it[5] == "EXPENSE" }
        assertEquals(3, splitRows.size)
        val accountLeg = splitRows.first { it[7] == "acc-cash" }
        val categoryLegs = splitRows.filter { it[9].isNotEmpty() }
        assertEquals(2, categoryLegs.size)
        assertEquals("-10000", accountLeg[14])
        assertEquals(10000, categoryLegs.sumOf { it[14].toLong() })
    }

    @Test
    fun `a deep category reads back through the third column`() {
        // A tree four levels deep, with a separator and a backslash inside the level-three name.
        val root = Category("c-root", "Living", CategoryKind.EXPENSE)
        val home = Category("c-home", "Home", CategoryKind.EXPENSE, parentId = root.id)
        val awkward = Category("c-awkward", "A > B\\C", CategoryKind.EXPENSE, parentId = home.id)
        val deep = Category("c-deep", "Groceries", CategoryKind.EXPENSE, parentId = awkward.id)
        val l = ledger(categories = listOf(opening, root, home, awkward, deep, food, fuel, salary))
        l.postExpense(cash.id, deep.id, egp("12.50"), LocalDate.of(2026, 12, 4), t())

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val categoryRow = (0 until result.rowCount).map { row(result.text, it) }.single { it[9] == deep.id }
        assertEquals("c-root", categoryRow[10], "the root identity is the tree's root, not the level name")
        assertEquals("Living", categoryRow[11])
        assertEquals("Home", categoryRow[12])
        assertEquals("A \\> B\\\\C > Groceries", categoryRow[13])

        // What a reader does with it: split on an unescaped separator, then unescape each component.
        assertEquals(listOf("A > B\\C", "Groceries"), readPath(categoryRow[13]))
    }

    @Test
    fun `a shallow category leaves the deeper columns empty`() {
        val l = ledger()
        l.postExpense(cash.id, food.id, egp("10.00"), LocalDate.of(2026, 12, 5), t())

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val categoryRow = (0 until result.rowCount).map { row(result.text, it) }.single { it[9] == food.id }
        assertEquals("cat-food", categoryRow[10], "a top-level category is its own root")
        assertEquals("Food", categoryRow[11])
        assertEquals("", categoryRow[12], "the second level is empty rather than repeated")
        assertEquals("", categoryRow[13])
    }

    @Test
    fun `a reversal is its own row and the event it reverses stays in the file`() {
        val l = ledger()
        val original = l.postExpense(cash.id, food.id, egp("30.00"), LocalDate.of(2026, 12, 6), t())
        val reversal = l.reverse(original.id, LocalDate.of(2026, 12, 7), t())

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val rows = (0 until result.rowCount).map { row(result.text, it) }
        assertTrue(rows.any { it[0] == original.id }, "nothing is overwritten or dropped")
        val reversalRows = rows.filter { it[0] == reversal.id }
        assertEquals(2, reversalRows.size, "the reversal is two legs, like the event it reverses")
        val reversalAccountLeg = reversalRows.single { it[7] == "acc-cash" }
        assertEquals("REVERSAL", reversalAccountLeg[5])
        assertEquals(original.id, reversalAccountLeg[17], "the reversal names the event it reverses")
        assertEquals("3000", reversalAccountLeg[14], "and carries the negated leg amount")
    }

    @Test
    fun `a reversal whose target is outside the range stays in the file`() {
        val l = ledger()
        val original = l.postExpense(cash.id, food.id, egp("30.00"), LocalDate.of(2026, 11, 20), t())
        val reversal = l.reverse(original.id, LocalDate.of(2026, 12, 7), t())

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val rows = (0 until result.rowCount).map { row(result.text, it) }
        assertTrue(rows.none { it[0] == original.id }, "the target is outside the range")
        val reversalAccountLeg = rows.filter { it[0] == reversal.id }.single { it[7] == "acc-cash" }
        assertEquals(original.id, reversalAccountLeg[17], "and is not pulled in or lost")
    }

    @Test
    fun `an excluded account is exported and marked, and an archived one is exported unmarked`() {
        // The ledger refuses a posting to an archived account, so it is posted to first and read back
        // archived, which is how a reload sees it.
        val posted = ledger(
            accounts = listOf(cash, bank, excludedCash, archivedCash.copy(archived = false)),
        )
        posted.postExpense(excludedCash.id, food.id, egp("15.00"), LocalDate.of(2026, 12, 8), t())
        posted.postExpense(archivedCash.id, food.id, egp("25.00"), LocalDate.of(2026, 12, 9), t())
        val l = Ledger.restore(
            accounts = listOf(cash, bank, excludedCash, archivedCash.copy(archived = true)).associateBy { it.id },
            categories = listOf(opening, food, fuel, salary).associateBy { it.id },
            events = posted.events,
            reversedEventIds = emptySet(),
            protectedEventIds = emptySet(),
            snapshotVersions = emptyMap(),
        )

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val rows = (0 until result.rowCount).map { row(result.text, it) }
        val excludedAccountLeg = rows.single { it[7] == excludedCash.id }
        assertEquals("TRUE", excludedAccountLeg[18])
        assertEquals("FALSE", rows.single { it[7] == archivedCash.id }[18], "archival is not exclusion")
        // D-047: the spending stays in its category, so a category leg is never marked.
        assertEquals(setOf("FALSE"), rows.filter { it[9].isNotEmpty() }.map { it[18] }.toSet())
    }

    @Test
    fun `an Arabic note survives the quoting`() {
        val l = ledger()
        l.postIncome(cash.id, salary.id, egp("900.00"), LocalDate.of(2026, 12, 10), t(), note = "راتب, مع \"مكافأة\"")

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val incomeRows = (0 until result.rowCount).map { row(result.text, it) }.filter { it[5] == "INCOME" }
        assertEquals(2, incomeRows.size, "the income is two legs: the account and its category")
        assertEquals(
            listOf("راتب, مع \"مكافأة\""),
            incomeRows.map { it[16] }.distinct(),
            "the note reads back exactly on every row of the event, comma and quotes intact",
        )
    }

    @Test
    fun `a root that cannot be resolved fails the export instead of inventing one`() {
        val orphan = Category("c-orphan", "Orphan", CategoryKind.EXPENSE, parentId = "c-missing")
        val l = ledger(categories = listOf(opening, orphan, food, fuel, salary))
        l.postExpense(cash.id, orphan.id, egp("5.00"), LocalDate.of(2026, 12, 11), t())

        val result = TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))

        assertEquals(TransactionExport.RootUnresolved(orphan.id), result, "no file, and the category is named")
    }

    @Test
    fun `the dates are written the way the contract states them`() {
        val l = ledger()
        val event = l.postExpense(cash.id, food.id, egp("1.00"), LocalDate.of(2026, 12, 12), Instant.parse("2026-12-12T09:41:07Z"))

        val result = written(TransactionCsv.render(l, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))

        val cells = row(result.text, 0)
        assertEquals("2026-12-12", cells[3])
        assertEquals("2026-12-12T09:41:07Z", cells[4])
        assertEquals(event.id, cells[0])
        assertNull(event.note, "an absent note is written empty, never as null")
        assertEquals("", cells[16])
    }

    /** D-079's reading rule for the third column: split on an unescaped separator, then unescape. */
    private fun readPath(cell: String): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < cell.length) {
            val c = cell[i]
            when {
                c == '\\' && i + 1 < cell.length -> {
                    val next = cell[i + 1]
                    // (\\ is one backslash and (\> is one >; no other escape is valid.
                    current.append(next)
                    i++
                }
                c == '>' && current.endsWith(" ") -> {
                    // An unescaped " > " separates components.
                    current.setLength(current.length - 1)
                    parts.add(current.toString())
                    current.clear()
                    if (i + 1 < cell.length && cell[i + 1] == ' ') i++
                }
                else -> current.append(c)
            }
            i++
        }
        parts.add(current.toString())
        return parts
    }
}
