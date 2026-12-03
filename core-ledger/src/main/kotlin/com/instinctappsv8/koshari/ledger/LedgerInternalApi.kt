package com.instinctappsv8.koshari.ledger

/**
 * Marks the ledger calls that record or verify the row state the ledger
 * issued for a loan or instalment plan. Only the plan posting code may use
 * them; application code must go through the plan functions.
 */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR, message = "Ledger-internal entity binding API")
@Retention(AnnotationRetention.BINARY)
annotation class LedgerInternalApi
