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
        AutoBackupRun(
            ledger = SettingsAutoBackupLedger(PrefsSettingsStore(applicationContext)),
            backup = { settings ->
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
            },
            reschedule = { settings ->
                AutoBackupScheduler(WorkManagerAutoBackupQueue(applicationContext)).apply(settings)
            },
        ).execute()
        return Result.success()
    }

    private fun appVersion(): String = runCatching {
        applicationContext.packageManager
            .getPackageInfo(applicationContext.packageName, 0)
            .versionName
    }.getOrNull() ?: ""
}
