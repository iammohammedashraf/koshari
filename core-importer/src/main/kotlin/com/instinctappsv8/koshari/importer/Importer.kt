package com.instinctappsv8.koshari.importer

import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.LedgerEvent
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postIncome
import com.instinctappsv8.koshari.ledger.postTransfer
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Conversion engine for a [LegacyBackup] (docs/03-architecture.md 3.4).
 *
 * Produces an [ImportPlan]: the accounts, categories and replayed events in
 * Koshari's model, a per-account reconciliation report (old balance vs the
 * replayed balance), and every skip or mismatch as a listed warning — never
 * hidden.
 *
 * Money conversion: the legacy app stores amounts as doubles in major units. Each is
 * converted through `BigDecimal.valueOf` and rounded HALF_UP to whole piastres
 * (the same single-rounding rule as [Money.ofMajor], P-01).
 *
 * Scope of this engine: accounts, categories and transactions (expense, income,
 * transfers and transfer fees). The remaining backup tables (loans, gam3yas,
 * budgets, certificates, recurring payments, ...) are counted in the preview
 * but not converted yet; they land with their own layers.
 */
object Importer {

    /** Legacy account types this version converts. */
    private val ACCOUNT_KINDS = mapOf(
        "cash" to AccountKind.CASH,
        "bank" to AccountKind.BANK,
        "wallet" to AccountKind.WALLET,
        "savings" to AccountKind.SAVINGS,
        "credit" to AccountKind.CARD,
        "paylater" to AccountKind.PAYLATER,
    )

    /** Account types skipped with a warning (debit/prepaid views and gold, F-010). */
    private val SKIPPED_ACCOUNT_TYPES = setOf("debit", "prepaid", "gold")

    /** Legacy system/neutral categories that Koshari replaces with its own. */
    private val SYSTEM_CATEGORY_IDS = setOf("sys_transfer", "sys_investment", "sys_transfer_fee")

    private const val FALLBACK_EXPENSE_CATEGORY = "import-uncategorised-expense"
    private const val FALLBACK_INCOME_CATEGORY = "import-uncategorised-income"

    /** Tables this engine reads; everything else is preview-only. */
    private val CONVERTED_TABLES = setOf("accounts", "categories", "transactions")

    fun plan(backup: LegacyBackup, now: Instant = Instant.now()): ImportPlan {
        val warnings = mutableListOf<ImportWarning>()

        // ── Categories ───────────────────────────────────────────────────────
        val categories = linkedMapOf<String, Category>()
        for (row in backup.rows("categories")) {
            val id = row.str("id")
            if (id == null) {
                warnings += ImportWarning("category-missing-id", "a category row has no id; skipped")
                continue
            }
            val type = row.str("type") ?: ""
            val kind = when (type) {
                "expense" -> CategoryKind.EXPENSE
                "income" -> CategoryKind.INCOME
                else -> null
            }
            if (kind == null || id in SYSTEM_CATEGORY_IDS) {
                warnings += ImportWarning(
                    "category-skipped",
                    "category '${row.str("name") ?: id}' ($id, type '$type') is a legacy system category; Koshari uses its own",
                )
                continue
            }
            categories[id] = Category(
                id = id,
                name = row.str("name")?.ifBlank { null } ?: id,
                kind = kind,
                parentId = row.str("parent_id")?.takeIf { it.isNotEmpty() },
            )
        }
        // Drop parents that were not imported (single level, so no chains).
        categories.replaceAll { _, c ->
            if (c.parentId != null && c.parentId !in categories) c.copy(parentId = null) else c
        }
        categories[FALLBACK_EXPENSE_CATEGORY] =
            Category(FALLBACK_EXPENSE_CATEGORY, "Imported - uncategorised", CategoryKind.EXPENSE)
        categories[FALLBACK_INCOME_CATEGORY] =
            Category(FALLBACK_INCOME_CATEGORY, "Imported - uncategorised", CategoryKind.INCOME)

        // ── Accounts ─────────────────────────────────────────────────────────
        val fallbackCurrency =
            backup.settings?.str("currency")?.takeIf { it.isNotBlank() } ?: "EGP"
        val accounts = linkedMapOf<String, Account>()
        val oldBalances = linkedMapOf<String, Money>()
        val skippedAccountIds = mutableSetOf<String>()
        for (row in backup.rows("accounts")) {
            val id = row.str("id")
            if (id == null) {
                warnings += ImportWarning("account-missing-id", "an account row has no id; skipped")
                continue
            }
            val name = row.str("name")?.ifBlank { null } ?: id
            val type = row.str("type") ?: ""
            val currency = row.str("currency")?.takeIf { it.isNotBlank() } ?: fallbackCurrency
            val kind = ACCOUNT_KINDS[type]
            if (kind == null) {
                skippedAccountIds += id
                warnings += ImportWarning(
                    "account-skipped",
                    "account '$name' ($id, type '$type') is not imported in this version" +
                        if (type in SKIPPED_ACCOUNT_TYPES) "" else " (unknown type)",
                )
                continue
            }
            if (currency != Currency.EGP.code) {
                skippedAccountIds += id
                warnings += ImportWarning(
                    "account-non-egp",
                    "account '$name' ($id) is in $currency; Koshari 1.0 is EGP only, so it and its transactions are skipped",
                )
                continue
            }
            val balance = row.money("balance", warnings, "account '$name' balance") ?: Money.zero(Currency.EGP)
            var creditLimit = row.money("credit_limit", warnings, "account '$name' credit limit")
            if (creditLimit != null && creditLimit <= Money.zero(Currency.EGP)) {
                warnings += ImportWarning(
                    "account-credit-limit-dropped",
                    "account '$name' ($id) has a non-positive credit limit; dropped",
                )
                creditLimit = null
            }
            accounts[id] = Account(
                id = id,
                name = name,
                kind = kind,
                creditLimit = if (kind == AccountKind.CARD || kind == AccountKind.PAYLATER) creditLimit else null,
            )
            oldBalances[id] = balance
        }

        // ── Transactions ─────────────────────────────────────────────────────
        val ledger = Ledger(accounts, categories)
        val events = mutableListOf<LedgerEvent>()
        var importedTx = 0
        var skippedTx = 0

        val allTx = backup.rows("transactions")

        // A row with both grouping columns set is malformed: exclude it from
        // both maps and list it (FINDING-12.2 note).
        val bothGrouped = allTx.filter {
            !it.str("transfer_group_id").isNullOrEmpty() && !it.str("fee_group_id").isNullOrEmpty()
        }
        for (row in bothGrouped) {
            skippedTx++
            warnings += ImportWarning(
                "transfer-malformed",
                "transaction ${row.str("id") ?: "?"} sets both transfer_group_id and fee_group_id; skipped",
            )
        }
        val cleanTx = allTx - bothGrouped.toSet()

        // Transfer fee rows keyed by the transfer group they belong to.
        val feeRows = cleanTx
            .filter { !it.str("fee_group_id").isNullOrEmpty() }
            .groupBy { it.str("fee_group_id")!! }
        val transferGroups = cleanTx
            .filter { !it.str("transfer_group_id").isNullOrEmpty() }
            .groupBy { it.str("transfer_group_id")!! }

        // Replay work in chronological order, transfers and plain rows merged
        // by date (FINDING-12.3). Sort keys are the raw ISO date strings, which
        // order chronologically; unparseable dates sort last and are skipped by
        // the row's own validation.

        // [sortDate, transfer marker, payload index] work items merged by date.
        val work = mutableListOf<Triple<String, Boolean, Int>>()
        val transferPayloads = mutableListOf<Pair<String, List<JsonObject>>>()
        val plainPayloads = mutableListOf<JsonObject>()
        for ((groupId, rows) in transferGroups) {
            val out = rows.firstOrNull { it.str("type") == "expense" }
            transferPayloads += groupId to rows
            work += Triple(out?.str("date") ?: rows.firstNotNullOfOrNull { it.str("date") } ?: "\uFFFF", true, transferPayloads.size - 1)
        }
        for (row in cleanTx) {
            if (!row.str("transfer_group_id").isNullOrEmpty() || !row.str("fee_group_id").isNullOrEmpty()) continue
            plainPayloads += row
            work += Triple(row.str("date") ?: "\uFFFF", false, plainPayloads.size - 1)
        }
        work.sortBy { it.first }

        fun rowCurrency(row: JsonObject): String =
            row.str("currency")?.takeIf { it.isNotBlank() } ?: fallbackCurrency

        for (item in work) {
            if (item.second) {
                val (groupId, rows) = transferPayloads[item.third]
                fun skipGroup(code: String, detail: String) {
                    val feeCount = feeRows[groupId].orEmpty().size
                    skippedTx += rows.size + feeCount
                    warnings += ImportWarning(code, detail)
                    if (feeCount > 0) {
                        warnings += ImportWarning(
                            "transfer-fee-dropped",
                            "transfer group $groupId is skipped, so its $feeCount fee row(s) are dropped and listed",
                        )
                    }
                }
                val out = rows.firstOrNull { it.str("type") == "expense" }
                val into = rows.firstOrNull { it.str("type") == "income" }
                if (out == null || into == null || rows.size > 2) {
                    skipGroup(
                        "transfer-malformed",
                        "transfer group $groupId has ${rows.size} rows and no clear out/in pair; skipped",
                    )
                    continue
                }
                val fromId = out.str("account_id")
                val toId = into.str("account_id")
                if (fromId == null || toId == null || fromId !in accounts || toId !in accounts) {
                    skipGroup(
                        "transfer-skipped-account",
                        "transfer group $groupId touches a skipped or unknown account; skipped",
                    )
                    continue
                }
                // A self-transfer pair would crash Ledger.postTransfer's
                // from != to guard; skip it instead of aborting the plan.
                if (fromId == toId) {
                    skipGroup("transfer-same-account", "transfer group $groupId moves money from $fromId to itself; skipped")
                    continue
                }
                // P-12: transfer rows carry a currency too; non-EGP is skipped and listed.
                if (rowCurrency(out) != Currency.EGP.code || rowCurrency(into) != Currency.EGP.code) {
                    skipGroup(
                        "transfer-non-egp",
                        "transfer group $groupId is tagged ${rowCurrency(out)}/${rowCurrency(into)}; skipped (EGP only)",
                    )
                    continue
                }
                val amount = out.money("amount", warnings, "transfer $groupId amount")
                val intoAmount = into.money("amount", warnings, "transfer $groupId destination amount")
                val date = out.localDate("date")
                if (amount == null || amount <= Money.zero(Currency.EGP) || date == null) {
                    skipGroup("transfer-invalid", "transfer group $groupId has a bad amount or date; skipped")
                    continue
                }
                // A mismatched pair is a cross-currency transfer (F-023, LATER)
                // or corrupt data; never post only one side's amount.
                if (intoAmount == null || intoAmount != amount) {
                    skipGroup(
                        "transfer-mismatched-amount",
                        "transfer group $groupId has mismatched out/in amounts (cross-currency or corrupt); skipped",
                    )
                    continue
                }
                val note = out.str("note")?.ifBlank { null }
                val fees = feeRows[groupId].orEmpty()
                val feeRow = fees.firstOrNull()
                if (fees.size > 1) {
                    skippedTx += fees.size - 1
                    warnings += ImportWarning(
                        "transfer-extra-fees",
                        "transfer group $groupId has ${fees.size} fee rows; only the first is imported",
                    )
                }
                val feeNonEgp = feeRow != null && feeRow.let { rowCurrency(it) != Currency.EGP.code }
                val fee = if (feeNonEgp) null else feeRow?.money("amount", warnings, "transfer $groupId fee")
                    ?.takeIf { it > Money.zero(Currency.EGP) }
                val feeAccountId = feeRow?.str("account_id")?.takeIf { it in accounts }
                val feeImported = feeRow != null && !feeNonEgp && fee != null && feeAccountId != null
                if (feeRow != null && !feeImported) {
                    skippedTx++
                    warnings += ImportWarning(
                        "transfer-fee-dropped",
                        "the fee of transfer group $groupId " +
                            (if (feeNonEgp) "is tagged non-EGP" else if (feeAccountId == null) "is paid from a skipped account" else "has a bad amount") +
                            "; fee dropped and listed",
                    )
                }
                val posted = ledger.postTransfer(
                    fromAccountId = fromId,
                    toAccountId = toId,
                    amount = amount,
                    date = date,
                    createdAt = now,
                    fee = if (feeImported) fee else null,
                    feeAccountId = if (feeImported) feeAccountId else null,
                    feeCategoryId = if (feeImported) FALLBACK_EXPENSE_CATEGORY else null,
                    note = note,
                )
                events += posted.map { it.copy(source = EventSource.IMPORT) }
                importedTx += rows.size + (if (feeImported) 1 else 0)
            } else {
                val row = plainPayloads[item.third]
                val id = row.str("id") ?: "?"
                val type = row.str("type")
                val accountId = row.str("account_id")
                if (accountId == null || accountId !in accounts) {
                    skippedTx++
                    warnings += ImportWarning("transaction-skipped-account", "transaction $id touches a skipped or unknown account; skipped")
                    continue
                }
                val currency = rowCurrency(row)
                if (currency != Currency.EGP.code) {
                    skippedTx++
                    warnings += ImportWarning("transaction-non-egp", "transaction $id is in $currency; skipped (EGP only)")
                    continue
                }
                val amount = row.money("amount", warnings, "transaction $id amount")
                val date = row.localDate("date")
                if (amount == null || amount <= Money.zero(Currency.EGP) || date == null) {
                    skippedTx++
                    warnings += ImportWarning("transaction-invalid", "transaction $id has a bad amount or date; skipped")
                    continue
                }
                val rawCategory = row.str("category_id")
                val note = row.str("note")?.ifBlank { null }
                val posted = when (type) {
                    "expense" -> {
                        val categoryId = pickCategory(rawCategory, categories, CategoryKind.EXPENSE, FALLBACK_EXPENSE_CATEGORY, warnings, id)
                        ledger.postExpense(accountId, categoryId, amount, date, now, note, EventSource.IMPORT)
                    }
                    "income" -> {
                        val categoryId = pickCategory(rawCategory, categories, CategoryKind.INCOME, FALLBACK_INCOME_CATEGORY, warnings, id)
                        ledger.postIncome(accountId, categoryId, amount, date, now, note, EventSource.IMPORT)
                    }
                    else -> {
                        skippedTx++
                        warnings += ImportWarning("transaction-unknown-type", "transaction $id has type '$type'; skipped")
                        null
                    }
                }
                if (posted != null) {
                    events += posted
                    importedTx++
                } else if (type == "expense" || type == "income") {
                    skippedTx++
                }
            }
        }

        // Fee groups with no matching transfer group are never read above; skip
        // and list them instead of dropping them silently.
        for ((feeGroupId, fees) in feeRows) {
            if (feeGroupId in transferGroups) continue
            skippedTx += fees.size
            warnings += ImportWarning(
                "transfer-fee-orphan",
                "${fees.size} fee row(s) reference transfer group $feeGroupId, which does not exist; skipped",
            )
        }

        // ── Reconciliation: old stored balance vs replayed balance ───────────
        val reconciliation = accounts.map { (id, account) ->
            val oldBalance = oldBalances.getValue(id)
            val newBalance = ledger.balanceOf(id)
            AccountReconciliation(
                accountId = id,
                accountName = account.name,
                oldBalance = oldBalance,
                newBalance = newBalance,
                difference = newBalance - oldBalance,
            )
        }
        for (rec in reconciliation.filter { !it.matched }) {
            warnings += ImportWarning(
                "reconciliation-mismatch",
                "account '${rec.accountName}': old balance ${rec.oldBalance.format()} vs replayed ${rec.newBalance.format()} " +
                    "(difference ${rec.difference.format()}); listed, not adjusted",
            )
        }

        val preview = ImportPreview(
            version = backup.version,
            importedTransactions = importedTx,
            skippedTransactions = skippedTx,
            importedAccounts = accounts.size,
            skippedAccounts = skippedAccountIds.size,
            importedCategories = categories.size - 2,
            skippedTables = backup.tables.keys
                .filter { it !in CONVERTED_TABLES }
                .associateWith { backup.rows(it).size }
                .filterValues { it > 0 },
        )
        return ImportPlan(
            accounts = accounts.values.toList(),
            categories = categories.values.toList(),
            events = events.toList(),
            reconciliation = reconciliation,
            warnings = warnings.toList(),
            preview = preview,
        )
    }

    private fun pickCategory(
        raw: String?,
        categories: Map<String, Category>,
        kind: CategoryKind,
        fallback: String,
        warnings: MutableList<ImportWarning>,
        txId: String,
    ): String {
        if (raw != null && raw in categories && categories.getValue(raw).kind == kind) return raw
        if (raw != null) {
            warnings += ImportWarning(
                "transaction-category-fallback",
                "transaction $txId refers to category $raw, which was not imported; using the uncategorised fallback",
            )
        }
        return fallback
    }

    /** Documented double -> minor-unit conversion (HALF_UP, P-01 single rounding). */
    internal fun toMoney(value: Double): Money =
        Money.ofMajor(BigDecimal.valueOf(value), Currency.EGP)

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.money(
        key: String,
        warnings: MutableList<ImportWarning>,
        what: String,
    ): Money? {
        val raw = (this[key] as? JsonPrimitive)?.doubleOrNull ?: return null
        if (!raw.isFinite()) {
            warnings += ImportWarning("money-non-finite", "$what is not a finite number; treated as missing")
            return null
        }
        // Values far outside the Long range of minor units (e.g. 1e30) must not
        // abort the whole plan; skip the value and list it.
        return runCatching { toMoney(raw) }.getOrElse {
            warnings += ImportWarning("money-out-of-range", "$what ($raw) does not fit a minor-unit amount; treated as missing")
            null
        }
    }

    private fun JsonObject.localDate(key: String): LocalDate? {
        val raw = str(key) ?: return null
        // The legacy app stores ISO-8601 timestamps; the date part is the first 10 chars.
        return runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
    }
}

data class ImportWarning(val code: String, val detail: String)

data class AccountReconciliation(
    val accountId: String,
    val accountName: String,
    val oldBalance: Money,
    val newBalance: Money,
    val difference: Money,
) {
    val matched: Boolean get() = difference.isZero()
}

data class ImportPreview(
    val version: Int,
    val importedTransactions: Int,
    val skippedTransactions: Int,
    val importedAccounts: Int,
    val skippedAccounts: Int,
    val importedCategories: Int,
    /** Tables this engine does not convert yet, with their row counts. */
    val skippedTables: Map<String, Int>,
)

data class ImportPlan(
    val accounts: List<Account>,
    val categories: List<Category>,
    val events: List<LedgerEvent>,
    val reconciliation: List<AccountReconciliation>,
    val warnings: List<ImportWarning>,
    val preview: ImportPreview,
)
