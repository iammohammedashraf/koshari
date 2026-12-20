package com.instinctappsv8.koshari.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import com.instinctappsv8.koshari.domain.CategoryColours
import com.instinctappsv8.koshari.domain.CategoryIcons
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The Koshari backup container (docs/03-architecture.md 3.5): one versioned
 * JSON document carrying a header (format version, database version, app
 * version, creation time, SHA-256 of the plaintext payload) and the payload,
 * either in clear or encrypted with AES-256-GCM under a key derived from the
 * user's passphrase with PBKDF2-HmacSHA256 (210k iterations; both are
 * Android-platform algorithms, no extra dependency).
 *
 * Restore contract: validate the hash FIRST, then write every row into the
 * target database in ONE transaction (a mid-way failure rolls back and leaves
 * the target untouched), then run the core-ledger integrity check on the
 * restored data. The app restores into a temporary database and only swaps
 * after this returns; the previous database is kept until the user confirms
 * (the swap itself is the app layer's file operation, not done here).
 */
object KoshariBackup {

    /**
     * Version of this container format. Restores reject anything newer.
     *
     * 2: a transfer may carry its fee as a categorized leg inside the event (the Owner's ruling of
     * 18 December 2026). A version-1 install refuses such a leg, so a file carrying one is refused
     * there rather than restored into a ledger that would reject it — the version says so instead of
     * leaving it to be discovered at the integrity check.
     *
     * 3: a budget is a history (D-094), so the container carries `budgetEntries` instead of the
     * single `budgets` row per category. A version-2 install would read the file, find no budgets in
     * it and restore a ledger with every budget silently gone, so the version is raised and an older
     * install refuses the file instead. A version-2 file still restores here: its `budgets` rows are
     * read and turned into the one entry each of them means.
     */
    const val FORMAT_VERSION = 3

    internal const val MAX_BACKUP_MB = 32
    internal const val MAX_BACKUP_BYTES = MAX_BACKUP_MB * 1024L * 1024L

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 210_000
    /** Bound on an imported iteration count: above this a crafted file would
     * keep the device in PBKDF2 for a very long time (CodeRabbit PR #11). */
    private const val MAX_KDF_ITERATIONS = 1_000_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    /**
     * Any backup failure: unreadable file, newer schema, tampered hash,
     * wrong passphrase, or data that fails the ledger integrity check.
     *
     * [passphraseRequired] marks the one case the caller can answer: the file is encrypted and no
     * passphrase was given. A screen asks for the passphrase and tries the same file again instead
     * of showing it as a plain failure.
     */
    class BackupException(
        message: String,
        cause: Throwable? = null,
        val passphraseRequired: Boolean = false,
    ) : Exception(message, cause)

    @Serializable
    data class EncryptionHeader(
        val kdf: String,
        val iterations: Int,
        val salt: String,
        val cipher: String,
        val iv: String,
    )

    /**
     * F-130: the optional record groups a selective backup may leave out.
     *
     * The ledger itself is never optional: accounts, categories, events, legs and entity versions
     * are what make a file a ledger at all, and a backup without them could not be restored or
     * checked. What can be left out is the material that sits on top of the ledger and that a user
     * may not want in a copy kept on a shared folder: debts and their settlements and corrections,
     * loan and instalment plans, expected income and its owner bindings, the trash, and card
     * statement snapshots.
     */
    enum class Group(val key: String) {
        DEBTS("debts"),
        PLANS("plans"),
        EXPECTED_INCOME("expectedIncome"),
        TRASH("trash"),
        STATEMENTS("statements"),
        BUDGETS("budgets"),
        ;

        companion object {
            val ALL: Set<Group> = entries.toSet()
            fun ofKey(key: String): Group? = entries.firstOrNull { it.key == key }
        }
    }

    @Serializable
    data class Container(
        val format: Int,
        val dbVersion: Int,
        val appVersion: String,
        val createdAtUtcMs: Long,
        val encryption: EncryptionHeader? = null,
        val payloadSha256: String,
        /**
         * F-130: present only on a selective backup, and it names the groups the file DOES carry.
         * Absent (null) means a complete backup, which is what every file written before this
         * field existed is; an empty list means the ledger alone, with no optional group at all. Restore refuses a selective file that carries data from a group it
         * does not list, so a truncated or hand-edited file cannot pass as selective.
         */
        val groups: List<String>? = null,
        /** Present when encryption is null. */
        val payload: JsonObject? = null,
        /** Base64 AES-256-GCM ciphertext of the payload JSON, present when encrypted. */
        val payloadEncrypted: String? = null,
    )

    @Serializable
    data class Payload(
        val accounts: List<AccountEntity>,
        val categories: List<CategoryEntity>,
        val events: List<LedgerEventEntity>,
        val legs: List<LedgerLegEntity>,
        val entityVersions: List<EntityVersionEntity>,
        val loans: List<LoanEntity>,
        val loanRows: List<LoanRowEntity>,
        val instalmentPlans: List<InstalmentPlanEntity>,
        val instalmentRows: List<InstalmentRowEntity>,
        /**
         * Added with database schema 3 (PR 1c). Defaulted to empty so a payload
         * written before schema 3 (no such keys) still decodes; kotlinx omits
         * empty defaults on export, so a ledger without expected income keeps the
         * exact pre-1c payload shape.
         */
        val expectedIncomes: List<ExpectedIncomeEntity> = emptyList(),
        val protectedEventOwners: List<ProtectedEventOwnerEntity> = emptyList(),
        /**
         * Added with database schema 10 (debts journey A1, F-060); defaulted so older payloads
         * still decode.
         *
         * People travel with [Group.DEBTS] rather than in a group of their own: a person exists to
         * be owed or to owe, so a copy the user asked to leave debts out of must not carry the
         * names of the people they owe either. The two are one group because they are one subject.
         */
        val persons: List<PersonEntity> = emptyList(),
        /** Added with database schema 4 (Step 2.2a); defaulted so older payloads still decode. */
        val debts: List<DebtEntity> = emptyList(),
        val debtSettlements: List<DebtSettlementEntity> = emptyList(),
        val debtCorrections: List<DebtCorrectionEntity> = emptyList(),
        /** Added with database schema 5 (Step 2.2c); defaulted so older payloads still decode. */
        val trashEntries: List<TrashEntryEntity> = emptyList(),
        val trashEntryEvents: List<TrashEntryEventEntity> = emptyList(),
        val statementMinimums: List<StatementMinimumEntity> = emptyList(),
        /** Added with database schema 8 (D-017); defaulted so older payloads still decode. */
        val issuedStatements: List<IssuedStatementEntity> = emptyList(),
        /**
         * Added with database schema 15 (D-049, F-042); defaulted so older payloads still decode.
         *
         * A file written before the storage half of D-094 carries one budget per category here. It is
         * read and turned into the one history entry it means, effective from its own start month, so
         * an older file restores into the history model without losing a limit or a month.
         */
        val budgets: List<LegacyBudgetRow> = emptyList(),
        /** Added with database schema 18 (D-094): a category's budget history, one row per entry. */
        val budgetEntries: List<BudgetEntryEntity> = emptyList(),
    )

    /**
     * One budget as a container written before the storage half of D-094 carries it: a single row per
     * category, with the limit, its currency, the roll-over flag and the month it starts at.
     */
    @Serializable
    data class LegacyBudgetRow(
        val categoryId: String,
        val limitMinor: Long,
        val currency: String,
        val rollover: Int,
        val startMonth: String,
    )

    private val json = Json { explicitNulls = false }

    /** Serializes the whole database into the versioned container. */
    fun export(
        db: KoshariDatabase,
        appVersion: String,
        createdAtUtcMs: Long,
        passphrase: CharArray? = null,
    ): String = export(db, appVersion, createdAtUtcMs, passphrase, Group.ALL)

    /**
     * F-130: serializes the ledger plus the chosen optional [groups].
     *
     * Passing [Group.ALL] writes exactly the file [export] writes, with no `groups` field, so a
     * complete backup omits the selection list. Format 3 still requires the upgraded reader.
     */
    fun export(
        db: KoshariDatabase,
        appVersion: String,
        createdAtUtcMs: Long,
        passphrase: CharArray?,
        groups: Set<Group>,
    ): String {
        require(passphrase == null || passphrase.isNotEmpty()) { "passphrase must not be empty" }
        val selective = groups != Group.ALL
        fun has(group: Group): Boolean = groups.contains(group)
        // One read transaction: every table comes from the SAME ledger state,
        // so a posting that lands mid-export cannot orphan legs in the backup.
        val payload = db.runInTransaction(java.util.concurrent.Callable {
            // F-130: once an expected income has been confirmed, its owner binding is part of the
            // ledger rather than optional material. The confirmation event is always carried, and
            // the integrity check refuses a protected income without its owner, so a file that left
            // the group out would be a file that cannot be restored. The export refuses instead of
            // writing it.
            // A pending registration counts as much as a confirmed one: a selective file that left
            // it out would restore into a device with the row gone, and nothing downstream could
            // tell that from a row the user never had (issue 119, item 11; decided by Main on the
            // Owner's behalf on 18 December 2026, recorded as D-097).
            val expectedRows = db.expectedIncomeDao().allRows()
            if (!has(Group.EXPECTED_INCOME) && expectedRows.isNotEmpty()) {
                throw BackupException(
                    "this ledger holds expected income, confirmed or still waiting to be confirmed, " +
                        "which is part of the ledger: confirm or unconfirm it first, or include " +
                        "expected income in the backup",
                )
            }
            Payload(
                accounts = db.accountDao().all(),
                categories = db.categoryDao().all(),
                events = db.eventDao().allEvents(),
                legs = db.eventDao().allLegs(),
                entityVersions = db.versionDao().all(),
                loans = if (has(Group.PLANS)) db.planDao().allLoans() else emptyList(),
                loanRows = if (has(Group.PLANS)) db.planDao().allLoanRows() else emptyList(),
                instalmentPlans = if (has(Group.PLANS)) db.planDao().allInstalmentPlans() else emptyList(),
                instalmentRows = if (has(Group.PLANS)) db.planDao().allInstalmentRows() else emptyList(),
                expectedIncomes = if (has(Group.EXPECTED_INCOME)) db.expectedIncomeDao().allRows() else emptyList(),
                protectedEventOwners = if (has(Group.EXPECTED_INCOME)) db.expectedIncomeDao().allOwners() else emptyList(),
                persons = if (has(Group.DEBTS)) db.personDao().all() else emptyList(),
                debts = if (has(Group.DEBTS)) db.debtDao().allDebts() else emptyList(),
                debtSettlements = if (has(Group.DEBTS)) db.debtDao().allSettlements() else emptyList(),
                debtCorrections = if (has(Group.DEBTS)) db.debtDao().allCorrections() else emptyList(),
                trashEntries = if (has(Group.TRASH)) db.trashDao().allEntries() else emptyList(),
                trashEntryEvents = if (has(Group.TRASH)) db.trashDao().allLinks() else emptyList(),
                statementMinimums = if (has(Group.STATEMENTS)) db.statementMinimumDao().all() else emptyList(),
                issuedStatements = if (has(Group.STATEMENTS)) db.issuedStatementDao().all() else emptyList(),
                budgetEntries = if (has(Group.BUDGETS)) db.budgetEntryDao().all() else emptyList(),
            )
        })
        // The payload string is hashed and embedded verbatim (or encrypted),
        // so what restore re-encodes is byte-identical: same Json settings,
        // declaration-ordered fields.
        val payloadText = json.encodeToString(Payload.serializer(), payload)
        val sha = sha256Hex(payloadText.toByteArray(Charsets.UTF_8))
        val container = if (passphrase == null) {
            Container(
                format = FORMAT_VERSION,
                dbVersion = KoshariDatabase.DB_VERSION,
                appVersion = appVersion,
                createdAtUtcMs = createdAtUtcMs,
                payloadSha256 = sha,
                payload = json.parseToJsonElement(payloadText) as JsonObject,
                groups = if (selective) groups.map { it.key }.sorted() else null,
            )
        } else {
            val salt = randomBytes(SALT_BYTES)
            val iv = randomBytes(IV_BYTES)
            val key = deriveKey(passphrase, salt, KDF_ITERATIONS)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val ciphertext = cipher.doFinal(payloadText.toByteArray(Charsets.UTF_8))
            Container(
                format = FORMAT_VERSION,
                dbVersion = KoshariDatabase.DB_VERSION,
                appVersion = appVersion,
                createdAtUtcMs = createdAtUtcMs,
                encryption = EncryptionHeader(
                    kdf = KDF,
                    iterations = KDF_ITERATIONS,
                    salt = Base64.getEncoder().encodeToString(salt),
                    cipher = "AES-256-GCM",
                    iv = Base64.getEncoder().encodeToString(iv),
                ),
                payloadSha256 = sha,
                payloadEncrypted = Base64.getEncoder().encodeToString(ciphertext),
                groups = if (selective) groups.map { it.key }.sorted() else null,
            )
        }
        val text = json.encodeToString(Container.serializer(), container)
        requireExportSize(text.toByteArray(Charsets.UTF_8).size.toLong())
        return text
    }

    private fun requireExportSize(bytes: Long) {
        if (bytes > MAX_BACKUP_BYTES) {
            throw BackupException("this backup exceeds $MAX_BACKUP_MB MB and was not written")
        }
    }

    /**
     * Validates and restores [jsonText] into [db] per the contract above.
     * Throws [BackupException] on any violation; on a mid-restore failure the
     * transaction rolls back and [db] is left untouched.
     */
    /**
     * True when [jsonText] is a whole container: it parses, it carries a payload in clear, and the
     * payload's own hash matches the one the container records.
     *
     * Checking that the text starts with `{` and ends with `}` is not enough, and that is what this
     * exists for: a container truncated after a nested object's closing brace still looks closed from
     * the outside. A caller deciding whether to trust a file as a backup needs the hash, because the
     * hash is the only thing in the file that says the bytes are all there.
     *
     * An encrypted container answers false here: its payload cannot be checked without the passphrase,
     * and the scheduled backup writes in clear, so nothing that reaches this is encrypted.
     */
    fun isCompleteContainer(jsonText: String): Boolean = try {
        val container = json.decodeFromString(Container.serializer(), jsonText)
        val payload = container.payload ?: return false
        if (container.encryption != null) return false
        val payloadText = json.encodeToString(JsonObject.serializer(), payload)
        sha256Hex(payloadText.toByteArray(Charsets.UTF_8)) == container.payloadSha256
    } catch (e: Exception) {
        false
    }

    fun restore(jsonText: String, passphrase: CharArray?, db: KoshariDatabase) {
        val container = try {
            json.decodeFromString(Container.serializer(), jsonText)
        } catch (e: Exception) {
            throw BackupException("unreadable backup file: not a Koshari backup container", e)
        }
        if (container.format < 1 || container.dbVersion < 1) {
            throw BackupException("invalid backup header: format and database versions start at 1")
        }
        if (container.format > FORMAT_VERSION) {
            throw BackupException(
                "backup format ${container.format} is newer than supported $FORMAT_VERSION",
            )
        }
        if (container.dbVersion > KoshariDatabase.DB_VERSION) {
            throw BackupException(
                "backup comes from database schema ${container.dbVersion}, " +
                    "newer than this app's ${KoshariDatabase.DB_VERSION}; update the app first",
            )
        }
        val payloadText = if (container.encryption == null) {
            val payload = container.payload
                ?: throw BackupException("unencrypted backup without a payload")
            json.encodeToString(JsonObject.serializer(), payload)
        } else {
            val enc = container.encryption
            if (passphrase == null) {
                throw BackupException(
                    "backup is encrypted: passphrase required",
                    passphraseRequired = true,
                )
            }
            if (enc.kdf != KDF) throw BackupException("unsupported key derivation ${enc.kdf}")
            if (enc.cipher != "AES-256-GCM") {
                throw BackupException("unsupported cipher ${enc.cipher}")
            }
            if (enc.iterations <= 0 || enc.iterations > MAX_KDF_ITERATIONS) {
                throw BackupException(
                    "unsupported iteration count ${enc.iterations} " +
                        "(must be between 1 and $MAX_KDF_ITERATIONS)",
                )
            }
            val ciphertext = container.payloadEncrypted
                ?: throw BackupException("encrypted backup without a payload")
            try {
                val key = deriveKey(
                    passphrase,
                    Base64.getDecoder().decode(enc.salt),
                    enc.iterations,
                )
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE, key,
                    GCMParameterSpec(GCM_TAG_BITS, Base64.getDecoder().decode(enc.iv)),
                )
                String(cipher.doFinal(Base64.getDecoder().decode(ciphertext)), Charsets.UTF_8)
            } catch (e: BackupException) {
                throw e
            } catch (e: Exception) {
                throw BackupException("wrong passphrase or corrupted payload", e)
            }
        }
        // The hash guards the plaintext payload: tampering with an
        // unencrypted file is caught here, and for an encrypted file this is
        // a second line behind the GCM tag.
        val actual = sha256Hex(payloadText.toByteArray(Charsets.UTF_8))
        if (actual != container.payloadSha256) {
            throw BackupException("payload hash mismatch: the backup was tampered with or corrupted")
        }
        val payload = try {
            json.decodeFromString(Payload.serializer(), payloadText)
        } catch (e: Exception) {
            throw BackupException("payload is not a valid Koshari data dump", e)
        }

        // A backup from before schema 3 cannot carry expected income or owner
        // bindings: such a file is inconsistent and is rejected, never reinterpreted.
        if (container.dbVersion < 3 && (payload.expectedIncomes.isNotEmpty() || payload.protectedEventOwners.isNotEmpty())) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries expected-income data")
        }

        if (container.dbVersion < 4 && (payload.debts.isNotEmpty() || payload.debtSettlements.isNotEmpty() || payload.debtCorrections.isNotEmpty())) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries debt data")
        }

        if (container.dbVersion < 5 && (payload.trashEntries.isNotEmpty() || payload.trashEntryEvents.isNotEmpty())) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries trash data")
        }

        if (container.dbVersion < 7 && payload.statementMinimums.isNotEmpty()) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries statement minimums")
        }

        if ((container.dbVersion < 15 && payload.budgets.isNotEmpty()) ||
            ((container.dbVersion < 18 || container.format < 3) && payload.budgetEntries.isNotEmpty()) ||
            (container.dbVersion >= 18 && payload.budgets.isNotEmpty())
        ) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries budget data")
        }

        if (container.dbVersion < 8 && payload.issuedStatements.isNotEmpty()) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries issued statements")
        }

        if (container.dbVersion < 10 && payload.persons.isNotEmpty()) {
            throw BackupException("backup claims database schema ${container.dbVersion} but carries people")
        }

        // F-130: a selective backup names the groups it carries. Every group it does not name must
        // be empty in the payload, so a file cannot quietly drop a group it claims to hold, and a
        // hand-edited file cannot pass a partial copy off as a complete one. An absent list means a
        // complete backup, which is what every file written before this field existed is.
        val declared = container.groups
        if (declared != null) {
            val carried = mutableSetOf<Group>()
            for (key in declared) {
                val group = Group.ofKey(key)
                    ?: throw BackupException("selective backup names an unknown group '$key'")
                if (!carried.add(group)) {
                    throw BackupException("selective backup lists the group '$key' twice")
                }
            }
            fun refuseIfPresent(group: Group, present: Boolean, what: String) {
                if (!carried.contains(group) && present) {
                    throw BackupException("selective backup leaves out ${group.key} but carries $what")
                }
            }
            refuseIfPresent(
                Group.DEBTS,
                payload.persons.isNotEmpty() || payload.debts.isNotEmpty() ||
                    payload.debtSettlements.isNotEmpty() || payload.debtCorrections.isNotEmpty(),
                "debt or person data",
            )
            refuseIfPresent(
                Group.PLANS,
                payload.loans.isNotEmpty() || payload.loanRows.isNotEmpty() ||
                    payload.instalmentPlans.isNotEmpty() || payload.instalmentRows.isNotEmpty(),
                "plan data",
            )
            refuseIfPresent(
                Group.EXPECTED_INCOME,
                payload.expectedIncomes.isNotEmpty() || payload.protectedEventOwners.isNotEmpty(),
                "expected-income data",
            )
            refuseIfPresent(
                Group.TRASH,
                payload.trashEntries.isNotEmpty() || payload.trashEntryEvents.isNotEmpty(),
                "trash data",
            )
            refuseIfPresent(
                Group.STATEMENTS,
                payload.statementMinimums.isNotEmpty() || payload.issuedStatements.isNotEmpty(),
                "statement data",
            )
            refuseIfPresent(
                Group.BUDGETS,
                payload.budgets.isNotEmpty() || payload.budgetEntries.isNotEmpty(),
                "budget data",
            )
        }

        // ONE transaction holding the empty-target guard, every row write AND
        // the validation: any failure rolls everything back, so a rejected
        // restore never leaves rows behind in the target database.
        db.runInTransaction {
            if (db.accountDao().count() != 0 || db.categoryDao().count() != 0 ||
                db.eventDao().count() != 0 ||
                db.expectedIncomeDao().allRows().isNotEmpty() ||
                db.expectedIncomeDao().allOwners().isNotEmpty() ||
                db.personDao().count() != 0 ||
                db.debtDao().allDebts().isNotEmpty() ||
                db.trashDao().count() != 0 ||
                db.statementMinimumDao().count() != 0 ||
                db.issuedStatementDao().count() != 0
            ) {
                throw BackupException("restore target database must be empty")
            }
            db.accountDao().upsertAll(payload.accounts)
            // The checksum proves the bytes, not that the rows are ones this app could have
            // written. A category's colour and icon are drawn by the category screen, which calls
            // luminance() on the colour and error() on an icon name it does not ship, so a file
            // carrying `colour = "not-a-colour"` or an unknown icon restored cleanly and then
            // crashed that screen. Both are refused here, before anything is written, rather than
            // discovered on the screen (issue 304, finding 4915993976).
            payload.categories.firstOrNull { entity ->
                val colour = entity.colour
                val icon = entity.icon
                (colour != null && !CategoryColours.isValid(colour)) ||
                    (icon != null && !CategoryIcons.isShipped(icon))
            }?.let { bad ->
                throw BackupException(
                    "backup carries a category this app could not have written: ${bad.id} " +
                        "colour=${bad.colour} icon=${bad.icon}",
                )
            }
            db.categoryDao().upsertAll(payload.categories)
            db.eventDao().insertEvents(payload.events)
            db.eventDao().insertLegs(payload.legs)
            db.versionDao().upsertAll(payload.entityVersions)
            db.planDao().upsertLoans(payload.loans)
            db.planDao().upsertLoanRows(payload.loanRows)
            db.planDao().upsertInstalmentPlans(payload.instalmentPlans)
            db.planDao().upsertInstalmentRows(payload.instalmentRows)
            // Rows first, then owner bindings (the owner FK needs its event, inserted above).
            // Owners use the ABORT insert: a duplicate binding fails the whole restore.
            try {
                db.expectedIncomeDao().upsertRows(payload.expectedIncomes)
                db.expectedIncomeDao().insertOwners(payload.protectedEventOwners)
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                throw BackupException("restored data failed the ledger integrity check: expected-income binding violates a constraint", e)
            }

            try {
                // People first: a debt may name one, and the load below checks the reference.
                db.personDao().upsertAll(payload.persons)
                db.debtDao().upsertDebts(payload.debts)
                db.debtDao().upsertSettlements(payload.debtSettlements)
                db.debtDao().upsertCorrections(payload.debtCorrections)
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                throw BackupException("restored data failed the ledger integrity check: debt row violates a constraint", e)
            }

            // Entry rows first, then links (the link FK needs both its entry, inserted
            // here, and its event, inserted above). ABORT inserts: a duplicate or
            // dangling link fails the whole restore.
            try {
                db.trashDao().insertEntries(payload.trashEntries)
                db.trashDao().insertLinks(payload.trashEntryEvents)
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                throw BackupException("restored data failed the ledger integrity check: trash row violates a constraint", e)
            }

            // Entered statement minimums need their account (inserted above). ABORT insert.
            // DIR-08: an issued amount is a stored fact, and the checksum proves the bytes, not the
            // range. A negative figure cannot come from this app, so the restore is refused before
            // anything is inserted and the transaction rolls back.
            payload.issuedStatements.firstOrNull { it.owedAtClosingMinor != null && it.owedAtClosingMinor < 0 }
                ?.let { bad ->
                    throw BackupException(
                        "backup carries a negative issued-statement amount for ${bad.accountId} ${bad.closingDate}",
                    )
                }
            try {
                db.statementMinimumDao().insertAll(payload.statementMinimums)
                // D-017: issued-statement snapshots restore with the ABORT insert, so a duplicate
                // (account, closing date) fails the whole restore instead of silently rewriting.
                db.issuedStatementDao().insertAll(payload.issuedStatements)
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                throw BackupException("restored data failed the ledger integrity check: a statement row violates a constraint", e)
            }

            // D-049 with D-094: budgets restore last of the optional groups, after the categories
            // they point at. The checksum proves the bytes, not that the rows are ones this app could
            // have written: a budget is only meaningful on an expense category that counts as
            // spending, with a positive limit, an EGP currency, a 0/1 flag and an ISO year-month. The
            // foreign key would accept an opening-balance category, and the budgets screen would then
            // fail on every read, so the restore refuses the file instead of installing it.
            val categoriesById = db.categoryDao().all().associateBy { it.id }
            fun checkBudgetable(categoryId: String, what: String) {
                val category = categoriesById[categoryId]
                    ?: throw BackupException(
                        "backup carries $what on a category the ledger does not have: $categoryId",
                    )
                if (category.kind != "EXPENSE" || !category.countsAsSpending) {
                    throw BackupException(
                        "backup carries $what on a category that cannot be budgeted: " +
                            "$categoryId is ${category.kind}",
                    )
                }
            }

            // A file written before this model carries one row per category; each becomes the one
            // history entry it meant, effective from its own start month. Two rows on one category
            // were never something the old app could write, so the file is refused rather than
            // merged into one history.
            val legacyCategories = mutableSetOf<String>()
            val converted = mutableListOf<BudgetEntryEntity>()
            payload.budgets.forEach { budget ->
                if (!legacyCategories.add(budget.categoryId)) {
                    throw BackupException(
                        "backup carries two budgets on the same category: ${budget.categoryId}",
                    )
                }
                checkBudgetable(budget.categoryId, "a budget")
                if (budget.limitMinor <= 0L) {
                    throw BackupException(
                        "backup carries a budget with a limit of ${budget.limitMinor} on ${budget.categoryId}",
                    )
                }
                if (budget.rollover != 0 && budget.rollover != 1) {
                    throw BackupException(
                        "backup carries a budget with rollover ${budget.rollover} on ${budget.categoryId}",
                    )
                }
                if (runCatching { java.time.YearMonth.parse(budget.startMonth) }.isFailure) {
                    throw BackupException(
                        "backup carries a budget with a start month that is not a year-month: " +
                            "${budget.startMonth} on ${budget.categoryId}",
                    )
                }
                converted += BudgetEntryEntity(
                    id = "legacy-" + budget.categoryId,
                    categoryId = budget.categoryId,
                    effectiveMonth = budget.startMonth,
                    kind = KIND_SET,
                    limitMinor = budget.limitMinor,
                    currency = budget.currency,
                    rollover = budget.rollover,
                    sequence = 0,
                )
            }
            // The history rows of this model: one entry per row, each with its own month. A `SET`
            // entry carries the figures; an `END` entry stops a budget and carries none. Two entries
            // of one category on the same month with the same sequence are a file this app cannot
            // write, because the store appends with a sequence it has never used.
            val seenIds = mutableSetOf<String>()
            val seenSequences = mutableSetOf<Pair<String, Long>>()
            payload.budgetEntries.forEach { entry ->
                if (entry.sequence < 0 ||
                    !seenSequences.add(entry.categoryId to entry.sequence)
                ) {
                    throw BackupException("backup carries an invalid or repeated budget sequence on ${entry.categoryId}")
                }
                if (!seenIds.add(entry.id)) {
                    throw BackupException("backup carries two budget entries with the same id: ${entry.id}")
                }
                checkBudgetable(entry.categoryId, "a budget entry")
                if (runCatching { java.time.YearMonth.parse(entry.effectiveMonth) }.isFailure) {
                    throw BackupException(
                        "backup carries a budget entry with a month that is not a year-month: " +
                            "${entry.effectiveMonth} on ${entry.categoryId}",
                    )
                }
                when (entry.kind) {
                    KIND_SET -> {
                        val minor = entry.limitMinor
                        if (minor == null || minor <= 0L) {
                            throw BackupException(
                                "backup carries a budget entry with a limit of $minor on ${entry.categoryId}",
                            )
                        }
                        if (entry.currency != "EGP") {
                            throw BackupException(
                                "backup carries a budget entry in ${entry.currency} on ${entry.categoryId}",
                            )
                        }
                        if (entry.rollover != 0 && entry.rollover != 1) {
                            throw BackupException(
                                "backup carries a budget entry with rollover ${entry.rollover} on ${entry.categoryId}",
                            )
                        }
                    }
                    KIND_END, KIND_CANCEL -> {
                        if (entry.limitMinor != null || entry.currency != null || entry.rollover != null) {
                            throw BackupException(
                                "backup carries a budget ${entry.kind} on ${entry.categoryId} that carries a limit",
                            )
                        }
                    }
                    else -> throw BackupException(
                        "backup carries a budget entry of unknown kind '${entry.kind}' on ${entry.categoryId}",
                    )
                }
            }
            val allEntries = converted + payload.budgetEntries
            val sameId = allEntries.groupBy { it.id }.filterValues { it.size > 1 }
            if (sameId.isNotEmpty()) {
                throw BackupException("backup carries two budget entries with the same id: ${sameId.keys.first()}")
            }
            try {
                // The sequence records precedence, not a historical value. Re-number restored entries
                // in order so a valid file cannot use up the allocator's range on the next edit.
                val ordered = allEntries.sortedWith(compareBy<BudgetEntryEntity> { it.categoryId }.thenBy { it.sequence })
                db.budgetEntryDao().insertAll(ordered.mapIndexed { index, row -> row.copy(sequence = index.toLong()) })
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                throw BackupException("restored data failed the ledger integrity check: a budget row violates a constraint", e)
            }

            // The restored data must pass the same integrity check the app
            // runs: a backup that rebuilds to broken balances (or cannot even
            // rebuild) is rejected, never swapped in. Runs inside the
            // transaction, so the reads see the uncommitted rows and a failure
            // rolls them back (Room runs nested runInTransaction blocks inline).
            val problems = try {
                val store = LedgerStore(db)
                // The same loaders the app uses: a schedule row that cannot
                // parse (e.g. a non-ISO due date) must fail HERE, never after
                // the swap.
                store.loadLoans()
                store.loadInstalmentPlans()
                store.loadExpectedIncomes()
                store.loadDebts()
                store.loadTrash()
                store.loadBudgetHistories()
                // load() also runs the ownership integrity check (I1-I4, I6): a restored
                // protected income without its owner, or any broken binding, is rejected here.
                store.readStored().integrityCheck()
            } catch (e: BackupException) {
                throw e
            } catch (e: Exception) {
                throw BackupException(
                    "restored data failed the ledger integrity check: ${e.message}", e,
                )
            }
            if (problems.isNotEmpty()) {
                throw BackupException(
                    "restored data failed the ledger integrity check: ${problems.first()}",
                )
            }
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        try {
            val bytes = SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun randomBytes(count: Int): ByteArray = ByteArray(count).also { SecureRandom().nextBytes(it) }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
