package com.instinctappsv8.koshari.importer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Parsing and validation of an Expensy backup file (docs/03-architecture.md 3.4).
 *
 * Plain format (Expensy `AppDatabase.exportAll`): one JSON object keyed by table
 * name, each value a list of row objects, plus `version` (schema version int),
 * `settings` and `exported_at`. A `selective: true` flag marks a partial export.
 *
 * Encrypted format (Expensy `BackupEncryptionService`, magic EXPENSY_ENC_V1):
 * [14-byte ASCII magic][16-byte salt][12-byte nonce][ciphertext + 16-byte GCM tag],
 * AES-256-GCM with a PBKDF2-HmacSHA256 key (100,000 iterations, 256 bits).
 *
 * The import is blocked when the file is corrupt, comes from a newer schema, is
 * a selective (partial) export, or the passphrase is missing or wrong.
 */
sealed interface ImportBlock {
    val message: String

    /** Not JSON, not the expected object shape, or truncated/undecodable bytes. */
    data class CorruptFile(override val message: String) : ImportBlock

    /** `version` is above the newest schema this importer understands. */
    data class NewerSchema(val version: Int, val supported: Int) : ImportBlock {
        override val message: String =
            "backup schema $version is newer than the supported schema $supported"
    }

    /** A `selective: true` export is partial; importing it would skew balances. */
    data object SelectiveBackup : ImportBlock {
        override val message: String =
            "this is a selective (partial) Expensy export; import needs a full backup"
    }

    /** The file is EXPENSY_ENC_V1 encrypted and no passphrase was given. */
    data object PassphraseRequired : ImportBlock {
        override val message: String = "the backup is encrypted; a passphrase is required"
    }

    /** GCM authentication failed: wrong passphrase or tampered ciphertext. */
    data object WrongPassphrase : ImportBlock {
        override val message: String = "wrong passphrase or the file was tampered with"
    }
}

/** Newest Expensy schema version this importer was written against. */
const val EXPENSY_SCHEMA_VERSION = 37

private const val ENC_MAGIC = "EXPENSY_ENC_V1"
private const val ENC_SALT_BYTES = 16
private const val ENC_NONCE_BYTES = 12
private const val ENC_TAG_BITS = 128
private const val PBKDF2_ITERATIONS = 100_000
private const val KEY_BITS = 256

/** A validated Expensy backup: raw table rows plus header fields. */
data class ExpensyBackup(
    val version: Int,
    val tables: Map<String, List<JsonObject>>,
    val settings: JsonObject?,
) {
    fun rows(table: String): List<JsonObject> = tables[table] ?: emptyList()
}

object ExpensyBackupParser {

    private val json = Json { ignoreUnknownKeys = true }

    fun isEncrypted(bytes: ByteArray): Boolean {
        val magic = ENC_MAGIC.toByteArray(Charsets.US_ASCII)
        return bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }
    }

    /** Parse a backup file, or report why the import is blocked. */
    fun parse(bytes: ByteArray, passphrase: String? = null): Result<ExpensyBackup> = runCatching {
        val plain: ByteArray = if (isEncrypted(bytes)) {
            if (passphrase.isNullOrEmpty()) return Result.failure(
                ImportException(ImportBlock.PassphraseRequired),
            )
            decrypt(bytes, passphrase)
        } else {
            bytes
        }
        val text = plain.toString(Charsets.UTF_8)
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            return Result.failure(ImportException(ImportBlock.CorruptFile("not valid JSON: ${e.message}")))
        }
        if (root !is JsonObject) {
            return Result.failure(ImportException(ImportBlock.CorruptFile("top level is not a JSON object")))
        }
        val selectiveEl = root["selective"]
        if (selectiveEl != null && selectiveEl !is JsonPrimitive) {
            return Result.failure(ImportException(ImportBlock.CorruptFile("'selective' is not a primitive")))
        }
        val selectivePrim = selectiveEl as? JsonPrimitive
        if (selectivePrim != null && selectivePrim.booleanOrNull == null && selectivePrim.content != "null") {
            // A present but non-boolean flag (42, "yes", ...) is corrupt, not false.
            return Result.failure(ImportException(ImportBlock.CorruptFile("'selective' is not a boolean")))
        }
        if (selectivePrim?.booleanOrNull == true) {
            return Result.failure(ImportException(ImportBlock.SelectiveBackup))
        }
        // A missing version means a pre-versioning backup; the old app treats it as 1.
        // A present but non-integer version is corrupt, not "version 1" (a value such
        // as 3000000000 or 38.0 must not slip past the newer-schema check).
        val versionEl = root["version"]
        val version = when {
            versionEl == null -> 1
            versionEl !is JsonPrimitive ->
                return Result.failure(ImportException(ImportBlock.CorruptFile("'version' is not a primitive")))
            // Only a real JSON integer is a version; a numeric string is not.
            else -> if (versionEl.isString) {
                return Result.failure(ImportException(ImportBlock.CorruptFile("'version' is not an integer")))
            } else {
                versionEl.intOrNull
                    ?: return Result.failure(ImportException(ImportBlock.CorruptFile("'version' is not an integer")))
            }
        }
        if (version <= 0) {
            return Result.failure(ImportException(ImportBlock.CorruptFile("'version' must be positive, got $version")))
        }
        if (version > EXPENSY_SCHEMA_VERSION) {
            return Result.failure(
                ImportException(ImportBlock.NewerSchema(version, EXPENSY_SCHEMA_VERSION)),
            )
        }
        val tables = mutableMapOf<String, List<JsonObject>>()
        for ((key, value) in root) {
            if (value !is JsonArray) continue
            val rows = value.filterIsInstance<JsonObject>()
            if (rows.size != value.size) {
                return Result.failure(
                    ImportException(ImportBlock.CorruptFile("table '$key' contains a non-object row")),
                )
            }
            tables[key] = rows
        }
        ExpensyBackup(
            version = version,
            tables = tables,
            settings = root["settings"] as? JsonObject,
        )
    }

    private fun decrypt(bytes: ByteArray, passphrase: String): ByteArray {
        val magic = ENC_MAGIC.toByteArray(Charsets.US_ASCII)
        val headerLen = magic.size
        if (bytes.size < headerLen + ENC_SALT_BYTES + ENC_NONCE_BYTES + ENC_TAG_BITS / 8) {
            throw ImportException(ImportBlock.CorruptFile("encrypted file is truncated"))
        }
        val salt = bytes.copyOfRange(headerLen, headerLen + ENC_SALT_BYTES)
        val nonce = bytes.copyOfRange(headerLen + ENC_SALT_BYTES, headerLen + ENC_SALT_BYTES + ENC_NONCE_BYTES)
        val ciphertext = bytes.copyOfRange(headerLen + ENC_SALT_BYTES + ENC_NONCE_BYTES, bytes.size)
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(ENC_TAG_BITS, nonce))
            cipher.doFinal(ciphertext)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw ImportException(ImportBlock.WrongPassphrase)
        } catch (e: java.security.GeneralSecurityException) {
            throw ImportException(ImportBlock.CorruptFile("cannot decrypt: ${e.message}"))
        }
    }
}

/** Failure carrying the [ImportBlock] reason the import was blocked with. */
class ImportException(val block: ImportBlock) : Exception(block.message)
