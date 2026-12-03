package com.instinctappsv8.koshari.domain

import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.localDate
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.ExpectedIncome
import com.instinctappsv8.koshari.plans.confirmExpectedIncome
import com.instinctappsv8.koshari.plans.registerExpectedIncome
import com.instinctappsv8.koshari.plans.unconfirmExpectedIncome
import java.time.Clock
import java.time.LocalDate

/**
 * Expected-income use cases (P-16/P-17). Each loads the ledger and the stored
 * row from the repository (never a caller-held copy), applies the core-plans
 * operation so every guard and the snapshot check apply, and commits events,
 * row, version and owner binding in ONE transaction. The clock is injected:
 * "today" is the Cairo calendar date of [Clock.instant()].
 */
private val Ledger.expectedWatermark: Int get() = events.size - 1

class RegisterExpectedIncome(private val repo: LedgerRepository) {
    operator fun invoke(row: ExpectedIncome): ExpectedIncome {
        val ledger = repo.load()
        val registered = ledger.registerExpectedIncome(row)
        repo.saveExpectedIncome(ledger, registered)
        return registered
    }
}

class ConfirmExpectedIncome(private val repo: LedgerRepository, private val clock: Clock) {
    operator fun invoke(
        expectedIncomeId: String,
        accountId: String,
        categoryId: String,
        receivedAmount: Money,
        receivedDate: LocalDate,
    ): ExpectedIncome {
        val now = clock.instant()
        // T2: income cannot be received in the future. Checked before anything
        // is loaded or posted, so a rejection leaves zero new events.
        require(receivedDate <= localDate(now)) {
            "received date $receivedDate is after today ${localDate(now)}"
        }
        val ledger = repo.load()
        val row = repo.loadExpectedIncomes().firstOrNull { it.id == expectedIncomeId }
            ?: throw IllegalArgumentException("unknown expected income $expectedIncomeId")
        val watermark = ledger.expectedWatermark
        val (_, updated) = ledger.confirmExpectedIncome(row, accountId, categoryId, receivedAmount, receivedDate, now)
        repo.savePostingWithExpectedIncome(ledger, watermark, updated)
        return updated
    }
}

class UnconfirmExpectedIncome(private val repo: LedgerRepository, private val clock: Clock) {
    operator fun invoke(expectedIncomeId: String, note: String? = null): ExpectedIncome {
        val now = clock.instant()
        val ledger = repo.load()
        val row = repo.loadExpectedIncomes().firstOrNull { it.id == expectedIncomeId }
            ?: throw IllegalArgumentException("unknown expected income $expectedIncomeId")
        val watermark = ledger.expectedWatermark
        val (_, updated) = ledger.unconfirmExpectedIncome(row, localDate(now), now, note)
        repo.savePostingWithExpectedIncome(ledger, watermark, updated)
        return updated
    }
}
