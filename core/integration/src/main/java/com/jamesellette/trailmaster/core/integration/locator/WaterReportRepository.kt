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
import com.jamesellette.trailmaster.core.database.dao.WaterReportDao
import com.jamesellette.trailmaster.core.database.entity.WaterMarkerOfferEntity
import com.jamesellette.trailmaster.core.database.entity.WaterReportEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.WaterDraft
import com.jamesellette.trailmaster.core.model.WaterReport
import com.jamesellette.trailmaster.core.model.WaterReports
import com.jamesellette.trailmaster.core.model.WaterStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Community water reports (Session 23F): flowing, low or dry at a spring or tap. Like hazard reports they're
 * kept on the phone, so they show offline, and one made without signal goes up later ([WaterUploadWorker]).
 * Reading needs no account; reporting and flagging do.
 */
@Singleton
class WaterReportRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val dao: WaterReportDao,
    private val clock: Clock,
    private val scheduler: () -> Unit,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        account: AccountRepository,
        dao: WaterReportDao,
        clock: Clock,
    ) : this(SupabaseClient(account.config, OkHttpClient()), account, dao, clock, { WaterUploadWorker.schedule(context) })

    private val sendLock = Mutex()

    val available: Boolean get() = account.available

    /** Current reports in [bounds], from the phone's copy. */
    fun reports(bounds: BoundingBox): Flow<List<WaterReport>> =
        dao.inArea(clock.instant().minus(WaterReports.AGE_OUT), bounds.south, bounds.west, bounds.north, bounds.east)
            .map { rows -> rows.mapNotNull(::toModel) }

    /** Water dry markers already offered as reports. */
    fun offeredMarkers(): Flow<Set<Long>> = dao.offeredMarkers().map { it.toSet() }

    /** Reads current reports in [bounds] (at most [MAX_SPAN] degrees a side) into the phone's copy. */
    suspend fun refreshArea(bounds: BoundingBox) {
        if (!available || bounds.north - bounds.south > MAX_SPAN || bounds.east - bounds.west > MAX_SPAN) return
        val args = JSONObject().put("south", bounds.south).put("west", bounds.west).put("north", bounds.north).put("east", bounds.east)
        val rows = if (account.account.value != null) {
            account.authorized { token -> client.rpc(token, "water_reports_in_area", args) }
        } else {
            client.publicRpc("water_reports_in_area", args)
        } as? JSONArray ?: JSONArray()
        val fetched = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let(::parse) }
        dao.deleteOlderThan(clock.instant().minus(WaterReports.AGE_OUT))
        dao.replaceArea(bounds.south, bounds.west, bounds.north, bounds.east, fetched)
    }

    /** Keeps the report on the phone at once, then sends it (now, or when there's signal). */
    suspend fun report(draft: WaterDraft): String {
        if (account.account.value == null) throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Sign in first")
        val status = draft.status ?: throw LocatorException(LocatorException.Reason.REFUSED, "No status")
        val id = UUID.randomUUID().toString()
        dao.upsert(
            listOf(
                WaterReportEntity(
                    id = id,
                    poiId = draft.poi.id,
                    lat = draft.poi.point.latitude,
                    lon = draft.poi.point.longitude,
                    status = status.code,
                    note = draft.note.trim(),
                    observedAt = draft.observedAt,
                    reportedAt = clock.instant(),
                    synced = false,
                    mine = true,
                    markerId = draft.markerId,
                ),
            ),
        )
        draft.markerId?.let { markOffered(it) }
        runCatching { sendPending() }.onFailure { scheduler() }
        return id
    }

    /** "Not now" on a Water dry marker: it isn't offered again. */
    suspend fun markOffered(markerId: Long) = dao.markOffered(WaterMarkerOfferEntity(markerId, clock.instant()))

    /** Sends reports waiting on the phone; ones aged out before there was signal are dropped. */
    suspend fun sendPending(): Boolean = sendLock.withLock {
        account.account.value ?: return@withLock true
        val oldest = clock.instant().minus(WaterReports.AGE_OUT)
        for (r in dao.unsent()) {
            if (!r.observedAt.isAfter(oldest)) {
                dao.delete(r.id)
                continue
            }
            account.authorized { token ->
                val row = JSONObject()
                    .put("id", r.id)
                    .put("poi_id", r.poiId ?: JSONObject.NULL)
                    .put("lat", r.lat)
                    .put("lon", r.lon)
                    .put("status", r.status)
                    .put("note", r.note)
                    .put("observed_at", r.observedAt.toString())
                client.insert(token, TABLE, JSONArray().put(row), returning = null, ignoreDuplicates = true)
            }
            dao.upsert(listOf(r.copy(synced = true)))
        }
        true
    }

    /** Flags a report as wrong or abusive; it leaves this phone at once. */
    suspend fun flag(id: String, reason: HazardFlag) {
        account.authorized { token -> client.rpc(token, "flag_water_report", JSONObject().put("report", id).put("reason", reason.code)) }
        dao.delete(id)
    }

    /** Takes down one of this account's reports. */
    suspend fun takeDown(id: String) {
        val r = dao.get(id) ?: return
        if (r.synced) account.authorized { token -> client.delete(token, "$TABLE?id=eq.$id") }
        dao.delete(id)
    }

    /** Signing out or deleting the account: this account's reports leave the phone. */
    suspend fun forget() = dao.forgetMine()

    private fun parse(o: JSONObject): WaterReportEntity? {
        val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return null
        val status = WaterStatus.of(o.optString("status")) ?: return null
        return WaterReportEntity(
            id = id,
            poiId = o.optString("poi_id").takeIf { !o.isNull("poi_id") && it.isNotEmpty() },
            lat = o.optDouble("lat"),
            lon = o.optDouble("lon"),
            status = status.code,
            note = o.optString("note"),
            observedAt = time(o.optString("observed_at")) ?: return null,
            reportedAt = time(o.optString("reported_at")) ?: return null,
            synced = true,
            mine = o.optBoolean("mine"),
        )
    }

    private fun toModel(e: WaterReportEntity): WaterReport? = WaterStatus.of(e.status)?.let { status ->
        WaterReport(e.id, e.poiId, GeoPoint(e.lat, e.lon), status, e.note, e.observedAt, e.reportedAt, e.synced, e.mine)
    }

    private fun time(text: String): Instant? = runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

    internal companion object {
        const val TABLE = "water_reports"
        const val MAX_SPAN = 5.0
    }
}

/** Sends water reports made without signal, once there is some. */
@HiltWorker
class WaterUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val reports: WaterReportRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        reports.sendPending()
        Result.success()
    } catch (e: LocatorException) {
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
    }

    companion object {
        const val NAME = "water-upload"
        private const val MAX_ATTEMPTS = 20

        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<WaterUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
