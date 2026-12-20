package com.instinctappsv8.koshari.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.instinctappsv8.koshari.domain.SeedDefaultCategories
import com.instinctappsv8.koshari.ledger.Account
import com.instinctappsv8.koshari.ledger.AccountKind
import com.instinctappsv8.koshari.ledger.Category
import com.instinctappsv8.koshari.ledger.CategoryKind
import com.instinctappsv8.koshari.ledger.Ledger
import com.instinctappsv8.koshari.ledger.postExpense
import com.instinctappsv8.koshari.ledger.postOpeningBalance
import com.instinctappsv8.koshari.money.Currency
import com.instinctappsv8.koshari.money.Money
import com.instinctappsv8.koshari.plans.FeeMode
import com.instinctappsv8.koshari.plans.InterestTiming
import com.instinctappsv8.koshari.plans.LoanInterest
import com.instinctappsv8.koshari.plans.createInstalmentPlan
import com.instinctappsv8.koshari.plans.disburseLoan
import com.instinctappsv8.koshari.plans.payInstalment
import com.instinctappsv8.koshari.plans.payLoan
import com.instinctappsv8.koshari.plans.recogniseInstalmentFee
import com.instinctappsv8.koshari.plans.recogniseLoanInterest
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * docs/05 4: backup round trip, corrupt file, wrong passphrase, tampered
 * hash, newer schema, interrupted restore - against real SQLite through
 * Robolectric, no emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class BackupTest {

    private val cash = Account("acc-cash", "Cash", AccountKind.CASH)
    private val card = Account("acc-card", "Card", AccountKind.CARD)
    private val valu = Account("acc-valu", "ValU", AccountKind.PAYLATER)
    private val opening = Category("cat-open", "Opening balance", CategoryKind.OPENING_BALANCE)
    private val food = Category("cat-food", "Food", CategoryKind.EXPENSE)
    private val interest = Category("cat-int", "Loan interest", CategoryKind.EXPENSE)
    private val t0: Instant = Instant.parse("2026-01-01T10:00:00Z")
    private fun tick(minutes: Long): Instant = t0.plusSeconds(minutes * 60)
    private fun egp(major: String) = Money.ofMajor(major, Currency.EGP)

    private fun newDb(): KoshariDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        KoshariDatabase::class.java,
    ).allowMainThreadQueries().build()

    /** A database holding every kind of row the app can write today. */
    private fun seeded(): KoshariDatabase {
        val db = newDb()
        val store = LedgerStore(db)
        store.saveAccounts(listOf(cash, card, valu))
        store.saveCategories(listOf(opening, food, interest))
        val ledger = Ledger(
            accounts = listOf(cash, card, valu).associateBy { it.id },
            categories = listOf(opening, food, interest).associateBy { it.id },
        )
        val openingEvent =
            ledger.postOpeningBalance(cash.id, egp("20000.00"), opening.id, LocalDate.of(2026, 1, 1), t0)
        store.saveAccounts(listOf(cash), mapOf(cash.id to openingEvent.id))
        ledger.postExpense(cash.id, food.id, egp("25.00"), LocalDate.of(2026, 1, 2), tick(1), "koshari")
        store.savePosting(ledger, fromSeqExclusive = -1)

        var loan = ledger.disburseLoan(
            loanAccountId = card.id, fundingAccountId = cash.id, interestCategoryId = interest.id,
            principal = egp("12000.00"), interest = LoanInterest.Fixed(egp("1200.00")),
            timing = InterestTiming.SPREAD_EVENLY, count = 12,
            firstDueDate = LocalDate.of(2026, 2, 1), date = LocalDate.of(2026, 1, 10),
            createdAt = tick(2),
        )
        store.savePostingWithLoan(ledger, fromSeqExclusive = 1, loan)
        loan = ledger.recogniseLoanInterest(loan, loan.rows[0].id, tick(3))
        loan = ledger.payLoan(loan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(4))
        store.savePostingWithLoan(ledger, fromSeqExclusive = 2, loan)

        var plan = ledger.createInstalmentPlan(
            paylaterAccountId = valu.id, purchaseCategoryId = food.id,
            financeChargeCategoryId = interest.id, price = egp("6000.00"),
            feeMode = FeeMode.Fixed(egp("600.00")), count = 6,
            firstDueDate = LocalDate.of(2026, 2, 1), purchaseDate = LocalDate.of(2026, 1, 5),
            createdAt = tick(5),
        )
        store.savePostingWithInstalmentPlan(ledger, fromSeqExclusive = 4, plan)
        plan = ledger.recogniseInstalmentFee(plan, plan.rows[0].id, tick(6))
        plan = ledger.payInstalment(plan, egp("1100.00"), cash.id, LocalDate.of(2026, 2, 1), tick(7))
        store.savePostingWithInstalmentPlan(ledger, fromSeqExclusive = 5, plan)
        return db
    }

    private fun KoshariDatabase.summary(): String {
        val store = LedgerStore(this)
        val ledger = store.readStored()
        return buildString {
            append(store.loadLoans().toString()).append('|')
            append(store.loadInstalmentPlans().toString()).append('|')
            append(ledger.accounts.values.sortedBy { it.id }.map { it.id to ledger.balanceOf(it.id) })
                .append('|')
            append(ledger.spendingByCategory().toSortedMap()).append('|')
            append(eventDao().maxSeq()).append('|')
            append(ledger.integrityCheck())
        }
    }

    @Test
    fun `round trip restores every row and balance - plain and encrypted`() {
        val source = seeded()
        val expected = source.summary()
        for (passphrase in listOf<CharArray?>(null, "s3cret phrase".toCharArray())) {
            val backup = KoshariBackup.export(source, appVersion = "0.1.0-phase1", createdAtUtcMs = 1L,
                passphrase = passphrase)
            if (passphrase == null) {
                assertTrue(backup.contains("\"payload\""))
            } else {
                // Nothing readable leaks: no payload object, no plaintext ids.
                assertFalse(backup.contains("\"payload\""))
                assertFalse(backup.contains("acc-cash"))
            }
            val target = newDb()
            KoshariBackup.restore(backup, passphrase, target)
            assertEquals(expected, target.summary())
            target.close()
        }
        source.close()
    }

    @Test
    fun `a corrupt file is rejected before anything is written`() {
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore("{ not a backup [[[", null, target)
        }
        assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore("{\"format\":1}", null, target)
        }
        assertEquals(0, target.accountDao().count())
        target.close()
    }

    /**
     * The container version moved to 2 when a transfer began carrying its fee as a leg of its own
     * event (D-100). A file a version-1 install wrote holds no such leg, so it still restores: the
     * version gate refuses what is newer than this build, never what is older.
     */
    @Test
    fun `a version 1 container still restores`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val older = backup.replace("\"format\":${KoshariBackup.FORMAT_VERSION}", "\"format\":1")
        val target = newDb()
        KoshariBackup.restore(older, null, target)
        assertEquals(source.accountDao().count(), target.accountDao().count())
        assertEquals(source.eventDao().count(), target.eventDao().count())
        source.close()
        target.close()
    }

    @Test
    fun `a newer backup format or database schema is rejected`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val target = newDb()
        val e1 = assertFailsWith<KoshariBackup.BackupException> {
            // The container version is read from the writer rather than written out here, so this keeps
            // testing "a newer container is refused" as the version moves.
            KoshariBackup.restore(
                backup.replace("\"format\":${KoshariBackup.FORMAT_VERSION}", "\"format\":99"),
                null,
                target,
            )
        }
        assertTrue(e1.message!!.contains("newer"))
        val e2 = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(backup.replace("\"dbVersion\":${KoshariDatabase.DB_VERSION}", "\"dbVersion\":99"), null, target)
        }
        assertTrue(e2.message!!.contains("newer"))
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }

    @Test
    fun `a tampered payload fails the hash check`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        // Flip one digit inside the plaintext payload; the header hash no longer matches.
        val tampered = backup.replaceFirst("2000000", "2000001")
        assertTrue(tampered != backup)
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(tampered, null, target)
        }
        assertTrue(e.message!!.contains("hash mismatch"))
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }

    @Test
    fun `a wrong passphrase is rejected and a missing one is reported`() {
        val source = seeded()
        val backup =
            KoshariBackup.export(source, "0.1.0-phase1", 1L, passphrase = "right horse".toCharArray())
        val target = newDb()
        val e1 = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(backup, "wrong horse".toCharArray(), target)
        }
        assertTrue(e1.message!!.contains("wrong passphrase"))
        val e2 = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(backup, null, target)
        }
        assertTrue(e2.message!!.contains("passphrase required"))
        // The screen asks for the passphrase and retries only on this one flag, so it has to be set
        // here and nowhere else: a wrong passphrase is a failure to report, not a prompt.
        assertTrue(e2.passphraseRequired, "a missing passphrase is the one failure the user can answer")
        assertFalse(e1.passphraseRequired)
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }

    @Test
    fun `an interrupted restore rolls back and leaves the target empty`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        // Rebuild the container with a duplicated event row: the hash is
        // honest about this payload, but Room's ABORT conflict policy throws
        // on the duplicate primary key half-way through the inserts.
        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val events = payload.getValue("events").jsonArray
        val dupPayload = JsonObject(payload + ("events" to JsonArray(events + events.first())))
        val dupText = json.encodeToString(JsonObject.serializer(), dupPayload)
        val dupSha = MessageDigest.getInstance("SHA-256").digest(dupText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val dupContainer = JsonObject(
            container + ("payload" to dupPayload) + ("payloadSha256" to JsonPrimitive(dupSha)),
        )
        val target = newDb()
        assertFailsWith<Exception> {
            KoshariBackup.restore(
                json.encodeToString(JsonObject.serializer(), dupContainer), null, target,
            )
        }
        // Accounts are inserted before events; zero rows proves the rollback.
        assertEquals(0, target.accountDao().count())
        assertEquals(0, target.eventDao().count())
        assertEquals(-1, target.eventDao().maxSeq())
        source.close(); target.close()
    }

    /** CodeRabbit PR #11: a schedule row that cannot parse must fail the restore, not the app later. */
    @Test
    fun `a non-ISO due date in a schedule row is rejected at restore`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val rows = payload.getValue("loanRows").jsonArray
        val first = rows.first().jsonObject
        val broken = JsonObject(first + ("dueDate" to JsonPrimitive("not-a-date")))
        val badPayload = JsonObject(payload + ("loanRows" to JsonArray(listOf(broken) + rows.drop(1))))
        val badText = json.encodeToString(JsonObject.serializer(), badPayload)
        val badSha = MessageDigest.getInstance("SHA-256").digest(badText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val badContainer = JsonObject(
            container + ("payload" to badPayload) + ("payloadSha256" to JsonPrimitive(badSha)),
        )
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(
                json.encodeToString(JsonObject.serializer(), badContainer), null, target,
            )
        }
        assertTrue(e.message!!.contains("integrity check"))
        source.close(); target.close()
    }

    /** CodeRabbit PR #11: a crafted iteration count must be rejected before PBKDF2 runs. */
    @Test
    fun `an excessive imported kdf iteration count is rejected`() {
        val source = seeded()
        val backup =
            KoshariBackup.export(source, "0.1.0-phase1", 1L, passphrase = "right horse".toCharArray())
        val crafted = backup.replace("\"iterations\":210000", "\"iterations\":2000000000")
        assertTrue(crafted != backup)
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(crafted, "right horse".toCharArray(), target)
        }
        assertTrue(e.message!!.contains("iteration count"))
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }

    @Test
    fun `restored data that fails the integrity check is rejected`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        // Honest hash over a dishonest payload: one leg's amount is doubled,
        // so the rebuilt ledger no longer balances.
        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val legs = payload.getValue("legs").jsonArray
        val first = legs.first().jsonObject
        val broken = JsonObject(
            first + ("amountMinor" to JsonPrimitive(first.getValue("amountMinor").jsonPrimitive.content.toLong() * 2)),
        )
        val badPayload = JsonObject(payload + ("legs" to JsonArray(listOf(broken) + legs.drop(1))))
        val badText = json.encodeToString(JsonObject.serializer(), badPayload)
        val badSha = MessageDigest.getInstance("SHA-256").digest(badText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val badContainer = JsonObject(
            container + ("payload" to badPayload) + ("payloadSha256" to JsonPrimitive(badSha)),
        )
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(
                json.encodeToString(JsonObject.serializer(), badContainer), null, target,
            )
        }
        assertTrue(e.message!!.contains("integrity check"))
        // The validation runs inside the write transaction: a rejected
        // restore leaves NOTHING committed in the target.
        assertEquals(0, target.accountDao().count())
        assertEquals(0, target.eventDao().count())
        assertEquals(-1, target.eventDao().maxSeq())
        source.close(); target.close()
    }

    /** FINDING-11.1: plan rows are validated as strictly as ledger legs. */
    @Test
    fun `a non-EGP loan in the payload is rejected and leaves the target empty`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val loans = payload.getValue("loans").jsonArray
        val first = loans.first().jsonObject
        val broken = JsonObject(first + ("currency" to JsonPrimitive("USD")))
        val badPayload = JsonObject(payload + ("loans" to JsonArray(listOf(broken))))
        val badText = json.encodeToString(JsonObject.serializer(), badPayload)
        val badSha = MessageDigest.getInstance("SHA-256").digest(badText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val badContainer = JsonObject(
            container + ("payload" to badPayload) + ("payloadSha256" to JsonPrimitive(badSha)),
        )
        val target = newDb()
        assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(
                json.encodeToString(JsonObject.serializer(), badContainer), null, target,
            )
        }
        assertEquals(0, target.accountDao().count())
        assertEquals(0, target.eventDao().count())
        source.close(); target.close()
    }

    /** FINDING-11.3: the encryption header is validated before any key derivation. */
    @Test
    fun `an unsupported cipher in the header is rejected`() {
        val source = seeded()
        val backup =
            KoshariBackup.export(source, "0.1.0-phase1", 1L, passphrase = "right horse".toCharArray())
        val crafted = backup.replace("AES-256-GCM", "AES-256-CBC")
        assertTrue(crafted != backup)
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(crafted, "right horse".toCharArray(), target)
        }
        assertTrue(e.message!!.contains("unsupported cipher"))
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }

    /**
     * D-037: the seeded default set cannot be duplicated by a restore.
     *
     * A first run seeds the categories, and a restore carries categories, so the question is whether
     * restoring over a seeded ledger could leave two copies of each. It cannot, and the reason is the
     * empty-target guard below: a target that holds only the seeded set is refused, so nothing merges
     * and nothing duplicates. The app-level restore swaps in a fresh file, which is empty for the same
     * reason, so neither route can pair a seeded ledger with a second set.
     */
    @Test
    fun `a target holding only the seeded default categories refuses a restore instead of duplicating them`() {
        val source = newDb()
        SeedDefaultCategories(LedgerStore(source))({ it.name })
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)

        val target = newDb()
        SeedDefaultCategories(LedgerStore(target))({ it.name })
        assertEquals(17, target.categoryDao().count())

        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(backup, null, target)
        }
        assertTrue(e.message!!.contains("must be empty"))
        assertEquals(17, target.categoryDao().count())
        source.close(); target.close()
    }

    /** FINDING-11.1: restore never merges into a non-empty database. */
    @Test
    fun `a non-empty restore target is rejected`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val target = seeded()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(backup, null, target)
        }
        assertTrue(e.message!!.contains("must be empty"))
        source.close(); target.close()
    }

    /**
     * Issue 304, finding 4915993976: the checksum proves the bytes, not that the rows are ones this
     * app could have written. A category's colour and icon are drawn by the category screen, which
     * calls luminance() on the colour and error() on an icon it does not ship, so a backup carrying
     * either restored cleanly and then crashed that screen. Both are refused before anything is
     * written.
     */
    @Test
    fun `a category with an appearance this app cannot draw is rejected at restore`() {
        val source = seeded()
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val json = Json { explicitNulls = false }

        for ((field, value) in listOf("colour" to "not-a-colour", "icon" to "missing")) {
            val container = json.parseToJsonElement(backup).jsonObject
            val payload = container.getValue("payload").jsonObject
            val rows = payload.getValue("categories").jsonArray
            val first = rows.first().jsonObject
            val broken = JsonObject(first + (field to JsonPrimitive(value)))
            val badPayload = JsonObject(payload + ("categories" to JsonArray(listOf(broken) + rows.drop(1))))
            val badText = json.encodeToString(JsonObject.serializer(), badPayload)
            val badSha = MessageDigest.getInstance("SHA-256").digest(badText.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val badContainer = JsonObject(
                container + ("payload" to badPayload) + ("payloadSha256" to JsonPrimitive(badSha)),
            )

            val target = newDb()
            val e = assertFailsWith<KoshariBackup.BackupException> {
                KoshariBackup.restore(json.encodeToString(JsonObject.serializer(), badContainer), null, target)
            }
            assertTrue(e.message!!.contains("could not have written"), "refusal names the reason: ${e.message}")
            assertEquals(0, target.categoryDao().count(), "nothing is installed for $field=$value")
            target.close()
        }
        source.close()
    }

    /** DIR-08: a negative issued amount cannot come from this app, so the restore refuses it. */
    @Test
    fun `a negative issued-statement amount is rejected at restore`() {
        val source = seeded()
        source.issuedStatementDao().insert(
            IssuedStatementEntity(card.id, "2027-01-15", 15, 5, "2027-02-05", 1L, 250000L),
        )
        val backup = KoshariBackup.export(source, "0.1.0-phase1", 1L)
        val json = Json { explicitNulls = false }
        val container = json.parseToJsonElement(backup).jsonObject
        val payload = container.getValue("payload").jsonObject
        val rows = payload.getValue("issuedStatements").jsonArray
        val first = rows.first().jsonObject
        val broken = JsonObject(first + ("owedAtClosingMinor" to JsonPrimitive(-250000L)))
        val badPayload = JsonObject(payload + ("issuedStatements" to JsonArray(listOf(broken) + rows.drop(1))))
        val badText = json.encodeToString(JsonObject.serializer(), badPayload)
        val badSha = MessageDigest.getInstance("SHA-256").digest(badText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val badContainer = JsonObject(
            container + ("payload" to badPayload) + ("payloadSha256" to JsonPrimitive(badSha)),
        )
        val target = newDb()
        val e = assertFailsWith<KoshariBackup.BackupException> {
            KoshariBackup.restore(json.encodeToString(JsonObject.serializer(), badContainer), null, target)
        }
        assertTrue(e.message!!.contains("negative"))
        assertEquals(0, target.accountDao().count())
        source.close(); target.close()
    }
}
