package com.instinctappsv8.koshari.ui

import android.database.sqlite.SQLiteConstraintException
import com.instinctappsv8.koshari.domain.AddAccount
import com.instinctappsv8.koshari.domain.DraftAlreadySavedException
import com.instinctappsv8.koshari.domain.LedgerRepository
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.data.LedgerIntegrityException
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.newId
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

    /**
     * This draft already wrote its account and has been edited since. Nothing was written, so the
     * form stays open instead of closing on values the ledger does not hold.
     */
    ALREADY_SAVED,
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
 * balance means zero, which posts nothing and creates no category. A card or pay-later account
 * carries its cycle days, set together or not at all (P-13); only a card carries a limit (F-003).
 */
object AddAccountFlow {

    /**
     * The amount the user typed, or null when it is not one.
     *
     * Nothing is stripped before it is read: the whole input is checked against the accepted
     * syntax first, and only then are the separators taken out to form the canonical number. So
     * "1,2,3" is not the number 123, and a mistyped amount can never be saved as a different one.
     * Accepted: 10000, 10,000, 10,000.00, 10 000.00 (space or non-breaking space), -1,250.50, and
     * the same forms typed in Arabic-Indic digits (Director Entry 013, Entry 015).
     */
    fun parseAmount(text: String): Money? {
        val canonical = canonicalAmount(text) ?: return null
        return try {
            Money.ofMajor(canonical, Currency.EGP)
        } catch (e: NumberFormatException) {
            null
        } catch (e: ArithmeticException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /**
     * The canonical numeric form of a typed amount, or null when its syntax is not one we accept.
     *
     * Both digit sets and the Arabic separators normalise to Western digits first, so one rule
     * covers both keyboards; the grouping rule is then applied to the whole integer part before
     * any separator is removed. Groups are exactly three digits after a first group of one to
     * three, and the fraction, when present, is digits only.
     */
    private fun canonicalAmount(text: String): String? {
        val normalised = toWesternDigits(text.trim()).replace('\u00A0', ' ')
        if (normalised.isEmpty()) return null
        val negative = normalised.startsWith('-') || normalised.startsWith('\u2212')
        val unsigned = if (negative) normalised.drop(1) else normalised
        val parts = unsigned.split('.')
        if (parts.size > 2) return null
        val integer = parts[0]
        val fraction = parts.getOrNull(1)
        val digits = when {
            GROUPED.matches(integer) -> integer.replace(",", "").replace(" ", "")
            PLAIN_DIGITS.matches(integer) -> integer
            else -> return null
        }
        if (fraction != null && !PLAIN_DIGITS.matches(fraction)) return null
        return (if (negative) "-" else "") + digits + (fraction?.let { ".$it" } ?: "")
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
        /**
         * F-005: the number a mobile wallet is registered to. A plain text field, so it is kept as
         * typed; blank means the account has none.
         */
        phoneNumberText: String = "",
        openingCategoryName: String = "Opening balance",
        /** The submission's identity, so a resubmitted draft cannot write a second account. */
        accountId: String = newId(),
    ): AddAccountOutcome {
        if (name.isBlank()) return AddAccountOutcome.Refused(AddAccountError.NAME_BLANK)
        val opening = if (openingBalanceText.isBlank()) {
            Money.zero(Currency.EGP)
        } else {
            parseAmount(openingBalanceText) ?: return AddAccountOutcome.Refused(AddAccountError.AMOUNT_INVALID)
        }
        // P-13 cycle days belong to card and pay-later accounts; a limit belongs to a card (F-003).
        val carriesCycle = kind == AccountKind.CARD || kind == AccountKind.PAYLATER
        val takesLimit = kind == AccountKind.CARD
        val limit = if (takesLimit && creditLimitText.isNotBlank()) {
            parseAmount(creditLimitText) ?: return AddAccountOutcome.Refused(AddAccountError.LIMIT_INVALID)
        } else {
            null
        }
        var statementDay: Int? = null
        var dueDay: Int? = null
        if (carriesCycle) {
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
        // F-005: a phone number belongs to a mobile wallet. The screen offers the field for that kind
        // only, and it is not carried on any other, the same way a limit belongs to a card.
        val phoneNumber = if (kind == AccountKind.WALLET) phoneNumberText.trim().ifBlank { null } else null
        // Every validation is done above, so the only thing left that can touch the store is the
        // account itself. A zero opening balance posts nothing, so it needs no category and no read
        // of the ledger at all; a refused submission writes nothing.
        fun create(category: OpeningCategory?): AddAccountOutcome = AddAccountOutcome.Created(
            AddAccount(repo)(
                name = name.trim(),
                kind = kind,
                openingBalance = opening,
                openingCategoryId = category?.id ?: "",
                date = today,
                createdAt = createdAt,
                creditLimit = limit,
                statementDay = statementDay,
                dueDay = dueDay,
                phoneNumber = phoneNumber,
                newOpeningCategory = category?.toCreate,
                accountId = accountId,
            ),
        )
        return try {
            create(if (opening.isZero()) null else openingCategory(repo, openingCategoryName))
        } catch (e: SQLiteConstraintException) {
            // D-028: another first submission established the system category between our read and
            // our write, and the database refused the second row. Nothing was written - the whole
            // transaction rolled back - so re-read the canonical row and post against it. The user
            // never sees a duplicate-category failure, and the invariant stays the database's.
            val canonical = repo.readStored().categories.values
                .filter { it.kind == CategoryKind.OPENING_BALANCE }
                .minByOrNull { it.id }
            if (canonical == null) {
                AddAccountOutcome.Refused(AddAccountError.REFUSED)
            } else {
                // The retry is a write of its own, and it can be refused for its own reasons: the
                // store raises IllegalArgumentException for an argument it will not take, and the
                // race this catch exists for can repeat. Raised inside this catch, either of them
                // escaped the caller's handler entirely and reached the screen's coroutine with
                // nothing to catch it, so they are refusals here like any other write that did not
                // happen (issue 121, item 33).
                try {
                    create(OpeningCategory(canonical.id, null))
                } catch (e: IllegalArgumentException) {
                    AddAccountOutcome.Refused(AddAccountError.REFUSED)
                } catch (e: SQLiteConstraintException) {
                    AddAccountOutcome.Refused(AddAccountError.REFUSED)
                }
            }
        } catch (e: DraftAlreadySavedException) {
            AddAccountOutcome.Refused(AddAccountError.ALREADY_SAVED)
        } catch (e: IllegalArgumentException) {
            AddAccountOutcome.Refused(AddAccountError.REFUSED)
        } catch (e: ArithmeticException) {
            AddAccountOutcome.Refused(AddAccountError.REFUSED)
        } catch (e: LedgerIntegrityException) {
            // The ledger failed its own integrity check, so nothing was written. Say that in the
            // user's language instead of letting the screen crash.
            AddAccountOutcome.Refused(AddAccountError.REFUSED)
        }
    }

    /** The opening-balance category to post against: the ledger's own, or a new one to create. */
    private class OpeningCategory(val id: String, val toCreate: Category?)

    /**
     * The category the opening balance posts against. The ledger's own is reused when it has one;
     * otherwise the row is built here and committed by [AddAccount] in the same transaction as the
     * account and its posting, so a rejected write cannot leave an orphan category behind. A
     * category name is shown on every posting that uses it, so it is the user's language, not an
     * English literal inside an Arabic ledger. Called only when an opening balance will post.
     */
    private fun openingCategory(repo: LedgerRepository, name: String): OpeningCategory {
        // Deterministic when a ledger already holds more than one: the lowest id wins, so every
        // later submission reuses the same row instead of drifting between them.
        val existing = repo.readStored().categories.values
            .filter { it.kind == CategoryKind.OPENING_BALANCE }
            .minByOrNull { it.id }
        if (existing != null) return OpeningCategory(existing.id, null)
        val category = Category(
            id = newId(),
            name = name.trim().ifBlank { "Opening balance" },
            kind = CategoryKind.OPENING_BALANCE,
            // What AddCategory wrote before this change, kept so the stored row does not move.
            countsAsSpending = true,
        )
        return OpeningCategory(category.id, category)
    }
}

/** Groups of exactly three digits after a first group of one to three, comma or space separated. */
private val GROUPED = Regex("^\\d{1,3}(?:([, ])\\d{3})(?:\\1\\d{3})*$")

/** Digits only, no separators. */
private val PLAIN_DIGITS = Regex("^\\d+$")
