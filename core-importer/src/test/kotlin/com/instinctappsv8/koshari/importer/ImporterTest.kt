package com.instinctappsv8.koshari.importer

import com.instinctappsv8.koshari.ledger.EventKind
import com.instinctappsv8.koshari.ledger.EventSource
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ImporterTest {

    private val now: Instant = Instant.parse("2026-12-02T12:00:00Z")

    // ── Parsing and blocking ────────────────────────────────────────────────

    @Test
    fun `corrupt file is blocked`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse("not json".toByteArray()).getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    @Test
    fun `non-object json is blocked`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse("[1,2,3]".toByteArray()).getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    @Test
    fun `newer schema is blocked`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse("""{"version": 38, "accounts": []}""".toByteArray()).getOrThrow()
        }
        assertEquals(ImportBlock.NewerSchema(38, LEGACY_SCHEMA_VERSION), ex.block)
    }

    @Test
    fun `missing version defaults to 1`() {
        val backup = LegacyBackupParser.parse("""{"accounts": []}""".toByteArray()).getOrThrow()
        assertEquals(1, backup.version)
    }

    @Test
    fun `selective export is blocked`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse(
                """{"version": 37, "selective": true, "accounts": []}""".toByteArray(),
            ).getOrThrow()
        }
        assertIs<ImportBlock.SelectiveBackup>(ex.block)
    }

    @Test
    fun `non-object row in a table is blocked`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse(
                """{"version": 37, "accounts": [42]}""".toByteArray(),
            ).getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    // ── Encryption ──────────────────────────────────────────────────────────

    private fun encrypt(jsonStr: String, password: String): ByteArray {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val spec = PBEKeySpec(password.toCharArray(), salt, 100_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ct = cipher.doFinal(jsonStr.toByteArray(Charsets.UTF_8))
        return "EXPENSY_ENC_V1".toByteArray(Charsets.US_ASCII) + salt + nonce + ct
    }

    @Test
    fun `encrypted backup round trips with the right passphrase`() {
        val bytes = encrypt("""{"version": 37, "accounts": []}""", "secret")
        assertTrue(LegacyBackupParser.isEncrypted(bytes))
        val backup = LegacyBackupParser.parse(bytes, "secret").getOrThrow()
        assertEquals(37, backup.version)
    }

    @Test
    fun `encrypted backup without passphrase is blocked`() {
        val bytes = encrypt("""{"version": 37}""", "secret")
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse(bytes).getOrThrow()
        }
        assertIs<ImportBlock.PassphraseRequired>(ex.block)
    }

    @Test
    fun `wrong passphrase is blocked`() {
        val bytes = encrypt("""{"version": 37}""", "secret")
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse(bytes, "wrong").getOrThrow()
        }
        assertIs<ImportBlock.WrongPassphrase>(ex.block)
    }

    @Test
    fun `truncated encrypted file is blocked as corrupt`() {
        val bytes = "EXPENSY_ENC_V1".toByteArray() + ByteArray(4)
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse(bytes, "secret").getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    // ── Conversion ──────────────────────────────────────────────────────────

    private fun accountRow(
        id: String,
        name: String,
        type: String,
        balance: Double,
        currency: String = "EGP",
        creditLimit: Double? = null,
    ): String {
        val limit = creditLimit?.let { """, "credit_limit": $it""" } ?: ""
        return """{"id": "$id", "name": "$name", "type": "$type", "balance": $balance, "currency": "$currency"$limit}"""
    }

    private fun txRow(
        id: String,
        type: String,
        amount: Double,
        accountId: String,
        categoryId: String,
        date: String,
        transferGroupId: String? = null,
        feeGroupId: String? = null,
        note: String = "",
    ): String {
        val tg = transferGroupId?.let { """, "transfer_group_id": "$it"""" } ?: ""
        val fg = feeGroupId?.let { """, "fee_group_id": "$it"""" } ?: ""
        return """{"id": "$id", "type": "$type", "amount": $amount, "account_id": "$accountId", "category_id": "$categoryId", "date": "$date", "note": "$note", "currency": "EGP"$tg$fg}"""
    }

    private fun backupJson(
        accounts: List<String>,
        categories: List<String> = listOf(
            """{"id": "c1", "name": "Food", "type": "expense", "color_value": 1, "icon_code_point": 0, "order_index": 0, "parent_id": null}""",
            """{"id": "c2", "name": "Salary", "type": "income", "color_value": 1, "icon_code_point": 0, "order_index": 0, "parent_id": null}""",
        ),
        transactions: List<String> = emptyList(),
        extraTables: String = "",
    ): String =
        """{"version": 37, "accounts": [${accounts.joinToString(",")}], "categories": [${categories.joinToString(",")}], "transactions": [${transactions.joinToString(",")}]$extraTables}"""

    private fun plan(json: String): ImportPlan =
        Importer.plan(LegacyBackupParser.parse(json.toByteArray()).getOrThrow(), now)

    @Test
    fun `expense and income replay and reconcile`() {
        val plan = plan(
            backupJson(
                accounts = listOf(accountRow("a1", "Cash", "cash", 150.25)),
                transactions = listOf(
                    txRow("t1", "expense", 49.75, "a1", "c1", "2026-01-05T10:00:00"),
                    txRow("t2", "income", 200.0, "a1", "c2", "2026-01-01T09:00:00"),
                ),
            ),
        )
        assertEquals(0, plan.warnings.count { it.code == "reconciliation-mismatch" })
        val rec = plan.reconciliation.single()
        assertEquals(Money.ofMajor("150.25", Currency.EGP), rec.oldBalance)
        assertEquals(rec.oldBalance, rec.newBalance)
        assertTrue(rec.matched)
        assertEquals(2, plan.events.size)
        assertTrue(plan.events.all { it.source == EventSource.IMPORT })
        assertEquals(setOf(EventKind.EXPENSE, EventKind.INCOME), plan.events.map { it.kind }.toSet())
        // Replay order is chronological by date.
        assertEquals(listOf("2026-01-01", "2026-01-05"), plan.events.map { it.effectiveDate.toString() })
    }

    @Test
    fun `transfer with fee replays as transfer plus fee in one group`() {
        val plan = plan(
            backupJson(
                accounts = listOf(
                    // Balances = what replay produces: a1 = -100 - 2.5, a2 = +100.
                    accountRow("a1", "Bank", "bank", -102.5),
                    accountRow("a2", "Wallet", "wallet", 100.0),
                ),
                transactions = listOf(
                    txRow("t1", "expense", 100.0, "a1", "sys_transfer", "2026-01-10T10:00:00", transferGroupId = "g1"),
                    txRow("t2", "income", 100.0, "a2", "sys_transfer", "2026-01-10T10:00:00", transferGroupId = "g1"),
                    txRow("t3", "expense", 2.5, "a1", "sys_transfer_fee", "2026-01-10T10:00:00", feeGroupId = "g1"),
                ),
            ),
        )
        val recs = plan.reconciliation.associateBy { it.accountId }
        assertTrue(recs.getValue("a1").matched)
        assertTrue(recs.getValue("a2").matched)
        // The premise changed on 18 December 2026: the Owner's ruling makes a transfer and its fee one
        // transaction, so a replayed fee is a leg of the transfer's own event rather than an event of
        // its own, and there is no TRANSFER_FEE event left to find.
        val transfer = plan.events.single { it.kind == EventKind.TRANSFER }
        assertTrue(plan.events.none { it.kind == EventKind.TRANSFER_FEE })
        assertEquals(Money.ofMajor("2.50", Currency.EGP), transfer.legs.first { it.categoryId != null }.amount)
        assertTrue(plan.warnings.none { it.code == "reconciliation-mismatch" })
    }

    @Test
    fun `rounding is half up and a mismatch is listed not hidden`() {
        // 10.005 -> 1000.5 piastres -> HALF_UP 1001 piastres = 10.01
        val plan = plan(
            backupJson(
                accounts = listOf(accountRow("a1", "Cash", "cash", 10.005)),
                transactions = emptyList(),
            ),
        )
        val rec = plan.reconciliation.single()
        assertEquals(Money.ofMajor("10.01", Currency.EGP), rec.oldBalance)
        // No transactions: replayed balance is zero, so the difference is listed.
        assertEquals(Money.ofMajor("-10.01", Currency.EGP), rec.difference)
        assertTrue(plan.warnings.any { it.code == "reconciliation-mismatch" })
    }

    @Test
    fun `non egp account is skipped with its transactions and listed`() {
        val plan = plan(
            backupJson(
                accounts = listOf(
                    accountRow("a1", "USD stash", "cash", 50.0, currency = "USD"),
                    accountRow("a2", "Cash", "cash", 25.0),
                ),
                transactions = listOf(
                    txRow("t1", "expense", 10.0, "a1", "c1", "2026-01-05T10:00:00"),
                    txRow("t2", "expense", 5.0, "a2", "c1", "2026-01-05T10:00:00"),
                ),
            ),
        )
        assertEquals(listOf("a2"), plan.accounts.map { it.id })
        assertEquals(1, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "account-non-egp" && it.detail.contains("USD stash") })
        assertTrue(plan.warnings.any { it.code == "transaction-skipped-account" })
    }

    @Test
    fun `gold and debit accounts are skipped and listed`() {
        val plan = plan(
            backupJson(
                accounts = listOf(
                    accountRow("g1", "Gold", "gold", 0.0),
                    accountRow("d1", "Debit card", "debit", 0.0),
                    accountRow("a1", "Cash", "cash", 5.0),
                ),
                transactions = listOf(txRow("t1", "expense", 5.0, "a1", "c1", "2026-01-05")),
            ),
        )
        assertEquals(listOf("a1"), plan.accounts.map { it.id })
        assertEquals(2, plan.warnings.count { it.code == "account-skipped" })
    }

    @Test
    fun `system categories are replaced by the uncategorised fallback`() {
        val plan = plan(
            backupJson(
                accounts = listOf(accountRow("a1", "Cash", "cash", 0.0)),
                categories = listOf(
                    """{"id": "sys_transfer", "name": "Transfer", "type": "transfer", "color_value": 1, "icon_code_point": 0, "order_index": 0, "parent_id": null}""",
                ),
                transactions = listOf(txRow("t1", "expense", 3.0, "a1", "sys_transfer", "2026-01-05")),
            ),
        )
        val event = plan.events.single()
        assertEquals("import-uncategorised-expense", event.legs.first { it.categoryId != null }.categoryId)
        assertTrue(plan.warnings.any { it.code == "transaction-category-fallback" })
    }

    @Test
    fun `blank account currency falls back to settings currency`() {
        val plan = plan(
            """{"version": 37, "settings": {"currency": "EGP"}, "accounts": [{"id": "a1", "name": "Cash", "type": "cash", "balance": 1.0, "currency": ""}], "categories": [], "transactions": []}""",
        )
        assertEquals(1, plan.accounts.size)
    }

    @Test
    fun `invalid transactions are skipped and listed`() {
        val plan = plan(
            backupJson(
                accounts = listOf(accountRow("a1", "Cash", "cash", 0.0)),
                transactions = listOf(
                    txRow("t1", "expense", -5.0, "a1", "c1", "2026-01-05"),
                    txRow("t2", "expense", 5.0, "a1", "c1", "not-a-date"),
                    txRow("t3", "refund", 5.0, "a1", "c1", "2026-01-05"),
                ),
            ),
        )
        assertEquals(0, plan.events.size)
        assertEquals(3, plan.preview.skippedTransactions)
        assertEquals(2, plan.warnings.count { it.code == "transaction-invalid" })
        assertEquals(1, plan.warnings.count { it.code == "transaction-unknown-type" })
    }

    @Test
    fun `unconverted tables are counted in the preview`() {
        val plan = plan(
            backupJson(
                accounts = listOf(accountRow("a1", "Cash", "cash", 0.0)),
                extraTables = """, "loans": [{"id": "l1"}, {"id": "l2"}], "gam3yas": [{"id": "g1"}]""",
            ),
        )
        assertEquals(mapOf("loans" to 2, "gam3yas" to 1), plan.preview.skippedTables)
        assertEquals(37, plan.preview.version)
    }
}

class ImporterCodeRabbitRegressionTest {

    private val now: Instant = Instant.parse("2026-12-02T12:00:00Z")

    private fun plan(json: String): ImportPlan =
        Importer.plan(LegacyBackupParser.parse(json.toByteArray()).getOrThrow(), now)

    @Test
    fun `non-integer version is corrupt not default 1`() {
        for (v in listOf("3000000000", "38.0", "null", "\"37\"", "{}")) {
            val ex = assertFailsWith<ImportException> {
                LegacyBackupParser.parse("""{"version": $v, "accounts": []}""".toByteArray()).getOrThrow()
            }
            assertIs<ImportBlock.CorruptFile>(ex.block, "version $v must be CorruptFile")
        }
    }

    @Test
    fun `non-primitive selective flag is corrupt`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse("""{"version": 37, "selective": {}, "accounts": []}""".toByteArray()).getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    @Test
    fun `non-primitive row values skip the row without aborting the plan`() {
        val plan = plan(
            """{"version": 37, "accounts": [{"id": {}, "name": "Weird", "type": "cash", "balance": 1.0, "currency": "EGP"}, {"id": "a1", "name": "Cash", "type": "cash", "balance": 5.0, "currency": "EGP"}], "categories": [], "transactions": [{"id": [], "type": "expense", "amount": [], "account_id": "a1", "category_id": "c1", "date": "2026-01-05"}]}""",
        )
        assertEquals(listOf("a1"), plan.accounts.map { it.id })
        assertTrue(plan.warnings.any { it.code == "account-missing-id" })
        assertTrue(plan.warnings.any { it.code == "transaction-invalid" })
        assertEquals(0, plan.events.size)
    }

    @Test
    fun `out-of-range amount is skipped and listed not fatal`() {
        val plan = plan(
            """{"version": 37, "accounts": [{"id": "a1", "name": "Cash", "type": "cash", "balance": 1e30, "currency": "EGP"}], "categories": [], "transactions": []}""",
        )
        assertEquals(1, plan.accounts.size)
        assertTrue(plan.warnings.any { it.code == "money-out-of-range" })
        // Balance treated as missing -> zero; the stored 1e30 is not imported.
        assertEquals(Money.zero(Currency.EGP), plan.reconciliation.single().oldBalance)
    }

    @Test
    fun `first of several fee rows is imported and the rest are listed`() {
        val plan = plan(
            """{"version": 37, "accounts": [{"id": "a1", "name": "Bank", "type": "bank", "balance": -103.5, "currency": "EGP"}, {"id": "a2", "name": "Wallet", "type": "wallet", "balance": 100.0, "currency": "EGP"}], "categories": [], "transactions": [
              {"id": "t1", "type": "expense", "amount": 100.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t2", "type": "income", "amount": 100.0, "account_id": "a2", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t3", "type": "expense", "amount": 2.5, "account_id": "a1", "category_id": "sys_transfer_fee", "date": "2026-01-10", "fee_group_id": "g1"},
              {"id": "t4", "type": "expense", "amount": 1.0, "account_id": "a1", "category_id": "sys_transfer_fee", "date": "2026-01-10", "fee_group_id": "g1"}
            ]}""",
        )
        // The premise changed on 18 December 2026: the imported fee rides inside the transfer's event,
        // so the first fee row is the categorized leg of that one event and the second is still listed
        // as skipped rather than imported.
        val transfer = plan.events.single { it.kind == EventKind.TRANSFER }
        assertTrue(plan.events.none { it.kind == EventKind.TRANSFER_FEE })
        assertEquals(Money.ofMajor("2.50", Currency.EGP), transfer.legs.first { it.categoryId != null }.amount)
        assertTrue(plan.warnings.any { it.code == "transfer-extra-fees" })
        assertEquals(1, plan.preview.skippedTransactions)
    }

    @Test
    fun `orphan fee group is skipped and listed`() {
        val plan = plan(
            """{"version": 37, "accounts": [{"id": "a1", "name": "Cash", "type": "cash", "balance": 0.0, "currency": "EGP"}], "categories": [], "transactions": [
              {"id": "t9", "type": "expense", "amount": 3.0, "account_id": "a1", "category_id": "sys_transfer_fee", "date": "2026-01-10", "fee_group_id": "ghost"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "transfer-fee-orphan" })
        assertEquals(1, plan.preview.skippedTransactions)
    }
}

class ImporterGeminiR1RegressionTest {

    private val now: Instant = Instant.parse("2026-12-02T12:00:00Z")

    private fun plan(json: String): ImportPlan =
        Importer.plan(LegacyBackupParser.parse(json.toByteArray()).getOrThrow(), now)

    private val accounts = """"accounts": [{"id": "a1", "name": "Bank", "type": "bank", "balance": 0.0, "currency": "EGP"}, {"id": "a2", "name": "Wallet", "type": "wallet", "balance": 0.0, "currency": "EGP"}]"""

    @Test
    fun `self transfer group is skipped not fatal`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"id": "t1", "type": "expense", "amount": 50.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t2", "type": "income", "amount": 50.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "transfer-same-account" })
        assertEquals(2, plan.preview.skippedTransactions)
    }

    @Test
    fun `non-egp transfer group is skipped and listed`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"id": "t1", "type": "expense", "amount": 100.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "currency": "USD", "transfer_group_id": "g1"},
              {"id": "t2", "type": "income", "amount": 100.0, "account_id": "a2", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "transfer-non-egp" })
    }

    @Test
    fun `mismatched transfer pair is skipped and listed`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"id": "t1", "type": "expense", "amount": 100.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t2", "type": "income", "amount": 4850.0, "account_id": "a2", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "transfer-mismatched-amount" })
    }

    @Test
    fun `grouped rows without ids are not processed twice`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"type": "expense", "amount": 100.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"type": "income", "amount": 100.0, "account_id": "a2", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"}
            ]}""",
        )
        // Exactly one TRANSFER event; the id-less rows must not reappear as plain rows.
        assertEquals(1, plan.events.size)
        assertEquals(EventKind.TRANSFER, plan.events.single().kind)
        assertEquals(2, plan.preview.importedTransactions)
        assertEquals(0, plan.preview.skippedTransactions)
    }

    @Test
    fun `orphan fee row without id is not processed twice`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"type": "expense", "amount": 3.0, "account_id": "a1", "category_id": "sys_transfer_fee", "date": "2026-01-10", "fee_group_id": "ghost"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertTrue(plan.warnings.any { it.code == "transfer-fee-orphan" })
        assertEquals(1, plan.preview.skippedTransactions)
    }

    @Test
    fun `row with both grouping columns is skipped once and listed`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"id": "t1", "type": "expense", "amount": 10.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1", "fee_group_id": "g1"}
            ]}""",
        )
        assertEquals(0, plan.events.size)
        assertEquals(1, plan.preview.skippedTransactions)
        assertTrue(plan.warnings.any { it.code == "transfer-malformed" && it.detail.contains("both") })
    }

    @Test
    fun `replay order is chronological across transfers and plain rows`() {
        val plan = plan(
            """{"version": 37, $accounts, "categories": [], "transactions": [
              {"id": "t3", "type": "expense", "amount": 100.0, "account_id": "a1", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t4", "type": "income", "amount": 100.0, "account_id": "a2", "category_id": "sys_transfer", "date": "2026-01-10", "transfer_group_id": "g1"},
              {"id": "t1", "type": "expense", "amount": 5.0, "account_id": "a1", "category_id": "c1", "date": "2026-01-01"},
              {"id": "t2", "type": "expense", "amount": 7.0, "account_id": "a1", "category_id": "c1", "date": "2026-01-05"}
            ]}""",
        )
        assertEquals(listOf("2026-01-01", "2026-01-05", "2026-01-10"), plan.events.map { it.effectiveDate.toString() })
    }

    @Test
    fun `version zero and negative are corrupt`() {
        for (v in listOf("0", "-1")) {
            val ex = assertFailsWith<ImportException> {
                LegacyBackupParser.parse("""{"version": $v, "accounts": []}""".toByteArray()).getOrThrow()
            }
            assertIs<ImportBlock.CorruptFile>(ex.block, "version $v must be CorruptFile")
        }
    }

    @Test
    fun `non-boolean selective flag is corrupt`() {
        val ex = assertFailsWith<ImportException> {
            LegacyBackupParser.parse("""{"version": 37, "selective": 42, "accounts": []}""".toByteArray()).getOrThrow()
        }
        assertIs<ImportBlock.CorruptFile>(ex.block)
    }

    @Test
    fun `non-positive credit limit is dropped with a warning`() {
        val plan = plan(
            """{"version": 37, "accounts": [{"id": "a1", "name": "Card", "type": "credit", "balance": -50.0, "currency": "EGP", "credit_limit": -100.0}], "categories": [], "transactions": []}""",
        )
        assertEquals(null, plan.accounts.single().creditLimit)
        assertTrue(plan.warnings.any { it.code == "account-credit-limit-dropped" })
    }
}
