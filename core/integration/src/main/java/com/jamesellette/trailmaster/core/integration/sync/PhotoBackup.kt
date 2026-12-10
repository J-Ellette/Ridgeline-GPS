/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.data.backup.KeptItems
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.story.HikePhotos
import com.jamesellette.trailmaster.core.database.entity.HikePhotoEntity
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.PhotoPlacement
import com.jamesellette.trailmaster.core.model.TripReports
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Photo backup as the settings show it. */
data class PhotoBackupState(
    val on: Boolean = false,
    /** Upload and download on mobile data too; otherwise Wi-Fi (an unmetered connection) only. */
    val mobileData: Boolean = false,
    val running: Boolean = false,
    val lastAt: Instant? = null,
    /** Why the last run stopped; null when it worked. REFUSED: no Pro. */
    val lastError: LocatorException.Reason? = null,
    /** The account's photo storage is full (10 GB): new photos wait until there's room. */
    val full: Boolean = false,
    /** Asked to run on mobile data with Wi-Fi only: it runs when Wi-Fi is back. */
    val waitingForWifi: Boolean = false,
    /** What the account holds, from the last run. */
    val usedBytes: Long = 0,
    val capBytes: Long = PhotoBackup.CAP_BYTES,
    /** What the last run sent, brought and deleted here. */
    val sent: Int = 0,
    val received: Int = 0,
)

/**
 * Photo backup (Session W3, Pro). With it on (and sync on, which keeps the hikes themselves), the original
 * file of every photo of a finished hike is kept with the account, in the private R2 bucket behind the share
 * Worker, and brought to the member's other phones. Off unless the member turns it on; Wi-Fi only unless
 * they allow mobile data. 10 GB a member.
 *
 * Each run: deletions made here go up (a photo deleted on this phone is deleted from the account and, through
 * a tombstone, from the other phones); tombstones from the other phones delete photos here; photos the account
 * has and this phone doesn't come down (when their hike is here); and photos this phone has and the account
 * doesn't go up (when their hike is synced). A photo missing from the account for any other reason (an upload
 * that never finished, Pro ended over a year ago) is sent again, never deleted here.
 */
@Singleton
class PhotoBackup internal constructor(
    private val context: Context,
    private val account: AccountRepository,
    private val photos: HikePhotos,
    private val kept: KeptItems,
    private val client: SupabaseClient,
    private val http: OkHttpClient,
    private val shareBase: String,
    private val isPro: () -> Boolean,
    private val syncOn: () -> Boolean,
    private val metered: () -> Boolean,
    private val clock: Clock,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        account: AccountRepository,
        photos: HikePhotos,
        kept: KeptItems,
        entitlements: EntitlementRepository,
        sync: CloudSync,
        clock: Clock,
    ) : this(
        context,
        account,
        photos,
        kept,
        SupabaseClient(account.config, OkHttpClient()),
        OkHttpClient.Builder().writeTimeout(5, TimeUnit.MINUTES).readTimeout(2, TimeUnit.MINUTES).build(),
        "https://${TripReports.HOST}",
        { entitlements.tier.value == AccessTier.PRO },
        { sync.state.value.on },
        { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true },
        clock,
    ) {
        watch(sync)
    }

    /** Runs soon after a sync (which may have brought hikes) and after photos are added or deleted. */
    @OptIn(FlowPreview::class)
    private fun watch(sync: CloudSync) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { sync.state.map { it.lastAt }.distinctUntilChanged().drop(1).collect { soon() } }
        scope.launch { photos.observeFinishedPhotoCount().distinctUntilChanged().drop(1).debounce(10_000).collect { soon() } }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _state = MutableStateFlow(
        PhotoBackupState(
            on = prefs.getBoolean(KEY_ON, false),
            mobileData = prefs.getBoolean(KEY_MOBILE, false),
            lastAt = prefs.getLong(KEY_LAST_AT, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            usedBytes = prefs.getLong(KEY_USED, 0L),
        ),
    )
    val state: StateFlow<PhotoBackupState> = _state.asStateFlow()

    /** How many photos of finished hikes are on this phone, and how many of them the account has. */
    fun observeTotal() = photos.observeFinishedPhotoCount()
    fun observeBackedUp() = photos.observeBackedUpCount()

    fun setOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _state.update { it.copy(on = on, waitingForWifi = false) }
        if (on) PhotoBackupWorker.schedule(context, _state.value.mobileData, soon = true) else PhotoBackupWorker.cancel(context)
    }

    fun setMobileData(allowed: Boolean) {
        prefs.edit().putBoolean(KEY_MOBILE, allowed).apply()
        _state.update { it.copy(mobileData = allowed) }
        // The schedule's network rule changes with it.
        if (_state.value.on) PhotoBackupWorker.schedule(context, allowed, soon = true, replace = true)
    }

    fun onAppStart() {
        if (ready()) PhotoBackupWorker.schedule(context, _state.value.mobileData, soon = true)
    }

    fun soon() {
        if (ready()) PhotoBackupWorker.schedule(context, _state.value.mobileData, soon = true)
    }

    private fun ready() = _state.value.on && syncOn() && account.account.value != null

    /** "Back up now": runs here and now, unless it would use mobile data the member hasn't allowed. */
    suspend fun runNow() {
        if (!_state.value.mobileData && metered()) {
            _state.update { it.copy(waitingForWifi = true) }
            PhotoBackupWorker.schedule(context, false, soon = true)
            return
        }
        run()
    }

    /**
     * One run (see the class). Throws [LocatorException]: SIGNED_OUT, OFFLINE, SERVER; REFUSED without Pro.
     * Does nothing with photo backup or sync off.
     */
    suspend fun run() = lock.withLock {
        if (!_state.value.on || !syncOn()) return@withLock
        _state.update { it.copy(running = true, waitingForWifi = false) }
        try {
            val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
            if (!isPro()) throw LocatorException(LocatorException.Reason.REFUSED, "Photo backup needs Pro")
            if (prefs.getString(KEY_OWNER, null) != me.userId) {
                photos.resetBackup()
                prefs.edit().putString(KEY_OWNER, me.userId).remove(KEY_TOMBSTONES).apply()
            }
            sendDeletions()
            var received = applyTombstones()
            val remote = listRemote()
            received += bringDown(remote)
            val (sent, full) = sendUp(remote)
            val used = usage()
            prefs.edit().putLong(KEY_LAST_AT, clock.millis()).putLong(KEY_USED, used).apply()
            _state.update {
                it.copy(running = false, lastAt = clock.instant(), lastError = null, full = full, usedBytes = used, sent = sent, received = received)
            }
        } catch (e: LocatorException) {
            _state.update { it.copy(running = false, lastError = e.reason) }
            throw e
        } catch (e: IOException) {
            _state.update { it.copy(running = false, lastError = LocatorException.Reason.OFFLINE) }
            throw LocatorException(LocatorException.Reason.OFFLINE, e.message ?: "No connection", e)
        } catch (e: Exception) {
            _state.update { it.copy(running = false, lastError = LocatorException.Reason.SERVER) }
            throw LocatorException(LocatorException.Reason.SERVER, e.message ?: "Photo backup failed", e)
        }
    }

    /**
     * Deletes every backed-up photo from the account; the phones keep theirs, and photo backup turns off here.
     * (Another phone with photo backup on would send its photos again.)
     */
    suspend fun deleteFromAccount() = lock.withLock {
        account.authorized { token -> client.rpc(token, "delete_all_photo_backups", JSONObject()) }
        photos.resetBackup()
        prefs.edit().putLong(KEY_USED, 0L).apply()
        _state.update { it.copy(usedBytes = 0L, full = false) }
        setOn(false)
    }

    // --- The steps -------------------------------------------------------------------------------------------------

    private suspend fun sendDeletions() {
        val pending = photos.pendingBackupDeletions()
        for (batch in pending.chunked(DELETE_BATCH)) {
            val uids = JSONArray(batch)
            account.authorized { token -> client.rpc(token, "delete_photo_backups", JSONObject().put("uids", uids)) }
            photos.forgetBackupDeletions(batch)
        }
    }

    /** Photos deleted on the member's other phones go here too. Returns how many. */
    private suspend fun applyTombstones(): Int {
        val since = prefs.getString(KEY_TOMBSTONES, null)?.let { runCatching { Instant.parse(it) }.getOrNull() }?.minusSeconds(OVERLAP_S)
        var newest = since
        var removed = 0
        var after: String? = since?.toString()
        while (true) {
            val keyset = after?.let { "&deleted_at=gt.${enc(it)}" }.orEmpty()
            val rows = account.authorized { token ->
                client.select(token, "$TOMBSTONES?select=uid,deleted_at$keyset&order=deleted_at.asc&limit=$PAGE")
            }
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val text = row.getString("deleted_at")
                val at = OffsetDateTime.parse(text).toInstant()
                photos.byBackupUid(row.getString("uid"))?.let {
                    photos.removeDeletedElsewhere(it)
                    removed++
                }
                if (newest == null || at.isAfter(newest)) newest = at
                after = text
            }
            if (rows.length() < PAGE) break
        }
        newest?.let { prefs.edit().putString(KEY_TOMBSTONES, it.toString()).apply() }
        return removed
    }

    private data class Remote(
        val uid: String,
        val hikeUid: String,
        val contentType: String,
        val takenAt: Instant,
        val point: GeoPoint?,
        val placedBy: PhotoPlacement,
    )

    /** Every photo the account has (stored), paged by its ID. */
    private suspend fun listRemote(): Map<String, Remote> {
        val out = LinkedHashMap<String, Remote>()
        var after: String? = null
        while (true) {
            val keyset = after?.let { "&uid=gt.$it" }.orEmpty()
            val rows = account.authorized { token ->
                client.select(token, "$TABLE?select=uid,hike_uid,content_type,taken_at,lat,lon,placed_by&stored=is.true$keyset&order=uid.asc&limit=$PAGE")
            }
            for (i in 0 until rows.length()) {
                val o = rows.getJSONObject(i)
                val uid = o.getString("uid")
                val lat = if (o.isNull("lat")) null else o.optDouble("lat")
                val lon = if (o.isNull("lon")) null else o.optDouble("lon")
                out[uid] = Remote(
                    uid = uid,
                    hikeUid = o.getString("hike_uid"),
                    contentType = o.optString("content_type"),
                    takenAt = OffsetDateTime.parse(o.getString("taken_at")).toInstant(),
                    point = if (lat != null && lon != null) GeoPoint(lat, lon) else null,
                    placedBy = runCatching { PhotoPlacement.valueOf(o.optString("placed_by")) }.getOrDefault(PhotoPlacement.NOT_PLACED),
                )
                after = uid
            }
            if (rows.length() < PAGE) break
        }
        return out
    }

    /** The account's photos this phone lacks, for hikes it has. Returns how many came. */
    private suspend fun bringDown(remote: Map<String, Remote>): Int {
        val deletedHere = photos.pendingBackupDeletions().toSet()
        var received = 0
        for (r in remote.values) {
            if (r.uid in deletedHere) continue
            val here = photos.byBackupUid(r.uid)
            if (here != null) {
                if (!here.backedUp) photos.markBackedUp(here.id, true)
                continue
            }
            val hikeId = kept.localIdOf(ItemKind.RECORDING, r.hikeUid)?.toLongOrNull() ?: continue
            val bytes = download(r.uid) ?: continue
            if (photos.addFromBackup(hikeId, r.uid, bytes, extension(r.contentType), r.takenAt, r.point, r.placedBy) != null) received++
        }
        return received
    }

    /** This phone's photos the account lacks, for hikes it has. Returns how many went, and whether it's full. */
    private suspend fun sendUp(remote: Map<String, Remote>): Pair<Int, Boolean> {
        val hikes = kept.syncedUids(ItemKind.RECORDING)
        var sent = 0
        for (row in photos.backupCandidates()) {
            if (row.backupUid != null && row.backupUid in remote) continue
            val hikeUid = hikes[row.recordingId.toString()] ?: continue
            val file = photos.file(row)
            if (!file.isFile || file.length() == 0L || file.length() > MAX_FILE_BYTES) continue
            val uid = photos.backupUid(row)
            when (upload(uid, hikeUid, row, file)) {
                Upload.SENT -> {
                    photos.markBackedUp(row.id, true)
                    sent++
                }
                Upload.FULL -> return sent to true
                Upload.SKIPPED -> if (row.backedUp) photos.markBackedUp(row.id, false)
            }
        }
        return sent to false
    }

    private suspend fun usage(): Long {
        val reply = account.authorized { token -> client.rpc(token, "photo_backup_usage", JSONObject()) }
        val row = (reply as? JSONArray)?.optJSONObject(0) ?: (reply as? JSONObject)
        return row?.optLong("bytes", 0L) ?: 0L
    }

    // --- Talking to the Worker -------------------------------------------------------------------------------------

    private enum class Upload { SENT, FULL, SKIPPED }

    private suspend fun upload(uid: String, hikeUid: String, row: HikePhotoEntity, file: java.io.File): Upload {
        val query = buildString {
            append("hike=").append(enc(hikeUid))
            append("&taken=").append(enc(row.takenAt.toString()))
            if (row.lat != null && row.lon != null) append("&lat=").append(row.lat).append("&lon=").append(row.lon)
            append("&placed=").append(enc(row.placedBy))
        }
        return account.authorized { token ->
            val request = Request.Builder()
                .url("$shareBase/api/photos/$uid?$query")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", SupabaseClient.USER_AGENT)
                .put(file.asRequestBody(OCTETS))
                .build()
            withContext(Dispatchers.IO) {
                val response = try {
                    http.newCall(request).execute()
                } catch (e: IOException) {
                    throw LocatorException(LocatorException.Reason.OFFLINE, "No connection", e)
                }
                response.use {
                    when {
                        it.isSuccessful -> Upload.SENT
                        it.code == 507 -> Upload.FULL
                        // The hike isn't on the account yet, or the file isn't an image the account keeps.
                        it.code == 409 || it.code == 415 || it.code == 413 || it.code == 400 -> Upload.SKIPPED
                        else -> throw failure(it.code)
                    }
                }
            }
        }
    }

    private suspend fun download(uid: String): ByteArray? = account.authorized { token ->
        val request = Request.Builder()
            .url("$shareBase/api/photos/$uid")
            .header("Authorization", "Bearer $token")
            .header("User-Agent", SupabaseClient.USER_AGENT)
            .get()
            .build()
        withContext(Dispatchers.IO) {
            val response = try {
                http.newCall(request).execute()
            } catch (e: IOException) {
                throw LocatorException(LocatorException.Reason.OFFLINE, "No connection", e)
            }
            response.use {
                when {
                    it.isSuccessful -> it.body?.bytes()?.takeIf { b -> b.isNotEmpty() }
                    it.code == 404 -> null
                    else -> throw failure(it.code)
                }
            }
        }
    }

    private fun failure(code: Int) = LocatorException(
        when (code) {
            401 -> LocatorException.Reason.SIGNED_OUT
            403 -> LocatorException.Reason.REFUSED
            429 -> LocatorException.Reason.RATE_LIMITED
            else -> LocatorException.Reason.SERVER
        },
        "HTTP $code",
    )

    private fun extension(contentType: String) = when (contentType) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        else -> "jpg"
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        /** 10 GB a member, Pro and lifetime alike (owner, Dec 10); the server's photo_backup_cap decides. */
        const val CAP_BYTES = 10L * 1024 * 1024 * 1024
        /** The Worker takes files up to 40 MB. */
        const val MAX_FILE_BYTES = 40L * 1024 * 1024
        internal const val TABLE = "photo_backups"
        internal const val TOMBSTONES = "photo_backup_tombstones"
        private const val PAGE = 500
        private const val DELETE_BATCH = 200
        private const val OVERLAP_S = 60L
        private val OCTETS = "application/octet-stream".toMediaType()
        private const val PREFS = "photo_backup"
        private const val KEY_ON = "on"
        private const val KEY_MOBILE = "mobile_data"
        private const val KEY_OWNER = "owner"
        private const val KEY_TOMBSTONES = "tombstones"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_USED = "used_bytes"
    }
}

/** Photo backup in the background: daily, and soon after a sync or new photos; on Wi-Fi unless allowed. */
@HiltWorker
class PhotoBackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backup: PhotoBackup,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!backup.state.value.on) return Result.success()
        return try {
            backup.run()
            Result.success()
        } catch (e: LocatorException) {
            when (e.reason) {
                LocatorException.Reason.OFFLINE, LocatorException.Reason.SERVER, LocatorException.Reason.RATE_LIMITED -> Result.retry()
                else -> Result.failure()
            }
        }
    }

    companion object {
        private const val PERIODIC = "photo-backup"
        private const val SOON = "photo-backup-soon"

        fun schedule(context: Context, mobileData: Boolean, soon: Boolean, replace: Boolean = false) {
            val work = WorkManager.getInstance(context)
            val network = Constraints.Builder()
                .setRequiredNetworkType(if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED)
                .setRequiresStorageNotLow(true)
                .build()
            work.enqueueUniquePeriodicWork(
                PERIODIC,
                if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PhotoBackupWorker>(24, TimeUnit.HOURS)
                    .setConstraints(network)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                    .build(),
            )
            if (soon) {
                work.enqueueUniqueWork(
                    SOON,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<PhotoBackupWorker>()
                        .setConstraints(network)
                        .setInitialDelay(1, TimeUnit.MINUTES)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                        .build(),
                )
            }
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
            WorkManager.getInstance(context).cancelUniqueWork(SOON)
        }
    }
}
