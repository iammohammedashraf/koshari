package com.instinctappsv8.koshari.data

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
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
)

fun AccountEntity.toModel(): Account {
    // P-12: a stored non-EGP row must fail loudly, not load as EGP.
    require(currency == Currency.EGP.code) {
        "Koshari 1.0 is EGP only; account $id stores $currency"
    }
    return Account(
        id = id,
        name = name,
        kind = AccountKind.valueOf(kind),
        creditLimit = creditLimitMinor?.let { Money(it, Currency.EGP) },
    )
}

fun Category.toEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    kind = kind.name,
    parentId = parentId,
    countsAsSpending = countsAsSpending,
)

fun CategoryEntity.toModel(): Category = Category(
    id = id,
    name = name,
    kind = CategoryKind.valueOf(kind),
    parentId = parentId,
    countsAsSpending = countsAsSpending,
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
