/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.story

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.database.dao.StoryDao
import com.jamesellette.trailmaster.core.database.dao.TrackSpot
import com.jamesellette.trailmaster.core.database.entity.HikeWeatherEntity
import com.jamesellette.trailmaster.core.database.entity.ProgressCountedEntity
import com.jamesellette.trailmaster.core.database.entity.TrailProgressEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Coverage
import com.jamesellette.trailmaster.core.model.CoverageIndex
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeWeather
import com.jamesellette.trailmaster.core.model.LineProgress
import com.jamesellette.trailmaster.core.model.LineProgresses
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TrailProgress
import dagger.Binds
import dagger.Module
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Trails done in a trail region (a state), of how many are on the phone. */
data class RegionProgress(val code: String, val name: String, val total: Int, val done: Int)

/** One hike's line for Your map: its segments (never joined across a gap). */
data class HikeLine(val recordingId: Long, val segments: List<List<GeoPoint>>)

/**
 * Trail completion (Session 23G). A trail is done when this phone's hikes have come within 30 m of 90% of
 * it, checked at points every 25 m along it. Each hike is counted once, when it finishes (or, for hikes
 * from before this or imported from files, the next time the app starts); what it walked is kept per trail,
 * so hikes add up. A trail that becomes done joins the Done list, with the hike that finished it. Nothing
 * leaves the phone.
 */
@Singleton
class TrailProgressRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: StoryDao,
    private val trails: TrailRepository,
    private val recordings: RecordingRepository,
    private val clock: Clock,
) {
    private val lock = Mutex()
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun observe(trailId: String): Flow<TrailProgress?> = dao.observeProgress(trailId).map { it?.let(::model) }

    fun observeAll(): Flow<Map<String, TrailProgress>> = dao.observeAllProgress().map { rows -> rows.associate { it.trailId to model(it) } }

    fun observeRegions(): Flow<List<RegionProgress>> = dao.observeRegionsDone().map { rows ->
        rows.map { RegionProgress(it.code, it.name, it.total, it.done) }
    }

    /** Counts every finished hike not counted yet; returns how many trails became done. */
    suspend fun countNew(): Int = lock.withLock {
        withContext(Dispatchers.Default) {
            startOverIfNeeded()
            var done = 0
            while (true) {
                val ids = dao.uncounted()
                if (ids.isEmpty()) break
                for (id in ids) {
                    done += count(id)
                    dao.markCounted(ProgressCountedEntity(id))
                }
            }
            done
        }
    }

    /**
     * Progress along long lines walked a piece at a time (a long-distance route's sections, a historic
     * journey's segments): each part with how near a track must be to it.
     */
    suspend fun lineProgress(parts: List<Pair<List<GeoPoint>, Double>>): LineProgress =
        withContext(Dispatchers.Default) { LineProgresses.of(parts, tracksNear(parts)) }

    /** The finished hikes that come near [parts] (each with its radius), as their segments. */
    suspend fun tracksNear(parts: List<Pair<List<GeoPoint>, Double>>): List<List<List<GeoPoint>>> = withContext(Dispatchers.IO) {
        val box = BoundingBox.of(parts.flatMap { it.first }) ?: return@withContext emptyList()
        val pad = (parts.maxOfOrNull { it.second } ?: Coverage.WITHIN_METERS) / 111_000.0
        dao.recordingsIn(box.south - pad, box.west - pad, box.north + pad, box.east + pad).map { segments(dao.trackSpots(it)) }
    }

    /** Every finished hike's line, thinned for the map (Your map). */
    suspend fun allHikeLines(): List<HikeLine> = withContext(Dispatchers.IO) {
        val count = dao.trackPointCount()
        val every = (count / MAX_MAP_POINTS + 1).coerceAtLeast(1)
        dao.allTrackSpots(every).groupBy { it.recordingId }.map { (id, spots) -> HikeLine(id, segments(spots)) }
    }

    /** What [recordingId] adds to the trails it passes. Returns how many it finished. */
    private suspend fun count(recordingId: Long): Int {
        val spots = dao.trackSpots(recordingId)
        if (spots.size < 2) return 0
        val index = CoverageIndex().apply { addSegments(segments(spots)) }
        val box = BoundingBox.of(spots.map { GeoPoint(it.lat, it.lon) }) ?: return 0
        val pad = 0.0005
        val nearby = trails.trailsInArea(BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad), limit = 2_000).first()
        if (nearby.isEmpty()) return 0
        val existing = dao.progress(nearby.map { it.id }).associateBy { it.trailId }
        val hike = recordings.observeRecording(recordingId).first()
        val now = clock.instant()
        val rows = ArrayList<TrailProgressEntity>()
        val finished = ArrayList<String>()
        for (trail in nearby) {
            val samples = Coverage.samples(Coverage.trailLines(trail))
            if (samples.isEmpty()) continue
            val walked = Coverage.covered(samples, index)
            if (walked.none { it }) continue
            val old = existing[trail.id]?.takeIf { it.samples == samples.size }
            val before = old?.let { Coverage.unpack(it.bits, it.samples) } ?: BooleanArray(samples.size)
            val bits = BooleanArray(samples.size) { before[it] || walked[it] }
            val share = Coverage.share(bits)
            val becameDone = old?.doneAt == null && share >= Coverage.DONE_SHARE
            rows += TrailProgressEntity(
                trailId = trail.id,
                samples = samples.size,
                bits = Coverage.pack(bits),
                share = share,
                doneRecordingId = if (becameDone) recordingId else old?.doneRecordingId,
                doneAt = if (becameDone) hike?.endedAt ?: hike?.startedAt ?: now else old?.doneAt,
                updatedAt = now,
            )
            if (becameDone) finished += trail.id
        }
        if (rows.isNotEmpty()) dao.saveProgress(rows)
        // Done trails join the Done list (Session 12A), as if saved there by hand.
        for (id in finished) {
            if (SavedList.DONE !in trails.observeSavedLists(id).first()) trails.setSaved(id, SavedList.DONE, true)
        }
        return finished.size
    }

    /**
     * Starts over when a counted hike was deleted (what it walked can't be taken back out) or the trail files
     * changed (a trail's line, and so its points, may be different). The Done list is left as it is.
     */
    private suspend fun startOverIfNeeded() {
        val signature = dao.regionVersions().joinToString(",")
        val hikes = dao.recordingIds().toSet()
        val gone = dao.counted().any { it !in hikes }
        if (gone || prefs.getString(KEY_TRAILS, null) != signature) {
            dao.resetProgress()
            prefs.edit().putString(KEY_TRAILS, signature).apply()
        }
    }

    private fun model(e: TrailProgressEntity) = TrailProgress(e.trailId, e.share, e.doneRecordingId, e.doneAt)

    companion object {
        private const val PREFS = "trail_progress"
        private const val KEY_TRAILS = "trails"

        /** Your map draws at most about this many points of all the hikes together. */
        const val MAX_MAP_POINTS = 60_000

        /** A hike's points as its segments. */
        fun segments(spots: List<TrackSpot>): List<List<GeoPoint>> {
            val out = ArrayList<List<GeoPoint>>()
            var current = ArrayList<GeoPoint>()
            var segment: Int? = null
            for (s in spots) {
                if (segment != null && s.segment != segment) {
                    if (current.isNotEmpty()) out += current
                    current = ArrayList()
                }
                segment = s.segment
                current += GeoPoint(s.lat, s.lon)
            }
            if (current.isNotEmpty()) out += current
            return out
        }
    }
}

/** Counts finished hikes towards trail completion (Session 23G), after each hike and once at app start. */
@HiltWorker
class TrailProgressWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val progress: TrailProgressRepository,
    /** Session E03: each hike matched once more for the passport. */
    private val passport: PassportRepository,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { progress.countNew() }
        runCatching { passport.refresh() }
        return Result.success()
    }

    companion object {
        const val NAME = "trail-progress"

        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<TrailProgressWorker>().build())
        }
    }
}

/**
 * When a hike finishes (Session 23G): count it towards trail completion, and keep the forecast the phone had
 * for its start, for the hike's timeline. The forecast comes from what's already saved: nothing is fetched.
 */
@Singleton
class HikeStoryRecorder @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: StoryDao,
    private val recordings: RecordingRepository,
    private val weather: WeatherRepository,
) : RecordingFinishedListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onRecordingFinished(recordingId: Long) {
        TrailProgressWorker.enqueue(context)
        scope.launch { runCatching { keepWeather(recordingId) } }
    }

    internal suspend fun keepWeather(recordingId: Long) {
        val hike = recordings.observeRecording(recordingId).first() ?: return
        val start = recordings.observeTrackPoints(recordingId).first().minByOrNull { it.timestamp } ?: return
        val hour = weather.cached(start.point)?.hourAt(hike.startedAt) ?: return
        dao.saveWeather(HikeWeatherEntity(recordingId, hour.start, hour.temperatureC, hour.summary, hour.windKmh, hour.precipitationChance))
    }

    fun observe(recordingId: Long): Flow<HikeWeather?> = dao.observeWeather(recordingId).map { e ->
        e?.let { HikeWeather(it.recordingId, it.at, it.temperatureC, it.summary, it.windKmh, it.precipitationChance) }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class StoryModule {
    @Binds @IntoSet
    abstract fun countsFinishedHikes(impl: HikeStoryRecorder): RecordingFinishedListener
}
