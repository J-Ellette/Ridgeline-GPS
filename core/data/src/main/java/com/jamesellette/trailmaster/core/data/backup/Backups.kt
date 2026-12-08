/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.backup

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.model.ItemKind
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** How often the automatic backup runs. */
enum class BackupEvery { OFF, DAILY, WEEKLY }

/** The backup settings and how the last one went. */
data class BackupState(
    /** The folder the user picked (a document tree), or null. */
    val folder: Uri? = null,
    val folderName: String? = null,
    val every: BackupEvery = BackupEvery.OFF,
    val lastAt: Instant? = null,
    /** Why the last backup failed; null when it worked. */
    val lastError: String? = null,
)

/** How many of each kind a backup holds (or a restore added). */
data class BackupCounts(val byKind: Map<ItemKind, Int>) {
    val total: Int get() = byKind.values.sum()
    operator fun get(kind: ItemKind) = byKind[kind] ?: 0
}

/** What a backup file holds, read before restoring it. */
data class BackupPreview(val created: Instant?, val counts: BackupCounts)

/** What a restore did. */
data class RestoreResult(val added: BackupCounts, val merged: Int, val alreadyHere: Int)

class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Backups the user controls (Session 23E): a zip file of every route, finished hike, place, saved trail and
 * collection, written to a file or to a folder the user picked with Android's file picker. That folder can be
 * on the phone or in Google Drive, Dropbox, OneDrive, Nextcloud or any app with a document provider: Android
 * hands it to that app, so there's no separate integration and nothing passes through us.
 *
 * Not included: settings, offline maps, downloaded trail files, added map files, body stats and sign-ins.
 * Restoring adds what isn't on the phone, merges saved-trail lists and collections, and never deletes or
 * changes anything already here (see [ApplyMode.RESTORE]); restoring the same file twice changes nothing.
 */
@Singleton
class Backups @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val items: KeptItems,
    private val clock: Clock,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<BackupState> = _state.asStateFlow()
    private val running = Mutex()

    /** Keeps [tree] (from the folder picker) as the backup folder, holding on to the permission Android gave. */
    fun setFolder(tree: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        _state.value.folder?.takeIf { it != tree }?.let { old -> runCatching { context.contentResolver.releasePersistableUriPermission(old, flags) } }
        context.contentResolver.takePersistableUriPermission(tree, flags)
        prefs.edit().putString(KEY_FOLDER, tree.toString()).apply()
        _state.value = read()
    }

    fun setEvery(every: BackupEvery) {
        prefs.edit().putString(KEY_EVERY, every.name).apply()
        _state.value = read()
        BackupWorker.schedule(context, every)
    }

    /** Writes a backup to [stream] (a file the user chose). */
    suspend fun writeTo(stream: OutputStream): BackupCounts = withContext(Dispatchers.IO) {
        running.withLock { write(stream) }
    }

    /** Writes a backup into the chosen folder and keeps the newest [KEEP] there. */
    suspend fun backUpToFolder(): BackupCounts = withContext(Dispatchers.IO) {
        running.withLock {
            val tree = _state.value.folder ?: throw BackupException("No backup folder chosen")
            try {
                val resolver = context.contentResolver
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val name = fileName(clock.instant())
                val doc = DocumentsContract.createDocument(resolver, parent, MIME, name) ?: throw BackupException("The folder didn't take the file")
                val counts = resolver.openOutputStream(doc, "w")?.use { write(it) } ?: throw BackupException("Couldn't write to the folder")
                prune(tree)
                record(null)
                counts
            } catch (e: Exception) {
                val reason = when (e) {
                    is SecurityException -> "Ridgeline GPS can no longer reach that folder. Choose it again."
                    else -> e.message ?: e.javaClass.simpleName
                }
                record(reason)
                throw BackupException(reason, e)
            }
        }
    }

    /** What a backup file holds, without restoring it. */
    suspend fun preview(uri: Uri): BackupPreview = withContext(Dispatchers.IO) {
        open(uri) { manifest, lines ->
            val counts = HashMap<ItemKind, Int>()
            lines.forEach { line -> kindOf(line)?.let { counts[it] = (counts[it] ?: 0) + 1 } }
            BackupPreview(manifest.optLong("created", 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli), BackupCounts(counts))
        }
    }

    /** Restores the backup in [uri]: see [ApplyMode.RESTORE]. */
    suspend fun restore(uri: Uri): RestoreResult = withContext(Dispatchers.IO) {
        running.withLock {
            open(uri) { _, lines ->
                val added = HashMap<ItemKind, Int>()
                var merged = 0
                var here = 0
                lines.forEach { line ->
                    val item = parse(line) ?: return@forEach
                    when (items.apply(item, ApplyMode.RESTORE)) {
                        ApplyOutcome.ADDED -> added[item.kind] = (added[item.kind] ?: 0) + 1
                        ApplyOutcome.MERGED -> merged++
                        ApplyOutcome.ALREADY_HERE -> here++
                        else -> Unit
                    }
                }
                RestoreResult(BackupCounts(added), merged, here)
            }
        }
    }

    // --- The file ------------------------------------------------------------------------------------------------

    /** A zip with manifest.json and items.jsonl: one kept thing a line, routes first and collections last. */
    private suspend fun write(stream: OutputStream): BackupCounts {
        val counts = HashMap<ItemKind, Int>()
        ZipOutputStream(stream).use { zip ->
            zip.putNextEntry(ZipEntry(ITEMS))
            items.forEach { item ->
                val line = JSONObject().put("kind", item.kind.name).put("uid", item.uid).put("payload", item.payload).toString()
                zip.write(line.toByteArray())
                zip.write('\n'.code)
                counts[item.kind] = (counts[item.kind] ?: 0) + 1
            }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(MANIFEST))
            val manifest = JSONObject()
                .put("app", "Ridgeline GPS")
                .put("format", FORMAT)
                .put("created", clock.instant().toEpochMilli())
                .put("counts", JSONObject(counts.mapKeys { it.key.name }))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
        }
        return BackupCounts(counts)
    }

    /** Opens a backup: its manifest and its lines (read as they're used, so big backups fit in memory). */
    private suspend fun <T> open(uri: Uri, block: suspend (JSONObject, Sequence<String>) -> T): T {
        val resolver = context.contentResolver
        // The manifest is written last, so read it in a first pass.
        val manifest = resolver.openInputStream(uri)?.use { findEntry(it, MANIFEST)?.let { s -> JSONObject(s.readBytes().toString(Charsets.UTF_8)) } }
            ?: throw BackupException("This isn't a Ridgeline GPS backup")
        if (manifest.optString("app") != "Ridgeline GPS") throw BackupException("This isn't a Ridgeline GPS backup")
        if (manifest.optInt("format", 0) > FORMAT) throw BackupException("This backup is from a newer version of Ridgeline GPS. Update the app first.")
        val input = resolver.openInputStream(uri) ?: throw BackupException("Couldn't open the file")
        return input.use { raw ->
            val entry = findEntry(raw, ITEMS) ?: throw BackupException("The backup is missing its contents")
            val reader: BufferedReader = entry.bufferedReader()
            block(manifest, reader.lineSequence().filter { it.isNotBlank() })
        }
    }

    private fun findEntry(input: InputStream, name: String): ZipInputStream? {
        val zip = try {
            ZipInputStream(input)
        } catch (e: Exception) {
            return null
        }
        while (true) {
            val entry = try {
                zip.nextEntry
            } catch (e: Exception) {
                return null
            } ?: return null
            if (entry.name == name) return zip
        }
    }

    private fun kindOf(line: String): ItemKind? = try {
        ItemKind.entries.firstOrNull { it.name == JSONObject(line).optString("kind") }
    } catch (e: JSONException) {
        null
    }

    private fun parse(line: String): KeptItem? = try {
        val o = JSONObject(line)
        val kind = ItemKind.entries.firstOrNull { it.name == o.optString("kind") }
        val uid = o.optString("uid")
        val payload = o.optJSONObject("payload")
        if (kind == null || uid.isEmpty() || payload == null) null else KeptItem(kind, uid, payload)
    } catch (e: JSONException) {
        null
    }

    /** Deletes this app's oldest backups in the folder, keeping the newest [KEEP]. Others' files are left alone. */
    private fun prune(tree: Uri) {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val ours = mutableListOf<Pair<String, String>>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.startsWith(PREFIX) && name.endsWith(".zip")) ours += c.getString(0) to name
            }
        }
        // Names carry the date and time, so they sort oldest first.
        ours.sortedByDescending { it.second }.drop(KEEP).forEach { (id, _) ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
        }
    }

    private fun record(error: String?) {
        prefs.edit().putLong(KEY_LAST_AT, clock.instant().toEpochMilli()).putString(KEY_LAST_ERROR, error).apply()
        _state.value = read()
    }

    private fun read(): BackupState {
        val folder = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)
        return BackupState(
            folder = folder,
            folderName = folder?.let(::folderName),
            every = BackupEvery.entries.firstOrNull { it.name == prefs.getString(KEY_EVERY, null) } ?: BackupEvery.OFF,
            lastAt = prefs.getLong(KEY_LAST_AT, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            lastError = prefs.getString(KEY_LAST_ERROR, null),
        )
    }

    private fun folderName(tree: Uri): String? = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        const val MIME = "application/zip"
        const val PREFIX = "Ridgeline backup "
        /** How many automatic backups the folder keeps. */
        const val KEEP = 5
        private const val FORMAT = 1
        private const val ITEMS = "items.jsonl"
        private const val MANIFEST = "manifest.json"
        private const val PREFS = "backup"
        private const val KEY_FOLDER = "folder"
        private const val KEY_EVERY = "every"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_LAST_ERROR = "last_error"
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")

        /** "Ridgeline backup 2026-12-08 0930.zip", in the phone's time. */
        fun fileName(at: Instant): String = PREFIX + STAMP.withZone(ZoneId.systemDefault()).format(at) + ".zip"
    }
}

/** The automatic backup: daily or weekly into the chosen folder, when the battery isn't low. */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: Backups,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (backups.state.value.folder == null || backups.state.value.every == BackupEvery.OFF) return Result.success()
        return try {
            backups.backUpToFolder()
            Result.success()
        } catch (e: BackupException) {
            // A folder that's gone or no longer allowed won't come back by retrying; the screen says so.
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val WORK = "auto-backup"

        fun schedule(context: Context, every: BackupEvery) {
            val work = WorkManager.getInstance(context)
            if (every == BackupEvery.OFF) {
                work.cancelUniqueWork(WORK)
                return
            }
            val days = if (every == BackupEvery.DAILY) 1L else 7L
            val request = PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
