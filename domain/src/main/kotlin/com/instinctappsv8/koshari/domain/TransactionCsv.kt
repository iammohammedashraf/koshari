package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * D-079's version-1 header, in the ruling's order and with no localisation.
 *
 * The header row is part of the contract rather than decoration: a range with no events produces a
 * file of this row alone, so the header is what identifies the version of a file that carries no
 * data row to say so.
 */
const val TRANSACTION_CSV_HEADER: String =
    "event_id,leg_id,group_id,effective_date,created_at,kind,source,account_id,account," +
        "category_id,root_category_id,parent_category_folder,main_category,subcategory," +
        "amount_minor,currency,note,reverses_event_id,excluded_from_totals,contract_version"

/** What one export produced: the file's text, or the reason it produced nothing. */
sealed interface TransactionExport {
    /** The file's text, and how many rows it holds not counting the header. */
    data class Written(val text: String, val rowCount: Int) : TransactionExport

    /**
     * D-079: a category leg whose root identity cannot be resolved fails the export. No file is
     * written, and the identity is never invented and never silently left out.
     */
    data class RootUnresolved(val categoryId: String) : TransactionExport
}

/**
 * F-108, the version-1 transaction export (D-079).
 *
 * One row per ledger leg, not per event: a transfer is two rows and a split is one per leg, because
 * an event may carry several accounts and several categories and a row cannot. The file is the
 * ledger and only the ledger: no balances, no limits, no statement figures, no plan rows and no
 * totals row, since a totals row would be a computed figure in a file of stored ones.
 *
 * This is a pure function of the ledger and a date range. It writes no file, reads nothing and
 * touches no ledger rule: the caller decides where the text goes, and that decision is not made
 * here.
 *
 * Rows are ordered by effective date, then by the moment they were created, then by event id, and a
 * leg keeps its event's own order within the event. D-079 fixes what a row holds and not the order
 * of the rows, so the order is this writer's and is stated rather than left to chance.
 */
object TransactionCsv {

    private const val CRLF = "\r\n"

    /** UTF-8 with a byte-order mark, so a spreadsheet opens Arabic notes and names correctly. */
    private const val BOM = "\uFEFF"

    private const val VERSION = "1"
    private const val PATH_SEPARATOR = " > "

    fun render(ledger: Ledger, from: LocalDate, to: LocalDate): TransactionExport {
        require(!from.isAfter(to)) { "the export range starts after it ends: $from..$to" }
        val rows = StringBuilder()
        var count = 0
        val inRange = ledger.events
            .filter { it.effectiveDate in from..to }
            .sortedWith(
                compareBy<LedgerEvent> { it.effectiveDate }
                    .thenBy { it.createdAt }
                    .thenBy { it.id },
            )
        for (event in inRange) {
            for (leg in event.legs) {
                val cells = row(ledger, event, leg) ?: return TransactionExport.RootUnresolved(leg.categoryId!!)
                rows.append(cells.joinToString(",")).append(CRLF)
                count++
            }
        }
        return TransactionExport.Written(BOM + TRANSACTION_CSV_HEADER + CRLF + rows, count)
    }

    /** The row's cells in the header's order, or null when the leg's root cannot be resolved. */
    private fun row(ledger: Ledger, event: LedgerEvent, leg: LedgerLeg): List<String>? {
        val account = leg.accountId?.let { ledger.accounts[it] }
        val categoryId = leg.categoryId
        val levels = if (categoryId != null) levelsOf(ledger, categoryId) ?: return null else emptyList()
        return listOf(
            event.id,
            leg.id,
            event.groupId,
            event.effectiveDate.toString(),
            DateTimeFormatter.ISO_INSTANT.format(event.createdAt),
            event.kind.name,
            event.source.name,
            leg.accountId.orEmpty(),
            account?.name.orEmpty(),
            categoryId.orEmpty(),
            // The root of the tree this category sits in, which is what a reader groups by when two
            // roots share a name.
            levels.firstOrNull()?.id.orEmpty(),
            // Three levels in three columns, and a deeper branch as a path in the third.
            cell(levels.getOrNull(0)?.name.orEmpty()),
            cell(levels.getOrNull(1)?.name.orEmpty()),
            cell(levels.drop(2).joinToString(PATH_SEPARATOR) { escapePathComponent(it.name) }),
            leg.amount.minor.toString(),
            leg.amount.currency.code,
            cell(event.note.orEmpty()),
            event.reversesEventId.orEmpty(),
            // D-047: an excluded account's legs are in the file and marked. A category leg is never
            // excluded, because its spending stays in its category.
            if (account != null && account.excluded) "TRUE" else "FALSE",
            VERSION,
        )
    }

    /**
     * The category and its ancestors, root first, or null when the chain does not reach a root the
     * ledger holds. A chain that loops is the same failure: it reaches no root.
     */
    private fun levelsOf(ledger: Ledger, categoryId: String): List<Category>? {
        val chain = ArrayList<Category>()
        val seen = HashSet<String>()
        var current = ledger.categories[categoryId] ?: return null
        while (true) {
            if (!seen.add(current.id)) return null
            chain.add(current)
            val parentId = current.parentId ?: break
            current = ledger.categories[parentId] ?: return null
        }
        return chain.asReversed()
    }

    /**
     * D-079's escaping for a component written into `subcategory`: a literal backslash first, then
     * a literal `>`, so a reader splitting on an unescaped " > " recovers the levels exactly.
     */
    private fun escapePathComponent(name: String): String =
        name.replace("\\", "\\\\").replace(">", "\\>")

    /** RFC 4180: quote a cell that carries a comma, a quote or a line break, and double its quotes. */
    private fun cell(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
}
