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
import com.jamesellette.trailmaster.core.data.recording.KeptPointListener
import com.jamesellette.trailmaster.core.model.TrackPoint
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

/** One live-track position waiting to go up. */
data class QueuedPosition(val planId: String, val recordedAt: Instant, val latitude: Double, val longitude: Double, val accuracyMeters: Float?)

/**
 * Positions waiting for signal (Session 22), one line each in the app's no-backup folder, so they survive
 * the app being killed and go up in order once there's a connection. Capped at [MAX] (about a day at one a
 * minute): the oldest go first, because the contact cares most about the newest.
 */
@Singleton
class LivePositionQueue internal constructor(private val file: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(File(File(context.noBackupFilesDir, "locator"), "positions.txt"))

    @Synchronized
    fun add(position: QueuedPosition) {
        file.parentFile?.mkdirs()
        file.appendText(line(position) + "\n")
        if (file.length() > MAX * APPROX_LINE_BYTES) {
            val lines = file.readLines()
            if (lines.size > MAX) write(lines.takeLast(MAX))
        }
    }

    /** The oldest [limit] positions, without removing them. */
    @Synchronized
    fun peek(limit: Int): List<QueuedPosition> =
        if (!file.exists()) emptyList() else file.useLines { lines -> lines.mapNotNull(::parse).take(limit).toList() }

    /** Removes the first [count] positions (the ones [peek] gave, once they're sent or refused). */
    @Synchronized
    fun drop(count: Int) {
        if (!file.exists() || count <= 0) return
        write(file.readLines().filter { parse(it) != null }.drop(count))
    }

    /** Forgets every position for [planId] (the plan was closed or its live track turned off). */
    @Synchronized
    fun clear(planId: String) {
        if (!file.exists()) return
        write(file.readLines().filter { parse(it)?.planId.let { id -> id != null && id != planId } })
    }

    @Synchronized
    fun size(): Int = if (!file.exists()) 0 else file.useLines { it.count { line -> line.isNotBlank() } }

    private fun write(lines: List<String>) {
        if (lines.isEmpty()) {
            file.delete()
            return
        }
        val tmp = File(file.parentFile, file.name + ".part")
        tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun line(p: QueuedPosition) =
        listOf(p.planId, p.recordedAt.toEpochMilli(), p.latitude, p.longitude, p.accuracyMeters ?: "").joinToString(",")

    private fun parse(line: String): QueuedPosition? {
        val f = line.split(',')
        if (f.size != 5) return null
        return runCatching {
            QueuedPosition(f[0], Instant.ofEpochMilli(f[1].toLong()), f[2].toDouble(), f[3].toDouble(), f[4].takeIf { it.isNotEmpty() }?.toFloat())
        }.getOrNull()
    }

    companion object {
        const val MAX = 1500
        private const val APPROX_LINE_BYTES = 70L
    }
}

/** Starts the upload when there's something to send and a connection. */
interface LiveUploadScheduler {
    fun schedule()
}

@Singleton
class WorkManagerLiveUploadScheduler @Inject constructor(@ApplicationContext private val context: Context) : LiveUploadScheduler {
    override fun schedule() {
        val request = OneTimeWorkRequestBuilder<LiveUploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // One waiting run sends everything queued by the time it starts.
        WorkManager.getInstance(context).enqueueUniqueWork(LiveUploadWorker.NAME, ExistingWorkPolicy.KEEP, request)
    }
}

/**
 * The live track's side of the recorder (Session 22): while a recording runs and the trip plan is live,
 * one kept point a minute is queued and sent. Stopping the recording stops it; so do "I'm back", turning
 * live off, and the return time passing by 12 hours.
 */
@Singleton
class LiveTrackSender @Inject constructor(
    private val plans: Provider<TripPlanRepository>,
    private val queue: LivePositionQueue,
    private val scheduler: LiveUploadScheduler,
    private val clock: Clock,
) : KeptPointListener {
    @Volatile private var lastQueued: Instant? = null

    override fun onKeptPoint(point: TrackPoint) {
        val plan = plans.get().current() ?: return
        if (!plan.sendsPositions(clock.instant())) return
        val last = lastQueued
        if (last != null && Duration.between(last, point.timestamp) < INTERVAL) return
        lastQueued = point.timestamp
        queue.add(QueuedPosition(plan.id, point.timestamp, point.point.latitude, point.point.longitude, point.accuracyMeters))
        scheduler.schedule()
    }

    companion object {
        val INTERVAL: Duration = Duration.ofSeconds(60)
    }
}

/** Sends queued positions in batches. Positions the server refuses (plan closed, no Pro) are dropped. */
@HiltWorker
class LiveUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val uploader: LiveUploader,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (uploader.sendAll()) Result.success() else Result.retry()

    companion object {
        const val NAME = "live-track-upload"
    }
}

class LiveUploader @Inject constructor(
    private val account: AccountRepository,
    private val queue: LivePositionQueue,
) {
    private val client by lazy { SupabaseClient(account.config, okhttp3.OkHttpClient()) }

    /** True when the queue is empty (or can never be sent); false to try again later. */
    suspend fun sendAll(send: suspend (String, JSONArray) -> Unit = ::post): Boolean {
        repeat(MAX_BATCHES) {
            val batch = queue.peek(BATCH)
            if (batch.isEmpty()) return true
            val rows = JSONArray()
            batch.forEach { p ->
                rows.put(
                    JSONObject()
                        .put("plan_id", p.planId)
                        .put("recorded_at", p.recordedAt.toString())
                        .put("lat", p.latitude)
                        .put("lon", p.longitude)
                        .put("accuracy_m", p.accuracyMeters?.toDouble() ?: JSONObject.NULL),
                )
            }
            try {
                account.authorized { token -> send(token, rows) }
                queue.drop(batch.size)
            } catch (e: LocatorException) {
                when (e.reason) {
                    // Never going to be accepted: the plan was closed, live turned off, or no Pro.
                    LocatorException.Reason.REFUSED -> queue.drop(batch.size)
                    LocatorException.Reason.SIGNED_OUT -> {
                        queue.drop(queue.size())
                        return true
                    }
                    else -> return false
                }
            }
        }
        return queue.size() == 0
    }

    private suspend fun post(token: String, rows: JSONArray) {
        client.insert(token, "positions", rows, returning = null, ignoreDuplicates = true)
    }

    companion object {
        const val BATCH = 200
        const val MAX_BATCHES = 20
    }
}
