package com.instinctappsv8.koshari.backup

import android.content.Context
import android.net.Uri
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.instinctappsv8.koshari.data.ScheduledBackup
import com.instinctappsv8.koshari.settings.PrefsSettingsStore

/**
 * F-131: one scheduled backup firing.
 *
 * The settings are read here rather than carried in the request: the switch can be turned off, or the
 * folder changed or removed, while this request is already queued, and a backup that writes into a
 * folder the user has since dropped is exactly the behaviour that makes an automatic job untrustworthy.
 *
 * The result is recorded either way, so the screen can show the age of the last good backup and the
 * reason the last attempt did not produce one. A failure does not retry: a revoked permission or a
 * removed folder is not fixed by trying again in a minute, and the next scheduled run is the retry.
 *
 * The database is opened and closed inside [ScheduledBackup], because this module has no Room on its
 * classpath and a worker that opened its own would leak a connection per run.
 */
class AutoBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val store = PrefsSettingsStore(applicationContext)
        val settings = store.settings.value
        if (!settings.autoBackupEnabled || settings.autoBackupFolderUri == null) {
            // Nothing queued should outlive a switch that is off, so the chain stops here.
            AutoBackupScheduler(WorkManagerAutoBackupQueue(applicationContext)).apply(settings)
            return Result.success()
        }

        // Opening the database or building the container can throw before the runner ever runs, and the
        // runner's own catch cannot see that. Caught here so the failure is recorded and the next run is
        // still queued: one bad run must not stop scheduled backups for good.
        val outcome = try {
            ScheduledBackup(applicationContext).withContainer(appVersion()) { container ->
                AutoBackupRunner(
                    targets = { folder ->
                        DocumentTreeAutoBackupTarget(
                            ContentResolverDocumentStore(applicationContext.contentResolver, Uri.parse(folder)),
                        )
                    },
                    buildContainer = { container },
                ).run(settings)
            }
        } catch (e: Exception) {
            store.recordAutoBackupFailure(AutoBackupOutcome.Failure.BUILD_REFUSED.name)
            AutoBackupScheduler(WorkManagerAutoBackupQueue(applicationContext)).apply(store.settings.value)
            return Result.success()
        }

        when (outcome) {
            is AutoBackupOutcome.Wrote -> store.recordAutoBackupSuccess(outcome.atUtcMs)
            is AutoBackupOutcome.Failed -> store.recordAutoBackupFailure(outcome.reason.name)
            is AutoBackupOutcome.Skipped -> Unit
        }
        AutoBackupScheduler(WorkManagerAutoBackupQueue(applicationContext)).apply(store.settings.value)
        return Result.success()
    }

    private fun appVersion(): String = runCatching {
        applicationContext.packageManager
            .getPackageInfo(applicationContext.packageName, 0)
            .versionName
    }.getOrNull() ?: ""
}
