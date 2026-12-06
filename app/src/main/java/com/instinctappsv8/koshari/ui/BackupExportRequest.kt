package com.instinctappsv8.koshari.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.instinctappsv8.koshari.R

/**
 * F-130: what the user asked the export that is waiting on the document picker to write.
 *
 * The shape and the passphrase are kept apart on purpose. The shape is not a secret, so it lives in
 * saved state and survives the screen being recreated. The passphrase is a secret, and saved state is
 * written to disk by the system, so it lives only in memory. A screen that comes back from recreation
 * therefore still knows an encrypted backup was asked for and no longer has the passphrase, and
 * [decideExport] refuses: a backup the user asked to be encrypted is never quietly written in clear.
 */
internal enum class ExportShape(val key: String) {
    ENCRYPTED("encrypted"),
    CLEAR("clear"),
    ;

    companion object {
        fun ofKey(key: String?): ExportShape? = entries.firstOrNull { it.key == key }
    }
}

/** What the picker result does: writes the file, or writes nothing and says why. */
internal sealed interface ExportDecision {
    /** Write the file. A null passphrase is a clear backup, which the user asked for. */
    class Write(val passphrase: CharArray?) : ExportDecision

    /** Write nothing. [messageRes] is what the screen says instead of claiming a backup was saved. */
    class Abort(val messageRes: Int) : ExportDecision
}

/**
 * The decision for a picker result.
 *
 * There is no fallback to a clear file. An encrypted export whose passphrase is gone, and a picker
 * result with no recorded intent at all, are both refusals: the ledger is not written anywhere the
 * user did not ask for it to be written.
 */
internal fun decideExport(shape: ExportShape?, passphrase: String): ExportDecision = when (shape) {
    ExportShape.ENCRYPTED ->
        if (passphrase.isEmpty()) {
            ExportDecision.Abort(R.string.backup_passphrase_lost)
        } else {
            ExportDecision.Write(passphrase.toCharArray())
        }

    ExportShape.CLEAR -> ExportDecision.Write(null)
    null -> ExportDecision.Abort(R.string.backup_export_lost)
}

/**
 * What a picker result does, in one place.
 *
 * The screen's callback is a call to this and nothing else, so there is no route from a picked file
 * to a write that skips the decision: a recreated screen with an encrypted intent and no passphrase
 * reaches [ExportDecision.Abort] here, whichever screen state the recreation left behind.
 */
internal fun onExportPicked(
    uri: Uri?,
    shape: ExportShape?,
    passphrase: String,
    write: (Uri, CharArray?) -> Unit,
    abort: (Int) -> Unit,
) {
    if (uri == null) return
    when (val decision = decideExport(shape, passphrase)) {
        is ExportDecision.Abort -> abort(decision.messageRes)
        is ExportDecision.Write -> write(uri, decision.passphrase)
    }
}

/**
 * The shape of the export in flight, in saved state because it is not a secret.
 *
 * An empty string means no export is in flight, so the value is always saveable without a null case.
 */
@Composable
internal fun rememberExportShape(): MutableState<String> = rememberSaveable { mutableStateOf("") }
