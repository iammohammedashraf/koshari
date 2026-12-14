package com.instinctappsv8.koshari.backup

import com.instinctappsv8.koshari.data.TransitionInProgressException
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.SettingsStore

/**
 * F-131: what one firing of the worker does, with the phone taken out of it.
 *
 * The worker's own body cannot be reached by a test: constructing a `Worker` needs a `Context` and
 * `WorkerParameters`, and the failure that matters here happens before any of that machinery is
 * interesting. Opening the database or building the container throws outside the runner's catch, and
 * that is precisely the case a test has to drive, so the run lives here and takes its three
 * collaborators as arguments.
 *
 * The rule the class exists to hold: a container that refuses is recorded and the next run is still
 * queued. One bad run must not stop scheduled backups for good.
 */
interface AutoBackupLedger {
    fun settings(): AppSettings
    fun recordSuccess(atUtcMs: Long)
    fun recordFailure(reason: String)
}

/** The ledger the worker uses: the real settings store, read fresh on every call. */
class SettingsAutoBackupLedger(private val store: SettingsStore) : AutoBackupLedger {
    override fun settings(): AppSettings = store.settings.value
    override fun recordSuccess(atUtcMs: Long) = store.recordAutoBackupSuccess(atUtcMs)
    override fun recordFailure(reason: String) = store.recordAutoBackupFailure(reason)
}

class AutoBackupRun(
    private val ledger: AutoBackupLedger,
    private val backup: (AppSettings) -> AutoBackupOutcome,
    private val reschedule: (AppSettings) -> Unit,
) {
    fun execute() {
        // Read here rather than carried in the request: the switch can be turned off, or the folder
        // changed or removed, while this request is already queued.
        val settings = ledger.settings()
        if (!settings.autoBackupEnabled || settings.autoBackupFolderUri == null) {
            // Nothing queued should outlive a switch that is off, so the chain stops here.
            reschedule(settings)
            return
        }

        val outcome = try {
            backup(settings)
        } catch (e: TransitionInProgressException) {
            // A restore or an undo owns the files, so no backup was taken and none should have been.
            // That is not a failure to show: nothing was written and nothing is wrong.
            reschedule(ledger.settings())
            return
        } catch (e: Exception) {
            // Recorded, and the next run queued from the settings as they are now: the failure may
            // have been the folder, and the user may have changed it in the meantime.
            ledger.recordFailure(AutoBackupOutcome.Failure.BUILD_REFUSED.name)
            reschedule(ledger.settings())
            return
        }

        when (outcome) {
            is AutoBackupOutcome.Wrote -> ledger.recordSuccess(outcome.atUtcMs)
            is AutoBackupOutcome.Failed -> ledger.recordFailure(outcome.reason.name)
            is AutoBackupOutcome.Skipped -> Unit
        }
        reschedule(ledger.settings())
    }
}
