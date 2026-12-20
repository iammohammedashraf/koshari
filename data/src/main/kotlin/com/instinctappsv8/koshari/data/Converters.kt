package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.DebitCard
import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.LedgerLeg
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import java.time.LocalDate

/**
 * Pure entity <-> core-model mapping. No Room or Android types on this path,
 * so every function is unit-tested on the JVM.
 */

fun Account.toEntity(openingEventId: String? = null): AccountEntity = AccountEntity(
    id = id,
    name = name,
    kind = kind.name,
    currency = Currency.EGP.code,
    creditLimitMinor = creditLimit?.minor,
    openingEventId = openingEventId,
    archived = archived,
    statementDay = statementDay,
    dueDay = dueDay,
    phoneNumber = phoneNumber,
    debitCardLabel = debitCard.storedLabel(),
    debitCardLast4 = debitCard.storedLast4(),
    excluded = excluded,
)

fun AccountEntity.toModel(): Account {
    // P-12: a stored non-EGP row must fail loudly, not load as EGP.
    require(currency == Currency.EGP.code) {
        "Koshari 1.0 is EGP only; account $id stores $currency"
    }
    val storedKind = AccountKind.valueOf(kind)
    return Account(
        id = id,
        name = name,
        kind = storedKind,
        // D-077: a credit limit belongs to a card or pay-later account. The boundary refuses one on
        // any other kind (AddAccount), but rows written before that boundary was closed can still
        // carry it, and this read declines to surface it rather than failing. Restore is the one
        // path where a refusal costs someone their ledger, and no validation is worth that.
        //
        // Read-time only, by ruling: the stored row is never rewritten and nothing is migrated, so
        // the data keeps what it has and this decision stays reversible. Silent by design - an
        // account loading without a figure it should never have had is correct, and announcing a
        // repair to a state the person cannot see would only confuse them.
        //
        // Account itself stays permissive about creditLimit on purpose. A constructor check would
        // give a legacy row the power to fail a restore, which is the outcome this strip exists to
        // prevent; the refusal lives at the write boundary, where it belongs.
        creditLimit = creditLimitMinor?.let { Money(it, Currency.EGP) }.takeIf { storedKind == AccountKind.CARD || storedKind == AccountKind.PAYLATER },
        archived = archived,
        statementDay = statementDay,
        dueDay = dueDay,
        phoneNumber = phoneNumber,
        debitCard = debitCardOf(debitCardLabel, debitCardLast4),
        excluded = excluded,
    )
}

/**
 * F-002 (D-046): the stored card columns as the model's card, or null when the account has none.
 * A label is kept exactly as the user typed it, and an absent one stays absent so the app's default
 * label follows the language the app is in.
 *
 * The card is marked by a column being set at all, so a card the user never named stores an empty
 * label rather than null: null in both columns is the account with no card, and the empty string is
 * the card carrying the app's default label. [storedLabel] writes that, and this reads it back as an
 * absent label so the default follows the language the app is in.
 */
private fun debitCardOf(label: String?, last4: String?): DebitCard? =
    if (label == null && last4 == null) null else DebitCard(label = label?.ifEmpty { null }, last4 = last4)

/**
 * F-002 (D-046): a card's label as the columns store it. A card with the app's default label is
 * stored as the empty string, because null in both card columns is what marks an account with no
 * card at all; a null card writes null into both columns, which is how unlinking is stored.
 */
internal fun DebitCard?.storedLabel(): String? = when {
    this == null -> null
    label == null -> ""
    else -> label
}

/** F-002 (D-046): a card's last four as the column stores it; an absent one stays null. */
internal fun DebitCard?.storedLast4(): String? = this?.last4

fun Category.toEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    kind = kind.name,
    parentId = parentId,
    countsAsSpending = countsAsSpending,
    // D-028: the opening-balance category is the one system-owned category, and its identity is
    // what the unique index enforces. Every other category stays null.
    systemKey = if (kind == CategoryKind.OPENING_BALANCE) {
        CategoryEntity.OPENING_BALANCE_SYSTEM_KEY
    } else {
        null
    },
    colour = colour,
    icon = icon,
    sortOrder = sortOrder,
)

fun CategoryEntity.toModel(): Category = Category(
    id = id,
    name = name,
    kind = CategoryKind.valueOf(kind),
    parentId = parentId,
    countsAsSpending = countsAsSpending,
    colour = colour,
    icon = icon,
    sortOrder = sortOrder,
)

/** Events and legs are stored apart; [seq] preserves the append-only order. */
fun LedgerEvent.toEntities(
    seq: Int,
    reversed: Boolean,
    nonReversible: Boolean,
): Pair<LedgerEventEntity, List<LedgerLegEntity>> =
    LedgerEventEntity(
        id = id,
        effectiveDate = effectiveDate.toString(),
        createdAt = createdAt.toEpochMilli(),
        kind = kind.name,
        groupId = groupId,
        reversesEventId = reversesEventId,
        note = note,
        source = source.name,
        seq = seq,
        reversed = reversed,
        nonReversible = nonReversible,
    ) to legs.map { leg ->
        LedgerLegEntity(
            id = leg.id,
            eventId = id,
            accountId = leg.accountId,
            categoryId = leg.categoryId,
            amountMinor = leg.amount.minor,
            currency = leg.amount.currency.code,
        )
    }

fun LedgerEventEntity.toModel(legs: List<LedgerLegEntity>): LedgerEvent = LedgerEvent(
    id = id,
    effectiveDate = LocalDate.parse(effectiveDate),
    createdAt = Instant.ofEpochMilli(createdAt),
    kind = EventKind.valueOf(kind),
    groupId = groupId,
    reversesEventId = reversesEventId,
    note = note,
    source = EventSource.valueOf(source),
    legs = legs.map { leg ->
        // P-12: same loud failure for leg currencies as for accounts.
        require(leg.currency == Currency.EGP.code) {
            "Koshari 1.0 is EGP only; leg ${leg.id} stores ${leg.currency}"
        }
        LedgerLeg(
            id = leg.id,
            accountId = leg.accountId,
            categoryId = leg.categoryId,
            amount = Money(leg.amountMinor, Currency.EGP),
        )
    },
)

// --- Plans (P-05/P-06): rows are stored apart from the parent, with an
// explicit position so the schedule restores in generation order.

private fun requireEgp(currency: String, what: String, id: String) {
    // P-12: a stored non-EGP row must fail loudly, not load as EGP.
    require(currency == Currency.EGP.code) { "Koshari 1.0 is EGP only; $what $id stores $currency" }
}

private fun requireEgpMoney(money: Money, what: String, id: String) {
    // P-12 parity on the write path: never persist a non-EGP amount as "EGP".
    require(money.currency == Currency.EGP) {
        "Koshari 1.0 is EGP only; $what $id carries ${money.currency.code}"
    }
}

fun com.instinctappsv8.koshari.plans.Loan.toEntities(): Pair<LoanEntity, List<LoanRowEntity>> {
    requireEgpMoney(principal, "loan principal", id)
    requireEgpMoney(interestTotal, "loan interest total", id)
    rows.forEach { row ->
        requireEgpMoney(row.principalDue, "loan row principal due", row.id)
        requireEgpMoney(row.interestDue, "loan row interest due", row.id)
        requireEgpMoney(row.feesDue, "loan row fees due", row.id)
        requireEgpMoney(row.paidPrincipal, "loan row paid principal", row.id)
        requireEgpMoney(row.paidInterest, "loan row paid interest", row.id)
        requireEgpMoney(row.paidFees, "loan row paid fees", row.id)
    }
    return LoanEntity(
        id = id,
        loanAccountId = loanAccountId,
        interestCategoryId = interestCategoryId,
        principalMinor = principal.minor,
        interestTotalMinor = interestTotal.minor,
        currency = principal.currency.code,
        closed = closed,
    ) to rows.mapIndexed { index, row ->
        LoanRowEntity(
            id = row.id,
            loanId = id,
            position = index,
            dueDate = row.dueDate.toString(),
            principalDueMinor = row.principalDue.minor,
            interestDueMinor = row.interestDue.minor,
            feesDueMinor = row.feesDue.minor,
            interestRecognised = row.interestRecognised,
            paidPrincipalMinor = row.paidPrincipal.minor,
            paidInterestMinor = row.paidInterest.minor,
            paidFeesMinor = row.paidFees.minor,
        )
    }
}

fun LoanEntity.toModel(rows: List<LoanRowEntity>, snapshotVersion: Int): com.instinctappsv8.koshari.plans.Loan {
    requireEgp(currency, "loan", id)
    val ordered = rows.filter { it.loanId == id }.sortedBy { it.position }
    return com.instinctappsv8.koshari.plans.Loan(
        id = id,
        loanAccountId = loanAccountId,
        interestCategoryId = interestCategoryId,
        principal = Money(principalMinor, Currency.EGP),
        interestTotal = Money(interestTotalMinor, Currency.EGP),
        closed = closed,
        rows = ordered.map { row ->
            com.instinctappsv8.koshari.plans.LoanRow(
                id = row.id,
                dueDate = LocalDate.parse(row.dueDate),
                principalDue = Money(row.principalDueMinor, Currency.EGP),
                interestDue = Money(row.interestDueMinor, Currency.EGP),
                feesDue = Money(row.feesDueMinor, Currency.EGP),
                interestRecognised = row.interestRecognised,
                paidPrincipal = Money(row.paidPrincipalMinor, Currency.EGP),
                paidInterest = Money(row.paidInterestMinor, Currency.EGP),
                paidFees = Money(row.paidFeesMinor, Currency.EGP),
            )
        },
        snapshotVersion = snapshotVersion,
    )
}

fun com.instinctappsv8.koshari.plans.InstalmentPlan.toEntities(): Pair<InstalmentPlanEntity, List<InstalmentRowEntity>> {
    requireEgpMoney(price, "instalment plan price", id)
    requireEgpMoney(fee, "instalment plan fee", id)
    rows.forEach { row ->
        requireEgpMoney(row.principalDue, "instalment row principal due", row.id)
        requireEgpMoney(row.feeDue, "instalment row fee due", row.id)
        requireEgpMoney(row.paidFee, "instalment row paid fee", row.id)
        requireEgpMoney(row.paidPrincipal, "instalment row paid principal", row.id)
    }
    return InstalmentPlanEntity(
        id = id,
        paylaterAccountId = paylaterAccountId,
        financeChargeCategoryId = financeChargeCategoryId,
        priceMinor = price.minor,
        feeMinor = fee.minor,
        currency = price.currency.code,
    ) to rows.mapIndexed { index, row ->
        InstalmentRowEntity(
            id = row.id,
            planId = id,
            position = index,
            dueDate = row.dueDate.toString(),
            principalDueMinor = row.principalDue.minor,
            feeDueMinor = row.feeDue.minor,
            feeRecognised = row.feeRecognised,
            paidFeeMinor = row.paidFee.minor,
            paidPrincipalMinor = row.paidPrincipal.minor,
        )
    }
}

fun InstalmentPlanEntity.toModel(rows: List<InstalmentRowEntity>, snapshotVersion: Int): com.instinctappsv8.koshari.plans.InstalmentPlan {
    requireEgp(currency, "instalment plan", id)
    val ordered = rows.filter { it.planId == id }.sortedBy { it.position }
    return com.instinctappsv8.koshari.plans.InstalmentPlan(
        id = id,
        paylaterAccountId = paylaterAccountId,
        financeChargeCategoryId = financeChargeCategoryId,
        price = Money(priceMinor, Currency.EGP),
        fee = Money(feeMinor, Currency.EGP),
        rows = ordered.map { row ->
            com.instinctappsv8.koshari.plans.InstalmentRow(
                id = row.id,
                dueDate = LocalDate.parse(row.dueDate),
                principalDue = Money(row.principalDueMinor, Currency.EGP),
                feeDue = Money(row.feeDueMinor, Currency.EGP),
                feeRecognised = row.feeRecognised,
                paidFee = Money(row.paidFeeMinor, Currency.EGP),
                paidPrincipal = Money(row.paidPrincipalMinor, Currency.EGP),
            )
        },
        snapshotVersion = snapshotVersion,
    )
}

/** Expected income (P-16/P-17): the row mirrors what the ledger issued; the
 * snapshot version stays in entity_version, same convention as loans and plans. */
fun com.instinctappsv8.koshari.plans.ExpectedIncome.toEntity(): ExpectedIncomeEntity {
    requireEgpMoney(amount, "expected income amount", id)
    return ExpectedIncomeEntity(
        id = id,
        expectedDate = date.toString(),
        amountMinor = amount.minor,
        currency = amount.currency.code,
        label = label,
        irregular = irregular,
        confidencePercent = confidencePercent,
        receivedEventId = receivedEventId,
    )
}

fun ExpectedIncomeEntity.toModel(snapshotVersion: Int): com.instinctappsv8.koshari.plans.ExpectedIncome {
    requireEgp(currency, "expected income", id)
    // received_event_id carries no FK (the confirmation event may be checked
    // later than the row is read); LedgerStore.load verifies the link against
    // the event and owner tables (invariant I4) before the ledger is exposed.
    return com.instinctappsv8.koshari.plans.ExpectedIncome(
        id = id,
        date = LocalDate.parse(expectedDate),
        amount = Money(amountMinor, Currency.EGP),
        label = label,
        irregular = irregular,
        confidencePercent = confidencePercent,
        receivedEventId = receivedEventId,
        snapshotVersion = snapshotVersion,
    )
}

// ---- Debts (P-08, Step 2.2a) ----

/** The debt row plus settlement and correction rows. [boundAtSeq] comes from the ledger. */
fun com.instinctappsv8.koshari.plans.Debt.toEntities(boundAtSeq: Int): Triple<DebtEntity, List<DebtSettlementEntity>, List<DebtCorrectionEntity>> = Triple(
    DebtEntity(
        id = id, direction = direction.name, counterparty = counterparty,
        trackingAccountId = trackingAccountId, principalMinor = principal.minor,
        currency = principal.currency.code, date = date.toString(), boundAtSeq = boundAtSeq,
        personId = personId, dueDate = dueDate?.toString(),
    ),
    settlements.map {
        DebtSettlementEntity(it.id, id, it.date.toString(), it.createdAt.toEpochMilli(), it.kind.name, it.amount.minor, it.eventId)
    },
    corrections.map {
        DebtCorrectionEntity(it.id, id, it.settlementId, it.date.toString(), it.createdAt.toEpochMilli(), it.reason, it.reversalEventId)
    },
)

fun DebtEntity.toModel(
    settlementRows: List<DebtSettlementEntity>,
    correctionRows: List<DebtCorrectionEntity>,
    snapshotVersion: Int,
): com.instinctappsv8.koshari.plans.Debt {
    // P-12: a stored non-EGP row must fail loudly, never load as EGP.
    require(currency == Currency.EGP.code) { "Koshari 1.0 is EGP only; debt $id stores $currency" }
    return com.instinctappsv8.koshari.plans.Debt(
        id = id,
        direction = com.instinctappsv8.koshari.plans.DebtDirection.valueOf(direction),
        counterparty = counterparty,
        trackingAccountId = trackingAccountId,
        principal = Money(principalMinor, Currency.EGP),
        date = LocalDate.parse(date),
        settlements = settlementRows.map {
            com.instinctappsv8.koshari.plans.Settlement(
                id = it.id, date = LocalDate.parse(it.date), createdAt = Instant.ofEpochMilli(it.createdAt),
                kind = com.instinctappsv8.koshari.plans.SettlementKind.valueOf(it.kind),
                amount = Money(it.amountMinor, Currency.EGP), eventId = it.eventId,
            )
        }.sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id })),
        snapshotVersion = snapshotVersion,
        personId = personId,
        dueDate = dueDate?.let { LocalDate.parse(it) },
        corrections = correctionRows.map {
            com.instinctappsv8.koshari.plans.Correction(
                id = it.id, settlementId = it.settlementId, date = LocalDate.parse(it.date),
                createdAt = Instant.ofEpochMilli(it.createdAt), reason = it.reason, reversalEventId = it.reversalEventId,
            )
        },
    )
}

// --- P-18 trash: the entry references trail events by id; the events
// themselves are converted by LedgerEventEntity.toModel above.

fun com.instinctappsv8.koshari.ledger.TrashEntry.toEntity(): Pair<TrashEntryEntity, List<TrashEntryEventEntity>> =
    TrashEntryEntity(id = id, deletedAt = deletedAt.toEpochMilli(), reason = reason) to
        events.mapIndexed { index, event ->
            TrashEntryEventEntity(
                id = "${id}:$index",
                trashId = id,
                eventId = event.id,
                position = index,
            )
        }

fun TrashEntryEntity.toModel(
    links: List<TrashEntryEventEntity>,
    eventsById: Map<String, LedgerEvent>,
): com.instinctappsv8.koshari.ledger.TrashEntry = com.instinctappsv8.koshari.ledger.TrashEntry(
    id = id,
    deletedAt = Instant.ofEpochMilli(deletedAt),
    reason = reason,
    events = links.filter { it.trashId == id }.sortedBy { it.position }.map { link ->
        eventsById.getValue(link.eventId)
    },
)

/**
 * D-094: one entry in a category's budget history, as the row that stores it.
 *
 * A [Budget] is a limit in force from its month; a [BudgetEnd] is the month the budget stopped
 * applying and carries no figures of its own.
 */
fun com.instinctappsv8.koshari.plans.BudgetEntry.toEntity(
    id: String,
    categoryId: String,
    sequence: Long,
): BudgetEntryEntity =
    when (this) {
        is com.instinctappsv8.koshari.plans.Budget -> {
            requireEgpMoney(limit, "budget limit", categoryId)
            BudgetEntryEntity(
                id = id,
                categoryId = categoryId,
                effectiveMonth = startMonth.toString(),
                kind = KIND_SET,
                limitMinor = limit.minor,
                currency = Currency.EGP.code,
                rollover = if (rollover) 1 else 0,
                sequence = sequence,
            )
        }
        is com.instinctappsv8.koshari.plans.BudgetEnd,
        is com.instinctappsv8.koshari.plans.BudgetCancel -> BudgetEntryEntity(
            id = id,
            categoryId = categoryId,
            effectiveMonth = effectiveFrom.toString(),
            kind = if (this is com.instinctappsv8.koshari.plans.BudgetEnd) KIND_END else KIND_CANCEL,
            sequence = sequence,
        )
    }

fun BudgetEntryEntity.toModel(): com.instinctappsv8.koshari.plans.BudgetEntry = when (kind) {
    KIND_SET -> {
        val minor = requireNotNull(limitMinor) { "budget entry $id: a set entry needs a limit" }
        val code = requireNotNull(currency) { "budget entry $id: a set entry needs a currency" }
        requireEgp(code, "budget", categoryId)
        // D-049: the roll-over flag is stored as 0 or 1. Any other value did not come from this app,
        // so the read fails closed rather than reading 2 as "on" and silently enabling carry.
        val flag = requireNotNull(rollover) { "budget entry $id: a set entry needs a roll-over flag" }
        require(flag == 0 || flag == 1) { "budget $categoryId: rollover must be 0 or 1, was $flag" }
        com.instinctappsv8.koshari.plans.Budget(
            categoryId = categoryId,
            limit = Money(minor, Currency.EGP),
            rollover = flag == 1,
            startMonth = java.time.YearMonth.parse(effectiveMonth),
        )
    }
    KIND_END, KIND_CANCEL -> {
        require(limitMinor == null && currency == null && rollover == null) {
            "budget entry $id: $kind must not carry a limit, currency or rollover"
        }
        val month = java.time.YearMonth.parse(effectiveMonth)
        if (kind == KIND_END) com.instinctappsv8.koshari.plans.BudgetEnd(month)
        else com.instinctappsv8.koshari.plans.BudgetCancel(month)
    }
    else -> throw IllegalArgumentException("budget entry $id: unknown kind '$kind'")
}

/** The kinds a stored budget entry can be; see [BudgetEntryEntity]. */
const val KIND_SET = "SET"
const val KIND_END = "END"
const val KIND_CANCEL = "CANCEL"
