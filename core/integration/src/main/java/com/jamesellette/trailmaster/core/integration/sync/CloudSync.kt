/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.sync

import android.content.Context
import android.content.SharedPreferences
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
import com.jamesellette.trailmaster.core.data.backup.ApplyMode
import com.jamesellette.trailmaster.core.data.backup.ApplyOutcome
import com.jamesellette.trailmaster.core.data.backup.KeptItem
import com.jamesellette.trailmaster.core.data.backup.KeptItems
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.ItemKind
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Sync as the settings show it. */
data class SyncState(
    val on: Boolean = false,
    val running: Boolean = false,
    val lastAt: Instant? = null,
    /** Why the last sync failed; null when it worked. */
    val lastError: LocatorException.Reason? = null,
    /** What the last sync brought and sent. */
    val received: Int = 0,
    val sent: Int = 0,
    /** Hikes and routes past the Free limit: on this phone, not kept in sync (Session W4). */
    val waiting: Int = 0,
    /** The Free limit for each of hikes and routes. */
    val freeLimit: Int = 100,
)

/**
 * What the account may sync (Session W4): a Free account the first [limit] hikes and the first [limit] routes
 * saved, Pro everything. [paused] are on the account past that (Pro ended): left alone both ways.
 */
internal data class Allowance(val pro: Boolean, val limit: Int, val used: Map<ItemKind, Int>, val paused: Set<Pair<ItemKind, String>>) {
    /** Changes when something paused may have come back, or been dropped from the account. */
    val signature: String get() = "$pro|${paused.size}"
}

/**
 * Your things on every phone you sign in to (Session 23E). With sync on, routes, finished hikes, places,
 * saved trails and collections are kept with the account (the `sync_items` table, readable only by its
 * owner) and brought to every phone signed in to it. Off unless the user turns it on.
 *
 * A Free account syncs its first 100 hikes and 100 routes; the rest wait on the phone (Session W4). The
 * server enforces it; [Allowance] spares sending what it would skip.
 *
 * Each sync first reads what changed on the account since the last one (everything but collections, then
 * collections, so what they hold is here first), then sends what changed here. A thing changed on this phone
 * since the last sync is sent, not overwritten; a thing deleted on one phone is deleted on the others, unless it
 * was changed there. Another account signing in on this phone starts afresh rather than mixing the two.
 */
@Singleton
class CloudSync internal constructor(
    private val context: Context,
    private val account: AccountRepository,
    private val items: KeptItems,
    private val client: SupabaseClient,
    private val clock: Clock,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        account: AccountRepository,
        items: KeptItems,
        clock: Clock,
        library: com.jamesellette.trailmaster.core.data.library.LibraryRepository,
        collections: com.jamesellette.trailmaster.core.data.library.CollectionsRepository,
    ) : this(context, account, items, SupabaseClient(account.config, OkHttpClient()), clock) {
        watch(library, collections)
    }

    /**
     * Syncs soon after anything kept changes: a route saved, a hike finished, a place, list or collection
     * changed. A hike being recorded changes every few seconds and is left out until it's finished.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun watch(library: com.jamesellette.trailmaster.core.data.library.LibraryRepository, collections: com.jamesellette.trailmaster.core.data.library.CollectionsRepository) {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val signature = kotlinx.coroutines.flow.combine(
            library.observeRoutes().map { l -> l.map { listOf(it.id, it.name, it.updatedAt) } },
            library.observeRecordings().map { l -> l.filter { it.status == com.jamesellette.trailmaster.core.model.RecordingStatus.FINISHED }.map { listOf(it.id, it.name, it.endedAt, it.caloriesKcal, it.steps) } },
            library.observePlaces().map { l -> l.map { listOf(it.id, it.name, it.point, it.description) } },
            collections.observeLibrary().map { l -> l.filter { it.ref.kind == ItemKind.TRAIL }.map { listOf(it.ref.id, it.lists) } },
            collections.observeCollections().map { l -> l.map { listOf(it.id, it.name, it.updatedAt, it.itemCount) } },
        ) { a, b, c, d, e -> listOf(a, b, c, d, e) }
        scope.launch {
            signature.distinctUntilChanged().drop(1).debounce(10_000).collect { soon() }
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _state = MutableStateFlow(
        SyncState(on = prefs.getBoolean(KEY_ON, false), lastAt = prefs.getLong(KEY_LAST_AT, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)),
    )
    val state: StateFlow<SyncState> = _state.asStateFlow()

    // Show a single prompt per overflow period. Wait for the server allowance so
    // a large local import never blocks, or guesses the subscription while offline.
    private val overflow = MutableStateFlow<Pair<String, Int>?>(null)
    val limitNotice = kotlinx.coroutines.flow.combine(overflow, account.account, state) { notice, owner, sync ->
        notice?.takeIf { sync.on && it.first == owner?.userId }?.second
    }

    fun dismissLimitNotice() {
        val current = overflow.value ?: return
        prefs.edit().putString("limit_ack", current.first).apply()
        overflow.compareAndSet(current, null)
    }

    val available: Boolean get() = account.available

    /** Turns sync on (and runs it soon) or off. Off keeps the account's copies; [deleteFromAccount] removes them. */
    fun setOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _state.update { it.copy(on = on) }
        if (!on) overflow.value = null
        if (on) CloudSyncWorker.schedule(context, soon = true) else CloudSyncWorker.cancel(context)
    }

    /** At app start: keeps the schedule if sync is on, and syncs soon. */
    fun onAppStart() {
        if (_state.value.on && account.account.value != null) CloudSyncWorker.schedule(context, soon = true)
    }

    /** Asks for a sync in a minute or so (after something was saved); does nothing when sync is off. */
    fun soon() {
        if (_state.value.on && account.account.value != null) CloudSyncWorker.schedule(context, soon = true)
    }

    /** Reads, then sends. Throws [LocatorException] (signed out, offline, server). */
    suspend fun syncNow() = lock.withLock {
        _state.update { it.copy(running = true) }
        try {
            val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
            if (prefs.getString(KEY_OWNER, null) != me.userId) {
                items.clearSynced()
                prefs.edit().putString(KEY_OWNER, me.userId).remove(KEY_CURSOR).apply()
            }
            val allowance = allowance()
            // Pro began or ended, or room was made: things this phone skipped before may sync now, and the
            // account may have dropped some, so everything is read once from the start.
            if (prefs.getString(KEY_ALLOWANCE, null) != allowance.signature) prefs.edit().remove(KEY_CURSOR).apply()
            val received = pull(allowance)
            val (sent, waiting) = push(allowance)
            if (waiting == 0 || allowance.pro) {
                prefs.edit().remove("limit_ack").apply()
                overflow.value = null
            } else if (prefs.getString("limit_ack", null) != me.userId) {
                overflow.value = me.userId to allowance.limit
            }
            prefs.edit().putString(KEY_ALLOWANCE, allowance.signature).apply()
            prefs.edit().putLong(KEY_LAST_AT, clock.instant().toEpochMilli()).apply()
            _state.update { it.copy(running = false, lastAt = clock.instant(), lastError = null, received = received, sent = sent, waiting = waiting, freeLimit = allowance.limit) }
        } catch (e: LocatorException) {
            _state.update { it.copy(running = false, lastError = e.reason) }
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(running = false, lastError = LocatorException.Reason.SERVER) }
            throw LocatorException(LocatorException.Reason.SERVER, e.message ?: "Sync failed", e)
        }
    }

    /** Deletes everything sync keeps with the account (this phone keeps its own); sync turns off. */
    suspend fun deleteFromAccount() = lock.withLock {
        val me = account.account.value ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
        account.authorized { token -> client.delete(token, "$TABLE?user_id=eq.${me.userId}") }
        items.clearSynced()
        prefs.edit().remove(KEY_CURSOR).remove(KEY_OWNER).apply()
        setOn(false)
    }

    private suspend fun allowance(): Allowance {
        val o = account.authorized { token -> client.rpc(token, "sync_allowance", JSONObject()) } as? JSONObject
            ?: throw LocatorException(LocatorException.Reason.SERVER, "No sync allowance")
        val paused = o.optJSONArray("paused") ?: JSONArray()
        return Allowance(
            pro = o.optBoolean("pro"),
            limit = o.optInt("limit", 100),
            used = mapOf(ItemKind.ROUTE to o.optInt("routes"), ItemKind.RECORDING to o.optInt("recordings")),
            paused = (0 until paused.length()).mapNotNull { i ->
                val p = paused.getJSONObject(i)
                kindOf(p.optString("kind"))?.let { it to p.getString("uid") }
            }.toSet(),
        )
    }

    // --- Reading the account's changes ----------------------------------------------------------------------------

    private suspend fun pull(allowance: Allowance): Int {
        val seen = HashSet<Pair<ItemKind, String>>()
        // A minute's overlap: a change saved just as the last sync read isn't missed. What's here already is skipped.
        val since = prefs.getString(KEY_CURSOR, null)?.let { runCatching { Instant.parse(it) }.getOrNull() }?.minusSeconds(OVERLAP_S)
        var newest = since
        var received = 0
        for (filter in listOf("kind=neq.$COLLECTION", "kind=eq.$COLLECTION")) {
            var after: Triple<String, String, String>? = since?.let { Triple(it.toString(), "", "") }
            while (true) {
                // Keyset paging: rows saved together share a time, so the page boundary is (time, kind, uid).
                val keyset = after?.let { (t, k, u) ->
                    val at = enc(t)
                    if (k.isEmpty()) "&updated_at=gt.$at"
                    else "&or=(updated_at.gt.$at,and(updated_at.eq.$at,kind.gt.${enc(k)}),and(updated_at.eq.$at,kind.eq.${enc(k)},uid.gt.${enc(u)}))"
                }.orEmpty()
                val query = "$TABLE?select=kind,uid,payload,deleted,updated_at&$filter$keyset&order=updated_at.asc,kind.asc,uid.asc&limit=$PAGE"
                val rows = account.authorized { token -> client.select(token, query) }
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val kind = kindOf(row.optString("kind")) ?: continue
                    val updatedText = row.getString("updated_at")
                    val updated = OffsetDateTime.parse(updatedText).toInstant()
                    seen += kind to row.getString("uid")
                    after = Triple(updatedText, row.getString("kind"), row.getString("uid"))
                    if (newest == null || updated.isAfter(newest)) newest = updated
                    if (kind to row.getString("uid") in allowance.paused) continue
                    val payload = if (row.optBoolean("deleted") || row.isNull("payload")) null else row.optJSONObject("payload")
                    val outcome = items.apply(KeptItem(kind, row.getString("uid"), payload), ApplyMode.SYNC, updated.toEpochMilli())
                    if (outcome == ApplyOutcome.ADDED || outcome == ApplyOutcome.REPLACED || outcome == ApplyOutcome.DELETED) received++
                }
                if (rows.length() < PAGE) break
            }
        }
        // Everything was read: what the account no longer has goes up again.
        if (since == null) items.forgetMissing(seen)
        newest?.let { prefs.edit().putString(KEY_CURSOR, it.toString()).apply() }
        return received
    }

    // --- Sending this phone's changes ------------------------------------------------------------------------------

    /** Returns how many things went, and how many hikes and routes wait for room or Pro. */
    private suspend fun push(allowance: Allowance): Pair<Int, Int> {
        val things = items.things()
        // Once after an update that gives hikes and trails more to show on the website, they all go again.
        val resend = prefs.getInt(KEY_PAYLOAD, 1) < KeptItems.PAYLOAD_VERSION
        // Room a deletion below makes is used by the next sync.
        val room = allowance.used.mapValuesTo(HashMap()) { (_, used) -> (allowance.limit - used).coerceAtLeast(0) }
        var waiting = 0
        val changed = things.filter { t ->
            val limited = !allowance.pro && t.kind in LIMITED
            if (limited && t.kind to t.uid in allowance.paused) {
                waiting++
                return@filter false
            }
            val onAccount = t.synced?.syncedFingerprint != null
            if (limited && !onAccount) {
                val left = room[t.kind] ?: 0
                if (left <= 0) waiting++ else room[t.kind] = left - 1
                return@filter left > 0
            }
            t.fingerprint != t.synced?.syncedFingerprint || (resend && (t.kind == ItemKind.RECORDING || t.kind == ItemKind.TRAIL))
        }
        var sent = 0
        // Hikes one at a time (their tracks are big), the rest in batches.
        val (hikes, rest) = changed.partition { it.kind == ItemKind.RECORDING }
        for (batch in hikes.chunked(1) + rest.chunked(BATCH)) {
            val rows = JSONArray()
            val fingerprints = HashMap<Pair<String, String>, String>()
            for (t in batch) {
                val payload = items.payload(t.kind, t.localId) ?: continue
                rows.put(JSONObject().put("kind", name(t.kind)).put("uid", t.uid).put("payload", payload).put("deleted", false))
                fingerprints[name(t.kind) to t.uid] = t.fingerprint
            }
            if (rows.length() == 0) continue
            val saved = account.authorized { token -> client.upsertRows(token, TABLE, rows, "kind,uid,updated_at") }
            for (i in 0 until saved.length()) {
                val row = saved.getJSONObject(i)
                val kind = kindOf(row.optString("kind")) ?: continue
                val uid = row.getString("uid")
                items.markSynced(kind, uid, fingerprints[row.optString("kind") to uid], OffsetDateTime.parse(row.getString("updated_at")).toInstant().toEpochMilli())
                sent++
            }
        }
        // Deleted here since they were synced: deleted on the account too, and so on the other phones.
        val gone = items.deletedSinceSync(things)
        for (batch in gone.chunked(BATCH)) {
            val rows = JSONArray()
            batch.forEach { g -> rows.put(JSONObject().put("kind", name(g.kind)).put("uid", g.uid).put("payload", JSONObject.NULL).put("deleted", true)) }
            account.authorized { token -> client.upsertRows(token, TABLE, rows, "kind,uid") }
            batch.forEach { items.forgetDeleted(it.kind, it.localId) }
            sent += batch.size
        }
        if (resend) prefs.edit().putInt(KEY_PAYLOAD, KeptItems.PAYLOAD_VERSION).apply()
        return sent to waiting
    }

    private fun name(kind: ItemKind) = kind.name.lowercase()
    private fun kindOf(name: String) = ItemKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val TABLE = "sync_items"
        private const val COLLECTION = "collection"

        /** What a Free account has a limit on; places, trails and collections are small and have none. */
        private val LIMITED = setOf(ItemKind.ROUTE, ItemKind.RECORDING)
        private const val PAGE = 50
        private const val BATCH = 50
        private const val OVERLAP_S = 60L
        private const val PREFS = "cloud_sync"
        private const val KEY_ON = "on"
        private const val KEY_OWNER = "owner"
        private const val KEY_CURSOR = "cursor"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_ALLOWANCE = "allowance"
        private const val KEY_PAYLOAD = "payload_version"
    }
}

/** Sync in the background: every 6 hours with a connection, and soon after something changes. */
@HiltWorker
class CloudSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: CloudSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!sync.state.value.on) return Result.success()
        return try {
            sync.syncNow()
            Result.success()
        } catch (e: LocatorException) {
            when (e.reason) {
                LocatorException.Reason.OFFLINE, LocatorException.Reason.SERVER -> Result.retry()
                else -> Result.failure()
            }
        }
    }

    companion object {
        private const val PERIODIC = "cloud-sync"
        private const val SOON = "cloud-sync-soon"

        fun schedule(context: Context, soon: Boolean) {
            val work = WorkManager.getInstance(context)
            val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            work.enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CloudSyncWorker>(6, TimeUnit.HOURS)
                    .setConstraints(online)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                    .build(),
            )
            if (soon) {
                work.enqueueUniqueWork(
                    SOON,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequestBuilder<CloudSyncWorker>()
                        .setConstraints(online)
                        .setInitialDelay(30, TimeUnit.SECONDS)
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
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
