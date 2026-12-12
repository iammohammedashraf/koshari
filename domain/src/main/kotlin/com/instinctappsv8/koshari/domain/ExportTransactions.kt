package com.instinctappsv8.koshari.domain

import java.time.LocalDate

/**
 * F-108 (D-079): the ledger's transactions for a date range, as the version-1 CSV text.
 *
 * The use case loads the ledger and returns the text or the reason there is none. It writes no file
 * and touches no ledger state, so where the file goes and what asks for it stay outside this: the
 * export is a read of the ledger, not a change to it.
 *
 * A range whose end is before its start is a programming error rather than an empty file, and fails
 * here instead of producing a file that looks like an empty range.
 */
class ExportTransactions(private val repo: LedgerRepository) {
    operator fun invoke(from: LocalDate, to: LocalDate): TransactionExport =
        TransactionCsv.render(repo.load(), from, to)
}
