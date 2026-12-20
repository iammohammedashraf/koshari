package com.instinctappsv8.koshari.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.instinctappsv8.koshari.R
import com.instinctappsv8.koshari.backup.AutoBackupScheduler
import com.instinctappsv8.koshari.backup.AutoBackupStatus
import com.instinctappsv8.koshari.backup.WorkManagerAutoBackupQueue
import com.instinctappsv8.koshari.backup.autoBackupStatus
import com.instinctappsv8.koshari.settings.AppSettings
import com.instinctappsv8.koshari.settings.SettingsStore
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * F-131: the scheduled backup, and the one figure the threat model requires - how old the last good
 * backup is.
 *
 * The engine behind this screen was built and tested before the screen existed: the rules, the
 * schedule, the worker and the document-tree write all landed, and nothing could turn them on. This
 * is the surface, and its job is to be honest about the states that look alike from a green tick:
 * never run, ran and failed, and the folder's permission gone. [autoBackupStatus] decides which one
 * is true; this screen draws it and nothing else.
 *
 * The folder grant is read from the system every time the screen is composed, not from a flag saved
 * when the folder was picked. A persisted permission can be revoked while the app is not running -
 * that is the failure that leaves the switch on and the backups silently not happening - so the check
 * has to be live.
 */
@Composable
fun AutoBackupScreen(
    settingsStore: SettingsStore,
    onClose: () -> Unit,
    /**
     * Whether the app still holds write permission for a stored folder. The real screen asks the
     * content resolver; a test answers directly, because a Robolectric test cannot grant a document
     * tree.
     */
    folderHeld: ((String) -> Boolean)? = null,
    /** The picker, injectable for the same reason the restore picker is on the backup screen. */
    pickFolder: (((Uri?) -> Unit) -> Unit)? = null,
    /**
     * Re-arms the schedule after a change, injectable so a test does not need WorkManager. The real
     * one queues the next run; a test records that it was asked. Without this the screen would build
     * a WorkManager queue inline, which is the coupling that makes a settings screen untestable.
     */
    reschedule: ((AppSettings) -> Unit)? = null,
    nowUtcMs: () -> Long = { System.currentTimeMillis() },
) {
    val settings by settingsStore.settings.collectAsState()
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    val rearm: (AppSettings) -> Unit = reschedule ?: { next ->
        AutoBackupScheduler(WorkManagerAutoBackupQueue(context)).apply(next)
    }

    val chooseFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // The permission has to be taken before the uri is stored: a uri saved without it is a folder
        // the next run cannot write in, which is exactly the silent failure this screen exists to
        // report. If the system refuses the grant, nothing is saved.
        val taken = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.isSuccess
        if (!taken) {
            message = context.getString(R.string.auto_backup_folder_refused)
            return@rememberLauncherForActivityResult
        }
        settingsStore.setAutoBackupFolder(uri.toString())
        rearm(settings.copy(autoBackupEnabled = true, autoBackupFolderUri = uri.toString()))
        message = null
    }

    fun pick() {
        val launcher = pickFolder
        if (launcher != null) launcher { uri -> if (uri != null) chooseFolder.launch(uri) } else chooseFolder.launch(null)
    }

    val folderUri = settings.autoBackupFolderUri
    val held = folderUri != null && (folderHeld?.invoke(folderUri) ?: heldBySystem(context, folderUri))
    val status = autoBackupStatus(settings, held, nowUtcMs())

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.auto_backup_title), style = MaterialTheme.typography.headlineSmall)
            TextButton(onClick = onClose) { Text(stringResource(R.string.settings_done)) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.auto_backup_enabled), style = MaterialTheme.typography.titleMedium)
            Switch(
                checked = settings.autoBackupEnabled,
                onCheckedChange = { on ->
                    settingsStore.setAutoBackupEnabled(on)
                    rearm(settings.copy(autoBackupEnabled = on))
                },
            )
        }

        Text(stringResource(R.string.auto_backup_enabled_help), style = MaterialTheme.typography.bodyMedium)

        Button(onClick = { pick() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.auto_backup_choose_folder))
        }
        Text(
            text = folderUri?.let { stringResource(R.string.auto_backup_folder_chosen, folderLabel(it)) }
                ?: stringResource(R.string.auto_backup_folder_none),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(statusText(status), style = MaterialTheme.typography.titleMedium)
        statusDetail(status)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

        Text(stringResource(R.string.auto_backup_clear_help), style = MaterialTheme.typography.bodySmall)
    }
}

/** The status as one line. Every state says something different, and none of them is a bare tick. */
@Composable
internal fun statusText(status: AutoBackupStatus): String = when (status) {
    AutoBackupStatus.Off -> stringResource(R.string.auto_backup_status_off)
    AutoBackupStatus.NoFolder -> stringResource(R.string.auto_backup_status_no_folder)
    AutoBackupStatus.NeverRan -> stringResource(R.string.auto_backup_status_never_ran)
    is AutoBackupStatus.FolderGone -> stringResource(R.string.auto_backup_status_folder_gone)
    is AutoBackupStatus.Failed -> stringResource(R.string.auto_backup_status_failed)
    is AutoBackupStatus.Wrote -> stringResource(R.string.auto_backup_status_wrote, ageLabel(status.age))
}

/** The second line, only where there is something the person can act on. */
@Composable
internal fun statusDetail(status: AutoBackupStatus): String? = when (status) {
    is AutoBackupStatus.FolderGone -> stringResource(R.string.auto_backup_detail_folder_gone)
    is AutoBackupStatus.Failed -> stringResource(R.string.auto_backup_detail_failed, status.reason)
    else -> null
}

/** Days and hours, in the app's own words: a duration, not a date, so it needs no clock format. */
@Composable
internal fun ageLabel(age: Duration): String {
    val hours = age.toHours()
    return when {
        hours < 1 -> stringResource(R.string.auto_backup_age_minutes, age.toMinutes().coerceAtLeast(0))
        hours < 24 -> stringResource(R.string.auto_backup_age_hours, hours)
        else -> stringResource(R.string.auto_backup_age_days, TimeUnit.HOURS.toDays(hours))
    }
}

/** The last path segment of the chosen tree, which is the folder's own name and nothing more. */
internal fun folderLabel(uri: String): String =
    Uri.decode(uri).trimEnd('/').substringAfterLast('/').ifBlank { uri }

/**
 * Whether the app still holds a persisted grant for [uri], asked of the system every time.
 *
 * A persisted permission can be revoked while the app is not running, and a flag saved when the
 * folder was picked would then say the folder is fine exactly when it is not. Anything that throws
 * here answers "not held": a question the system cannot answer is not evidence of a live grant.
 */
private fun heldBySystem(context: android.content.Context, uri: String): Boolean = runCatching {
    val parsed = Uri.parse(uri)
    context.contentResolver.persistedUriPermissions.any { it.uri == parsed && it.isWritePermission }
}.getOrDefault(false)
