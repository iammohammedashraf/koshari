package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.domain.SettleCard
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/** Why a settle attempt was refused, as something the screen can say in either language. */
enum class SettleError {
    AMOUNT_BLANK,
    AMOUNT_INVALID,
    AMOUNT_NOT_POSITIVE,
    NO_FUNDING_ACCOUNT,
    FUNDING_UNAVAILABLE,
    CARD_UNAVAILABLE,
    ENTRY_REFUSED,
}

/** The result of one settle attempt: the posted transfer, or the reason nothing was posted. */
sealed interface SettleOutcome {
    data class Posted(val amount: Money, val events: List<LedgerEvent>) : SettleOutcome
    data class Refused(val error: SettleError) : SettleOutcome
}

/**
 * F-070 settle card, the screen's side of it (P-04): a card payment is a TRANSFER from one of
 * the user's own accounts to the card, never an expense and never a change to net worth. The
 * posting itself is [SettleCard]'s job; this holds the two things a screen has to get right and
 * a test can pin down without pixels: which accounts may pay a card, and what a typed amount
 * means.
 *
 * The amount is the user's figure. The screen offers the statement's remaining due as a starting
 * value because that is a sum the app already shows, and paying more than it is allowed: the
 * extra lands as a credit on the card (P-04), which is a real thing a card can hold.
 */
object SettleFlow {

    /** Accounts that can pay a card: everything that is not itself a liability, unarchived. */
    fun fundingAccounts(ledger: Ledger): List<Account> =
        ledger.accounts.values
            .filter { !it.isLiability && !it.archived }
            .sortedBy { it.name }

    /**
     * The typed amount as EGP, or null when it is not a number. Grouping commas and spaces are
     * allowed because the field is pre-filled with [Money.format]'s grouped form.
     */
    fun parseAmount(text: String): Money? {
        val cleaned = text.trim()
            .replace(",", "")
            .replace("\u00A0", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return null
        return try {
            Money.ofMajor(cleaned, Currency.EGP)
        } catch (e: NumberFormatException) {
            null
        } catch (e: ArithmeticException) {
            null
        }
    }

    /**
     * Posts the payment and reports what happened. A refusal posts nothing: [SettleCard] saves
     * only after the transfer is accepted, so a refused attempt leaves the ledger untouched.
     *
     * Every refusal names its own cause. The account checks below cover what can change between
     * the panel opening and the user confirming; [SettleError.ENTRY_REFUSED] is what is left when
     * the store itself refuses the write (its integrity check, or a concurrent writer), and it says
     * so rather than pretending to know which.
     */
    fun submit(
        repo: LedgerRepository,
        cardAccountId: String,
        fromAccountId: String?,
        amountText: String,
        date: LocalDate,
        createdAt: Instant,
    ): SettleOutcome {
        if (amountText.isBlank()) return SettleOutcome.Refused(SettleError.AMOUNT_BLANK)
        val amount = parseAmount(amountText) ?: return SettleOutcome.Refused(SettleError.AMOUNT_INVALID)
        if (amount.minor <= 0) return SettleOutcome.Refused(SettleError.AMOUNT_NOT_POSITIVE)
        val from = fromAccountId ?: return SettleOutcome.Refused(SettleError.NO_FUNDING_ACCOUNT)
        // The panel's account list is read when it opens, so an account can be archived or gone by
        // the time the user confirms. Each of those is named rather than folded into one failure.
        val accounts = repo.readStored().accounts
        if (accounts[cardAccountId]?.archived != false) {
            return SettleOutcome.Refused(SettleError.CARD_UNAVAILABLE)
        }
        val funding = accounts[from] ?: return SettleOutcome.Refused(SettleError.FUNDING_UNAVAILABLE)
        if (funding.archived || funding.isLiability) {
            return SettleOutcome.Refused(SettleError.FUNDING_UNAVAILABLE)
        }
        return try {
            SettleOutcome.Posted(amount, SettleCard(repo)(cardAccountId, from, amount, date, createdAt))
        } catch (e: IllegalArgumentException) {
            SettleOutcome.Refused(SettleError.ENTRY_REFUSED)
        } catch (e: ArithmeticException) {
            SettleOutcome.Refused(SettleError.ENTRY_REFUSED)
        }
    }
}
