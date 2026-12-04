package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.AddCategory
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/** Why an account was not created, as something the screen can say in either language. */
enum class AddAccountError {
    NAME_BLANK,
    AMOUNT_INVALID,
    LIMIT_INVALID,
    DAYS_INVALID,
    REFUSED,
}

sealed interface AddAccountOutcome {
    data class Created(val account: Account) : AddAccountOutcome
    data class Refused(val error: AddAccountError) : AddAccountOutcome
}

/**
 * F-001 create an account, the screen's side of it.
 *
 * An opening balance is a real event (P-02), so it posts against an opening-balance category: the
 * one the app already has is reused, and one is created only when none exists. A blank opening
 * balance means zero, which posts nothing. A card or pay-later account carries its cycle days and,
 * for a card, its limit; the two cycle days are set together or not at all (P-13).
 */
object AddAccountFlow {

    fun parseAmount(text: String): Money? {
        val cleaned = text.trim().replace(",", "").replace("\u00A0", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        return try {
            Money.ofMajor(cleaned, Currency.EGP)
        } catch (e: NumberFormatException) {
            null
        } catch (e: ArithmeticException) {
            null
        }
    }

    fun submit(
        repo: LedgerRepository,
        name: String,
        kind: AccountKind,
        openingBalanceText: String,
        creditLimitText: String,
        statementDayText: String,
        dueDayText: String,
        today: LocalDate,
        createdAt: Instant,
        openingCategoryName: String = "Opening balance",
    ): AddAccountOutcome {
        if (name.isBlank()) return AddAccountOutcome.Refused(AddAccountError.NAME_BLANK)
        val opening = if (openingBalanceText.isBlank()) {
            Money.zero(Currency.EGP)
        } else {
            parseAmount(openingBalanceText) ?: return AddAccountOutcome.Refused(AddAccountError.AMOUNT_INVALID)
        }
        val isCard = kind == AccountKind.CARD || kind == AccountKind.PAYLATER
        val limit = if (isCard && creditLimitText.isNotBlank()) {
            parseAmount(creditLimitText) ?: return AddAccountOutcome.Refused(AddAccountError.LIMIT_INVALID)
        } else {
            null
        }
        var statementDay: Int? = null
        var dueDay: Int? = null
        if (isCard) {
            val statementText = statementDayText.trim()
            val dueText = dueDayText.trim()
            if (statementText.isEmpty() != dueText.isEmpty()) {
                return AddAccountOutcome.Refused(AddAccountError.DAYS_INVALID)
            }
            if (statementText.isNotEmpty()) {
                statementDay = statementText.toIntOrNull()
                dueDay = dueText.toIntOrNull()
                if (statementDay == null || dueDay == null ||
                    statementDay !in 1..31 || dueDay !in 1..31
                ) {
                    return AddAccountOutcome.Refused(AddAccountError.DAYS_INVALID)
                }
            }
        }
        return try {
            AddAccountOutcome.Created(
                AddAccount(repo)(
                    name = name.trim(),
                    kind = kind,
                    openingBalance = opening,
                    openingCategoryId = openingCategory(repo, openingCategoryName),
                    date = today,
                    createdAt = createdAt,
                    creditLimit = limit,
                    statementDay = statementDay,
                    dueDay = dueDay,
                ),
            )
        } catch (e: IllegalArgumentException) {
            AddAccountOutcome.Refused(AddAccountError.REFUSED)
        } catch (e: ArithmeticException) {
            AddAccountOutcome.Refused(AddAccountError.REFUSED)
        }
    }

    /**
     * The opening-balance category to post against: the existing one, or a new one named in the
     * user's language. A category name is shown on every posting that uses it, so it cannot be
     * an English literal inside an Arabic ledger.
     */
    private fun openingCategory(repo: LedgerRepository, name: String): String {
        val existing = repo.load().categories.values.firstOrNull { it.kind == CategoryKind.OPENING_BALANCE }
        if (existing != null) return existing.id
        return AddCategory(repo)(name.trim().ifBlank { "Opening balance" }, CategoryKind.OPENING_BALANCE).id
    }
}
