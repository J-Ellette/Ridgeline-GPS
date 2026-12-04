/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.health

import android.content.Context
import android.os.Build
import androidx.hilt.work.HiltWorker
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.Calories
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.TrackPoint
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/** What Health Connect added to a hike, for the recording's page. */
data class HealthFigures(val averageHeartRate: Int?, val maxHeartRate: Int?, val steps: Long?)

/**
 * Hikes into Health Connect, and a watch's heart rate and steps back onto them (Session 19A).
 *
 * Each hike is written with stable client IDs ("ridgeline-hike-<id>-…"), so sending it again replaces
 * it instead of adding a second copy. Heart rate and steps are read when the hike's page is open
 * (Health Connect lets apps read only while they're in use, and a watch's readings can take a while
 * to arrive), never in the background.
 */
@Singleton
class HealthConnectHikes @Inject constructor(
    @ApplicationContext private val context: Context,
    private val health: HealthConnect,
    private val recordings: RecordingRepository,
    private val preferences: UserPreferencesRepository,
) {
    /** Writes the finished hike; false when Health Connect is off, missing, or the permission isn't granted. */
    suspend fun export(recordingId: Long): Boolean {
        if (!health.enabled()) return false
        val granted = health.granted()
        if (!granted.containsAll(HealthConnect.REQUIRED)) return false
        val rec = recordings.observeRecording(recordingId).first() ?: return false
        if (rec.status != RecordingStatus.FINISHED) return false
        val points = recordings.observeTrackPoints(recordingId).first().sortedBy { it.timestamp }
        if (points.size < 2) return false
        val start = minOf(rec.startedAt, points.first().timestamp)
        val end = maxOf(rec.endedAt ?: points.last().timestamp, points.last().timestamp)
        if (!end.isAfter(start)) return false
        val zone = ZoneId.systemDefault().rules
        val startZone = zone.getOffset(start)
        val endZone = zone.getOffset(end)
        val prefs = preferences.preferences.first()

        // Our own estimate only when the hike hasn't got a figure from a watch.
        val calories = rec.caloriesKcal ?: prefs.bodyWeightKg?.let { Calories.hiking(points, it) }?.takeIf { it > 0 }
        if (calories != null && rec.caloriesKcal == null) recordings.update(rec.copy(caloriesKcal = calories))

        val shareRoute = prefs.healthConnectRoutes && HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
        val route = if (shareRoute) {
            ExerciseRoute(
                points.filter { !it.timestamp.isBefore(start) && !it.timestamp.isAfter(end) }.map { p ->
                    ExerciseRoute.Location(
                        time = p.timestamp,
                        latitude = p.point.latitude,
                        longitude = p.point.longitude,
                        horizontalAccuracy = p.accuracyMeters?.let { Length.meters(it.toDouble()) },
                        altitude = p.point.elevationMeters?.let { Length.meters(it) },
                    )
                },
            )
        } else {
            null
        }
        val version = System.currentTimeMillis()
        fun meta(kind: String) = Metadata.activelyRecorded(PHONE, "ridgeline-hike-$recordingId-$kind", version)

        val records = buildList<Record> {
            add(
                ExerciseSessionRecord(
                    startTime = start, startZoneOffset = startZone, endTime = end, endZoneOffset = endZone,
                    metadata = meta("session"),
                    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
                    title = rec.name,
                    exerciseRoute = route,
                ),
            )
            if (HealthPermission.getWritePermission(DistanceRecord::class) in granted && rec.distanceMeters > 0) {
                add(DistanceRecord(start, startZone, end, endZone, Length.meters(rec.distanceMeters), meta("distance")))
            }
            if (HealthPermission.getWritePermission(ElevationGainedRecord::class) in granted && rec.ascentMeters > 0) {
                add(ElevationGainedRecord(start, startZone, end, endZone, Length.meters(rec.ascentMeters), meta("elevation")))
            }
            if (calories != null && HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class) in granted) {
                add(TotalCaloriesBurnedRecord(start, startZone, end, endZone, Energy.kilocalories(calories), meta("calories")))
            }
        }
        health.client.insertRecords(records)
        return true
    }

    /**
     * Reads the heart rate and steps another app (a watch's) recorded during the hike, puts the heart
     * rate on the track's points and the totals on the hike. Call while the app is in use. Null when
     * there's nothing to add.
     */
    suspend fun enrich(recordingId: Long): HealthFigures? {
        if (!health.enabled()) return null
        val granted = health.granted()
        val rec = recordings.observeRecording(recordingId).first() ?: return null
        val points = recordings.observeTrackPoints(recordingId).first().sortedBy { it.timestamp }
        if (points.size < 2) return null
        val range = TimeRangeFilter.between(points.first().timestamp, points.last().timestamp)
        val own = context.packageName

        var updated: Recording = rec
        if (HealthPermission.getReadPermission(HeartRateRecord::class) in granted) {
            val samples = readAll(HeartRateRecord::class, range)
                .filter { it.metadata.dataOrigin.packageName != own }
                .flatMap { it.samples }
                .sortedBy { it.time }
            if (samples.isNotEmpty()) {
                recordings.setHeartRates(HeartRates.match(points, samples.map { it.time to it.beatsPerMinute.toInt() }))
                updated = updated.copy(averageHeartRate = samples.map { it.beatsPerMinute }.average().toInt(), maxHeartRate = samples.maxOf { it.beatsPerMinute }.toInt())
            }
        }
        if (HealthPermission.getReadPermission(StepsRecord::class) in granted) {
            val steps = readAll(StepsRecord::class, range).filter { it.metadata.dataOrigin.packageName != own }.sumOf { it.count }
            if (steps > 0) updated = updated.copy(steps = steps)
        }
        if (updated == rec) return null
        recordings.update(updated)
        return HealthFigures(updated.averageHeartRate, updated.maxHeartRate, updated.steps)
    }

    private suspend fun <T : Record> readAll(type: kotlin.reflect.KClass<T>, range: TimeRangeFilter, origins: Set<DataOrigin> = emptySet()): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val response = health.client.readRecords(ReadRecordsRequest(type, range, origins, pageSize = 1000, pageToken = token))
            out += response.records
            token = response.pageToken
        } while (token != null)
        return out
    }

    companion object {
        private val PHONE = Device(type = Device.TYPE_PHONE, manufacturer = Build.MANUFACTURER, model = Build.MODEL)
    }
}

/** Matching a watch's heart-rate samples to the track's points by time. */
object HeartRates {
    /** Farther than this from every sample, a point gets no heart rate. */
    private const val MAX_GAP_MS = 60_000L

    /** Each point's nearest sample within a minute, by point ID. */
    fun match(points: List<TrackPoint>, samples: List<Pair<Instant, Int>>): Map<Long, Int> {
        if (samples.isEmpty()) return emptyMap()
        val sorted = samples.sortedBy { it.first }
        val times = sorted.map { it.first.toEpochMilli() }.toLongArray()
        val out = HashMap<Long, Int>()
        for (p in points) {
            val t = p.timestamp.toEpochMilli()
            var i = java.util.Arrays.binarySearch(times, t)
            if (i < 0) i = -i - 1
            val best = listOfNotNull(i.takeIf { it < times.size }, (i - 1).takeIf { it >= 0 }).minByOrNull { abs(times[it] - t) } ?: continue
            if (abs(times[best] - t) <= MAX_GAP_MS) out[p.id] = sorted[best].second
        }
        return out
    }
}

/** Sends a hike to Health Connect when it's stopped, through WorkManager so it survives the app closing. */
class HealthConnectOnFinish @Inject constructor(@ApplicationContext private val context: Context) : RecordingFinishedListener {
    override fun onRecordingFinished(recordingId: Long) {
        val request = OneTimeWorkRequestBuilder<HealthExportWorker>().setInputData(workDataOf(HealthExportWorker.KEY_ID to recordingId)).build()
        WorkManager.getInstance(context).enqueueUniqueWork("health-export-$recordingId", ExistingWorkPolicy.REPLACE, request)
    }
}

@HiltWorker
class HealthExportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val hikes: HealthConnectHikes,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, 0L).takeIf { it != 0L } ?: return Result.failure()
        // Health Connect off or no permission: nothing to do, not a failure to retry.
        return runCatching { hikes.export(id) }.fold({ Result.success() }, { if (runAttemptCount < 3) Result.retry() else Result.failure() })
    }

    companion object {
        const val KEY_ID = "recordingId"
    }
}
