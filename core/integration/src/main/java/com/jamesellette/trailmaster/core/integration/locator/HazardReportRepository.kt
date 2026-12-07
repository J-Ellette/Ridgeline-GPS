/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardDraft
import com.jamesellette.trailmaster.core.model.HazardReports
import com.jamesellette.trailmaster.core.model.HazardVote
import com.jamesellette.trailmaster.core.model.code
import com.jamesellette.trailmaster.core.model.hazardTypeOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Why a hiker flags a report. */
enum class HazardFlag(val code: String) { WRONG("wrong"), OFFENSIVE("offensive"), SPAM("spam"), PRIVATE("private") }

/**
 * Hazard reports from hikers (Session 23). Reports are kept on the phone (the hazards table) so the map
 * and trail pages show them offline; one made without signal waits there, with its photo, and goes up when
 * there's a connection ([HazardUploadWorker]). Reading needs no account; reporting, voting and flagging do.
 */
@Singleton
class HazardReportRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val store: HazardRepository,
    private val photos: File,
    private val clock: Clock,
    private val scheduler: () -> Unit,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        account: AccountRepository,
        store: HazardRepository,
        clock: Clock,
    ) : this(
        SupabaseClient(account.config, OkHttpClient()),
        account,
        store,
        File(context.noBackupFilesDir, "hazard-photos"),
        clock,
        { HazardUploadWorker.schedule(context) },
    )

    private val sendLock = Mutex()

    val available: Boolean get() = account.available

    /** Reads the active reports in [bounds] (no bigger than [MAX_SPAN] degrees a side) into the phone's copy. */
    suspend fun refreshArea(bounds: BoundingBox) {
        if (!available || bounds.north - bounds.south > MAX_SPAN || bounds.east - bounds.west > MAX_SPAN) return
        val args = JSONObject().put("south", bounds.south).put("west", bounds.west).put("north", bounds.north).put("east", bounds.east)
        val rows = if (account.account.value != null) {
            account.authorized { token -> client.rpc(token, "hazards_in_area", args) }
        } else {
            client.publicRpc("hazards_in_area", args)
        } as? JSONArray ?: JSONArray()
        val fetched = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(::parse) }
        store.replaceArea(bounds, fetched)
    }

    /** Keeps the report on the phone at once, then sends it (now, or when there's signal). Returns its ID. */
    suspend fun report(draft: HazardDraft, photo: ByteArray?): String {
        if (account.account.value == null) throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Sign in first")
        val type = draft.type ?: throw LocatorException(LocatorException.Reason.REFUSED, "No type")
        val id = UUID.randomUUID().toString()
        val now = clock.instant()
        if (photo != null) {
            photos.mkdirs()
            File(photos, "$id.jpg").writeBytes(photo)
        }
        store.report(
            Hazard(
                id = id,
                type = type,
                point = draft.point,
                description = draft.note.trim(),
                reportedAt = now,
                expiresAt = now.plus(draft.lasts),
                synced = false,
                mine = true,
            ),
        )
        runCatching { sendPending() }.onFailure { scheduler() }
        return id
    }

    /**
     * Sends the reports waiting on the phone, oldest first. True when none are left waiting (or none can be
     * sent: signed out); throws on the first that fails, which stays for next time.
     */
    suspend fun sendPending(): Boolean = sendLock.withLock {
        val me = account.account.value ?: return@withLock true
        for (h in store.unsent()) {
            if (!h.expiresAt.isAfter(clock.instant())) {
                // Ran out before there was signal: nothing to warn anyone about now.
                store.delete(h.id)
                File(photos, "${h.id}.jpg").delete()
                continue
            }
            val photoFile = File(photos, "${h.id}.jpg")
            val photoPath = "${me.userId}/${h.id}.jpg".takeIf { photoFile.exists() }
            account.authorized { token ->
                if (photoPath != null) client.putObject(token, BUCKET, photoPath, photoFile.readBytes(), "image/jpeg")
                val row = JSONObject()
                    .put("id", h.id)
                    .put("type", h.type.code)
                    .put("lat", h.point.latitude)
                    .put("lon", h.point.longitude)
                    .put("note", h.description)
                    .put("photo_path", photoPath ?: JSONObject.NULL)
                    .put("expires_at", h.expiresAt.toString())
                // Sent twice (a lost reply): the second is ignored.
                client.insert(token, TABLE, JSONArray().put(row), returning = null, ignoreDuplicates = true)
            }
            store.report(h.copy(synced = true, photoUrl = photoPath?.let { client.publicObjectUrl(BUCKET, it) }))
            photoFile.delete()
        }
        true
    }

    /** "Still there" or "It's cleared"; the phone's copy changes at once. */
    suspend fun vote(id: String, vote: HazardVote) {
        val h = store.get(id) ?: return
        account.authorized { token -> client.rpc(token, "vote_hazard", JSONObject().put("hazard", id).put("vote", vote.code)) }
        var confirms = h.confirmations
        var clears = h.clears
        when (h.myVote) {
            HazardVote.CONFIRM -> confirms--
            HazardVote.CLEAR -> clears--
            null -> Unit
        }
        if (vote == HazardVote.CONFIRM) confirms++ else clears++
        store.report(h.copy(confirmations = confirms.coerceAtLeast(0), clears = clears.coerceAtLeast(0), myVote = vote))
    }

    /** Flags a report; it disappears from this phone at once. */
    suspend fun flag(id: String, reason: HazardFlag) {
        account.authorized { token -> client.rpc(token, "flag_hazard", JSONObject().put("hazard", id).put("reason", reason.code)) }
        store.delete(id)
    }

    /** Takes down one of this account's reports (sent or still waiting). */
    suspend fun takeDown(id: String) {
        val h = store.get(id) ?: return
        if (h.synced) {
            account.authorized { token -> client.delete(token, "$TABLE?id=eq.$id") }
        }
        store.delete(id)
        File(photos, "$id.jpg").delete()
    }

    /** Signing out or deleting the account: this account's reports leave the phone, sent or not. */
    suspend fun forget() {
        store.forgetMine()
        photos.listFiles()?.forEach { it.delete() }
    }

    private fun parse(o: JSONObject): Hazard? {
        val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val photoPath = o.optString("photo_path").takeIf { !o.isNull("photo_path") && it.isNotEmpty() }
        return Hazard(
            id = id,
            type = hazardTypeOf(o.optString("type")),
            point = GeoPoint(o.optDouble("lat"), o.optDouble("lon")),
            description = o.optString("note"),
            reportedAt = time(o.optString("reported_at")) ?: return null,
            expiresAt = time(o.optString("expires_at")) ?: return null,
            confirmations = o.optInt("confirms"),
            photoUrl = photoPath?.let { client.publicObjectUrl(BUCKET, it) },
            synced = true,
            clears = o.optInt("clears"),
            mine = o.optBoolean("mine"),
            myVote = HazardVote.of(o.optString("my_vote").takeIf { !o.isNull("my_vote") }),
        ).takeIf { HazardReports.showing(it, clock.instant()) }
    }

    private fun time(text: String): Instant? = runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

    internal companion object {
        const val TABLE = "hazards"
        const val BUCKET = "hazard-photos"
        /** The server answers for boxes up to 5 degrees a side. */
        const val MAX_SPAN = 5.0
    }
}

/** Sends hazard reports made without signal, once there is some. */
@HiltWorker
class HazardUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val reports: HazardReportRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        reports.sendPending()
        Result.success()
    } catch (e: LocatorException) {
        // Offline or a server hiccup: again later. Refused (e.g. too many today) also waits.
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }

    companion object {
        const val NAME = "hazard-upload"
        private const val MAX_ATTEMPTS = 20

        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<HazardUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
