package com.instinctappsv8.koshari.ui

import com.instinctappsv8.koshari.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-130: the decision a document-picker result makes, which is the one place a backup can be written
 * in a shape the user did not ask for.
 *
 * The case that matters is the third one: an encrypted export whose passphrase did not survive the
 * screen being recreated. The passphrase is a secret and is deliberately not in saved state, so the
 * screen comes back knowing it asked for encryption and without the passphrase, and the only
 * acceptable answer is to write nothing.
 */
class BackupExportRequestTest {

    @Test
    fun `an encrypted export writes with the passphrase the user typed`() {
        val decision = decideExport(ExportShape.ENCRYPTED, "correct horse battery")
        assertTrue(decision is ExportDecision.Write)
        assertEquals(
            "correct horse battery",
            String((decision as ExportDecision.Write).passphrase!!),
        )
    }

    @Test
    fun `an encrypted export whose passphrase was lost after recreation writes nothing`() {
        val decision = decideExport(ExportShape.ENCRYPTED, "")
        assertTrue(decision is ExportDecision.Abort)
        assertEquals(
            R.string.backup_passphrase_lost,
            (decision as ExportDecision.Abort).messageRes,
        )
    }

    @Test
    fun `a clear export writes without a passphrase, because that is what was asked for`() {
        val decision = decideExport(ExportShape.CLEAR, "")
        assertTrue(decision is ExportDecision.Write)
        assertNull((decision as ExportDecision.Write).passphrase)
    }

    @Test
    fun `a picker result with no recorded intent writes nothing`() {
        val decision = decideExport(null, "a passphrase the user typed")
        assertTrue(decision is ExportDecision.Abort)
        assertEquals(R.string.backup_export_lost, (decision as ExportDecision.Abort).messageRes)
    }
}
