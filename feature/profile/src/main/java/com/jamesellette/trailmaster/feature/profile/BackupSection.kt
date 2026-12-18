/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import com.jamesellette.trailmaster.core.ui.SectionHeader
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.backup.BackupCounts
import com.jamesellette.trailmaster.core.data.backup.BackupEvery
import com.jamesellette.trailmaster.core.data.backup.BackupException
import com.jamesellette.trailmaster.core.data.backup.BackupPreview
import com.jamesellette.trailmaster.core.data.backup.BackupState
import com.jamesellette.trailmaster.core.data.backup.Backups
import com.jamesellette.trailmaster.core.data.backup.RestoreResult
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.integration.locator.Account
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.sync.CloudSync
import com.jamesellette.trailmaster.core.integration.sync.PhotoBackup
import com.jamesellette.trailmaster.core.integration.sync.PhotoBackupState
import com.jamesellette.trailmaster.core.integration.sync.SyncState
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val BACKUP_NOW_TAG = "backup:now"
const val BACKUP_FOLDER_TAG = "backup:folder"
const val BACKUP_FILE_TAG = "backup:file"
const val BACKUP_RESTORE_TAG = "backup:restore"
const val SYNC_SWITCH_TAG = "sync:switch"
const val SYNC_NOW_TAG = "sync:now"
const val SYNC_WAITING_TAG = "sync:waiting"
const val PHOTO_BACKUP_SWITCH_TAG = "photo-backup:switch"
const val PHOTO_BACKUP_MOBILE_TAG = "photo-backup:mobile"
const val PHOTO_BACKUP_NOW_TAG = "photo-backup:now"
const val PHOTO_BACKUP_PRO_TAG = "photo-backup:pro"
fun backupEveryTag(every: BackupEvery) = "backup:every:${every.name}"

/** What the backup page is doing, and how it ended. */
sealed interface BackupWork {
    data object Idle : BackupWork
    data object Busy : BackupWork
    data class Done(val counts: BackupCounts) : BackupWork
    data class Restored(val result: RestoreResult) : BackupWork
    data class Preview(val uri: Uri, val preview: BackupPreview) : BackupWork
    data class Failed(val message: String?) : BackupWork
}

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backups: Backups,
    private val sync: CloudSync,
    account: AccountRepository,
    private val photoBackup: PhotoBackup,
    entitlements: EntitlementRepository,
) : ViewModel() {
    val backup: StateFlow<BackupState> = backups.state
    val syncState: StateFlow<SyncState> = sync.state
    val account: StateFlow<Account?> = account.account
    val syncAvailable: Boolean = sync.available

    // Session W3: photo backup (Pro).
    val photos: StateFlow<PhotoBackupState> = photoBackup.state
    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), entitlements.tier.value == AccessTier.PRO)
    val photoTotal: StateFlow<Int> = photoBackup.observeTotal().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
    val photoBackedUp: StateFlow<Int> = photoBackup.observeBackedUp().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setPhotoBackup(on: Boolean) = photoBackup.setOn(on)

    fun setPhotoMobileData(allowed: Boolean) = photoBackup.setMobileData(allowed)

    fun backUpPhotosNow() {
        viewModelScope.launch { runCatching { photoBackup.runNow() } }
    }

    fun deletePhotosFromAccount() {
        viewModelScope.launch { runCatching { photoBackup.deleteFromAccount() }.onFailure { _work.value = BackupWork.Failed(it.message) } }
    }

    private val _work = MutableStateFlow<BackupWork>(BackupWork.Idle)
    val work: StateFlow<BackupWork> = _work.asStateFlow()

    fun setFolder(tree: Uri, thenBackUp: Boolean) {
        runCatching { backups.setFolder(tree) }.onFailure { _work.value = BackupWork.Failed(it.message); return }
        if (thenBackUp) backUpNow()
    }

    fun setEvery(every: BackupEvery) = backups.setEvery(every)

    fun backUpNow() = run { BackupWork.Done(backups.backUpToFolder()) }

    fun writeFile(uri: Uri, open: (Uri) -> java.io.OutputStream?) = run {
        val counts = open(uri)?.use { backups.writeTo(it) } ?: throw BackupException("Couldn't write the file")
        BackupWork.Done(counts)
    }

    fun preview(uri: Uri) = run { BackupWork.Preview(uri, backups.preview(uri)) }

    fun restore(uri: Uri) = run { BackupWork.Restored(backups.restore(uri)) }

    fun dismiss() {
        _work.value = BackupWork.Idle
    }

    fun setSync(on: Boolean) = sync.setOn(on)

    fun syncNow() {
        viewModelScope.launch { runCatching { sync.syncNow() } }
    }

    fun deleteFromAccount() {
        viewModelScope.launch { runCatching { sync.deleteFromAccount() }.onFailure { _work.value = BackupWork.Failed(it.message) } }
    }

    private fun run(block: suspend () -> BackupWork) {
        if (_work.value == BackupWork.Busy) return
        _work.value = BackupWork.Busy
        viewModelScope.launch {
            _work.value = try {
                block()
            } catch (e: Exception) {
                BackupWork.Failed(e.message)
            }
        }
    }
}

/** Settings → Backup and sync (Session 23E). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupSettings(onAccount: () -> Unit, viewModel: BackupViewModel = hiltViewModel()) {
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    val sync by viewModel.syncState.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val work by viewModel.work.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var backUpAfterPick by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmPhotoDelete by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) viewModel.setFolder(tree, backUpAfterPick)
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Backups.MIME)) { uri ->
        if (uri != null) viewModel.writeFile(uri) { context.contentResolver.openOutputStream(it, "w") }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.preview(uri)
    }
    val busy = work == BackupWork.Busy
    val dates = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }

    // --- Backup -------------------------------------------------------------------------------------------------
    SectionHeader(stringResource(R.string.backup_section))
    Note(stringResource(R.string.backup_intro))
    Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(
            backup.folderName?.let { stringResource(R.string.backup_folder, it) } ?: stringResource(R.string.backup_no_folder),
            style = MaterialTheme.typography.bodyMedium,
        )
        backup.lastAt?.let { at ->
            Text(
                if (backup.lastError == null) stringResource(R.string.backup_last, dates.format(at)) else stringResource(R.string.backup_last_failed, dates.format(at), backup.lastError.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
                color = if (backup.lastError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FilledTonalButton(
                onClick = {
                    if (backup.folder == null) {
                        backUpAfterPick = true
                        pickFolder.launch(null)
                    } else viewModel.backUpNow()
                },
                enabled = !busy,
                modifier = Modifier.testTag(BACKUP_NOW_TAG),
            ) { Text(stringResource(R.string.backup_now)) }
            OutlinedButton(onClick = { backUpAfterPick = false; pickFolder.launch(backup.folder) }, enabled = !busy, modifier = Modifier.testTag(BACKUP_FOLDER_TAG)) {
                Text(stringResource(if (backup.folder == null) R.string.backup_choose_folder else R.string.backup_change_folder))
            }
            OutlinedButton(onClick = { saveFile.launch(Backups.fileName(Instant.now())) }, enabled = !busy, modifier = Modifier.testTag(BACKUP_FILE_TAG)) {
                Text(stringResource(R.string.backup_to_file))
            }
        }
        Text(stringResource(R.string.backup_automatic), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            BackupEvery.entries.forEach { e ->
                FilterChip(
                    selected = backup.every == e,
                    onClick = {
                        if (e != BackupEvery.OFF && backup.folder == null) {
                            backUpAfterPick = false
                            pickFolder.launch(null)
                        }
                        viewModel.setEvery(e)
                    },
                    label = { Text(stringResource(everyLabel(e))) },
                    modifier = Modifier.testTag(backupEveryTag(e)),
                )
            }
        }
        if (backup.every != BackupEvery.OFF) {
            Text(pluralStringResource(R.plurals.backup_keeps, Backups.KEEP, Backups.KEEP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = { openFile.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, enabled = !busy, modifier = Modifier.testTag(BACKUP_RESTORE_TAG)) {
            Text(stringResource(R.string.backup_restore))
        }
        if (busy) CircularProgressIndicator(Modifier.padding(Spacing.xs))
    }
    Note(stringResource(R.string.backup_contents))
    Note(stringResource(R.string.backup_restore_rules))

    // --- Sync ---------------------------------------------------------------------------------------------------
    if (viewModel.syncAvailable) {
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s))
        SectionHeader(stringResource(R.string.sync_section))
        Note(stringResource(R.string.sync_intro))
        if (account == null) {
            OutlinedButton(onClick = onAccount, modifier = Modifier.padding(horizontal = Spacing.l)) { Text(stringResource(R.string.sync_sign_in)) }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.sync_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = sync.on, onCheckedChange = viewModel::setSync, modifier = Modifier.testTag(SYNC_SWITCH_TAG))
            }
            Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                val status = when {
                    sync.running -> stringResource(R.string.sync_running)
                    sync.lastError != null -> stringResource(syncError(sync.lastError!!))
                    sync.lastAt != null -> stringResource(R.string.sync_last, dates.format(sync.lastAt), sync.received, sync.sent)
                    else -> null
                }
                status?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = if (sync.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (sync.on && sync.waiting > 0) {
                    Text(
                        pluralStringResource(R.plurals.sync_waiting, sync.waiting, sync.waiting, sync.freeLimit),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag(SYNC_WAITING_TAG),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    if (sync.on) FilledTonalButton(onClick = viewModel::syncNow, enabled = !sync.running, modifier = Modifier.testTag(SYNC_NOW_TAG)) { Text(stringResource(R.string.sync_now)) }
                    TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.sync_delete)) }
                }
            }
            PhotoBackupSettings(viewModel, syncOn = sync.on, onDelete = { confirmPhotoDelete = true })
        }
    }

    // --- Results ------------------------------------------------------------------------------------------------
    when (val w = work) {
        is BackupWork.Done -> ResultDialog(stringResource(R.string.backup_done_title), countsText(w.counts, R.string.backup_done_empty), viewModel::dismiss)
        is BackupWork.Restored -> {
            val body = buildString {
                append(countsText(w.result.added, R.string.restore_nothing_new))
                if (w.result.merged > 0) append("\n\n").append(pluralStringResource(R.plurals.restore_merged, w.result.merged, w.result.merged))
                if (w.result.alreadyHere > 0) append("\n\n").append(pluralStringResource(R.plurals.restore_already_here, w.result.alreadyHere, w.result.alreadyHere))
            }
            ResultDialog(stringResource(R.string.restore_done_title), body, viewModel::dismiss)
        }
        is BackupWork.Failed -> ResultDialog(stringResource(R.string.backup_failed_title), w.message ?: stringResource(R.string.backup_failed_body), viewModel::dismiss)
        is BackupWork.Preview -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.restore_title)) },
            text = {
                Text(
                    listOfNotNull(
                        w.preview.created?.let { stringResource(R.string.restore_made, dates.format(it)) },
                        countsText(w.preview.counts, R.string.restore_empty),
                        stringResource(R.string.restore_explain),
                    ).joinToString("\n\n"),
                )
            },
            confirmButton = { TextButton(onClick = { viewModel.restore(w.uri) }, enabled = w.preview.counts.total > 0) { Text(stringResource(R.string.restore_go)) } },
            dismissButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.restore_cancel)) } },
        )
        else -> Unit
    }
    if (confirmPhotoDelete) {
        AlertDialog(
            onDismissRequest = { confirmPhotoDelete = false },
            title = { Text(stringResource(R.string.photo_backup_delete_title)) },
            text = { Text(stringResource(R.string.photo_backup_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmPhotoDelete = false; viewModel.deletePhotosFromAccount() }) { Text(stringResource(R.string.sync_delete_go)) } },
            dismissButton = { TextButton(onClick = { confirmPhotoDelete = false }) { Text(stringResource(R.string.restore_cancel)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.sync_delete_title)) },
            text = { Text(stringResource(R.string.sync_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.deleteFromAccount() }) { Text(stringResource(R.string.sync_delete_go)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.restore_cancel)) } },
        )
    }
}

/** Settings → Backup and sync → Photo backup (Session W3, Pro), under sync, which it needs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoBackupSettings(viewModel: BackupViewModel, syncOn: Boolean, onDelete: () -> Unit) {
    val state by viewModel.photos.collectAsStateWithLifecycle()
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    val total by viewModel.photoTotal.collectAsStateWithLifecycle()
    val backedUp by viewModel.photoBackedUp.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val dates = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }

    HorizontalDivider(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s))
    SectionHeader(stringResource(R.string.photo_backup_section))
    Note(stringResource(R.string.photo_backup_intro))
    if (!pro) {
        Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag(PHOTO_BACKUP_PRO_TAG),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.photo_backup_pro_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.photo_backup_pro_text), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.photo_backup_pro_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // A member whose Pro ended can still take their photos off the account.
        if (state.usedBytes > 0) TextButton(onClick = onDelete, modifier = Modifier.padding(horizontal = Spacing.s)) { Text(stringResource(R.string.photo_backup_delete)) }
        return
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.photo_backup_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = state.on, onCheckedChange = viewModel::setPhotoBackup, enabled = syncOn || state.on, modifier = Modifier.testTag(PHOTO_BACKUP_SWITCH_TAG))
    }
    if (!syncOn) {
        Note(stringResource(R.string.photo_backup_needs_sync))
        return
    }
    if (!state.on) return
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.photo_backup_mobile), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = state.mobileData, onCheckedChange = viewModel::setPhotoMobileData, modifier = Modifier.testTag(PHOTO_BACKUP_MOBILE_TAG))
    }
    Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(pluralStringResource(R.plurals.photo_backup_count, total, backedUp, total), style = MaterialTheme.typography.bodyMedium)
        val used = android.text.format.Formatter.formatShortFileSize(context, state.usedBytes)
        val cap = android.text.format.Formatter.formatShortFileSize(context, state.capBytes)
        Text(stringResource(R.string.photo_backup_used, used, cap), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(progress = { (state.usedBytes.toFloat() / state.capBytes).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        val status = when {
            state.running -> stringResource(R.string.photo_backup_running)
            state.waitingForWifi -> stringResource(R.string.photo_backup_waiting_wifi)
            state.lastError != null -> stringResource(photoError(state.lastError!!))
            state.full -> stringResource(R.string.photo_backup_full)
            state.lastAt != null -> stringResource(R.string.photo_backup_last, dates.format(state.lastAt), state.received, state.sent)
            else -> null
        }
        status?.let {
            val bad = state.lastError != null || state.full
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FilledTonalButton(onClick = viewModel::backUpPhotosNow, enabled = !state.running, modifier = Modifier.testTag(PHOTO_BACKUP_NOW_TAG)) {
                Text(stringResource(R.string.photo_backup_now))
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.photo_backup_delete)) }
        }
    }
}

private fun photoError(reason: LocatorException.Reason) = when (reason) {
    LocatorException.Reason.OFFLINE -> R.string.photo_backup_error_offline
    LocatorException.Reason.SIGNED_OUT -> R.string.sync_error_signed_out
    LocatorException.Reason.REFUSED -> R.string.photo_backup_error_pro
    else -> R.string.photo_backup_error_server
}

@Composable
private fun ResultDialog(title: String, body: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.backup_ok)) } },
    )
}

/** "3 routes, 12 hikes, 4 places, 2 saved trails, 1 collection", or [empty]. */
@Composable
private fun countsText(counts: BackupCounts, empty: Int): String {
    val parts = listOf(
        ItemKind.ROUTE to R.plurals.backup_routes,
        ItemKind.RECORDING to R.plurals.backup_hikes,
        ItemKind.PLACE to R.plurals.backup_places,
        ItemKind.TRAIL to R.plurals.backup_trails,
        ItemKind.COLLECTION to R.plurals.backup_collections,
    ).mapNotNull { (kind, res) -> counts[kind].takeIf { it > 0 }?.let { pluralStringResource(res, it, it) } }
    return if (parts.isEmpty()) stringResource(empty) else parts.joinToString(", ")
}

private fun everyLabel(e: BackupEvery) = when (e) {
    BackupEvery.OFF -> R.string.backup_every_off
    BackupEvery.DAILY -> R.string.backup_every_daily
    BackupEvery.WEEKLY -> R.string.backup_every_weekly
}

private fun syncError(reason: LocatorException.Reason) = when (reason) {
    LocatorException.Reason.OFFLINE -> R.string.sync_error_offline
    LocatorException.Reason.SIGNED_OUT -> R.string.sync_error_signed_out
    else -> R.string.sync_error_server
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.l))
}
