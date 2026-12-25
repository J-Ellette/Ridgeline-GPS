/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.recording

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.PressureTrend
import com.jamesellette.trailmaster.core.model.PressureReading
import com.jamesellette.trailmaster.core.model.AltitudeBlender
import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.model.Fix
import com.jamesellette.trailmaster.core.model.FixDecision
import com.jamesellette.trailmaster.core.model.FixQuality
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.PhysicalAccumulator
import com.jamesellette.trailmaster.core.model.PhysicalStats
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingMode
import com.jamesellette.trailmaster.core.model.EnvironmentalReading
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.StatsAccumulator
import com.jamesellette.trailmaster.core.model.TrackFilter
import com.jamesellette.trailmaster.core.model.TrackPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the watch can tell a running recording to do (Session 24). */
enum class RemoteCommand { PAUSE, RESUME, STOP }

/** What the recorder is doing (Session 18A). */
sealed interface RecorderState {
    data object Idle : RecorderState

    data class Active(
        val recordingId: Long,
        val name: String,
        val startedAt: Instant,
        val paused: Boolean,
        val mode: RecordingMode,
        val stats: LiveStats,
        val quality: FixQuality,
        /** The segment points are going to now. */
        val segment: Int,
        /** Heart rate, calories, steps (Session 19B). */
        val physical: PhysicalStats = PhysicalStats(),
    ) : RecorderState
}

/**
 * The GPS recorder (Session 18A). The UI calls [start], [pause], [resume] and [stop], which drive
 * [RecordingService]; the service feeds fixes and pressure readings back here. Every kept point is
 * written to Room as it arrives, so a crash, a kill or a reboot loses nothing; [stop] finishes the
 * recording with its final stats.
 */
@Singleton
class Recorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recordings: RecordingRepository,
    private val clock: Clock,
    private val finishedListeners: Set<@JvmSuppressWildcards RecordingFinishedListener>,
    private val preferences: UserPreferencesRepository,
    private val pointListeners: Set<@JvmSuppressWildcards KeptPointListener>,
) {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    private val lock = Mutex()
    private var filter = TrackFilter(RecordingMode.HIGH_ACCURACY)
    private var stats = StatsAccumulator()
    private val altitude = AltitudeBlender()
    private var baroMeters: Double? = null
    private var externalPressureAt: Long? = null
    private var externalPressure = false
    private var lastEnvironmental: EnvironmentalReading? = null

    // The weather barometer (Session 21A): sea-level pressure from the sensor and the GPS's own altitude
    // (not the blended one, which follows the barometer and would hide a falling glass).
    private val pressureTrend = PressureTrend()
    private var gpsAltitude: Double? = null
    private var gpsAltitudeAt: Long? = null
    private var gpsAltitudeAccuracy: Float? = null
    private var gpsAltitudeAvailable = false
    private val _pressure = MutableStateFlow<PressureReading?>(null)

    /** The barometer's sea-level pressure and its three-hour trend while recording; null without a barometer. */
    val pressure: StateFlow<PressureReading?> = _pressure.asStateFlow()
    private var lastFixAt: Instant? = null
    private var keptSinceSave = 0
    /** The first kept point since [begin]: it goes in the segment [begin] chose. */
    private var firstSinceBegin = true

    /** The next kept point starts a new segment (after a pause). */
    private var segmentPending = false

    private var physical = PhysicalAccumulator(null)

    /** The latest heart rate and when it goes stale: until then it goes on each point. */
    private var lastHeartRate: Pair<Int, Instant>? = null

    // --- The UI's side: these start or command the service. ---

    /** Starts recording (or resumes [resumeId], an interrupted recording). */
    fun start(mode: RecordingMode, resumeId: Long? = null) = command(RecordingService.ACTION_START) {
        putExtra(RecordingService.EXTRA_MODE, mode.name)
        resumeId?.let { putExtra(RecordingService.EXTRA_RESUME_ID, it) }
    }

    fun pause() = command(RecordingService.ACTION_PAUSE)

    fun resume() = command(RecordingService.ACTION_RESUME)

    fun stop() = command(RecordingService.ACTION_STOP)

    private val _remote = MutableSharedFlow<RemoteCommand>(extraBufferCapacity = 8)

    /** For the running [RecordingService]. */
    internal val remoteCommands: SharedFlow<RemoteCommand> = _remote.asSharedFlow()

    /**
     * Pause, resume or stop from the watch (Session 24), with the app perhaps not on screen. Handed to the
     * service already running rather than started through Android, which can refuse a background start and
     * would then end the recording. Returns whether the recorder got there.
     */
    suspend fun remotely(command: RemoteCommand): Boolean {
        fun done(s: RecorderState) = when (command) {
            RemoteCommand.PAUSE -> s is RecorderState.Active && s.paused
            RemoteCommand.RESUME -> s is RecorderState.Active && !s.paused
            RemoteCommand.STOP -> s is RecorderState.Idle
        }
        if (done(_state.value)) return true
        if (_state.value !is RecorderState.Active) return false
        _remote.tryEmit(command)
        return withTimeoutOrNull(REMOTE_TIMEOUT_MS) { _state.first(::done) } != null
    }

    /** A sensor permission was just granted (steps, Session 19B): the service starts using it. */
    fun refreshSensors() {
        if (_state.value is RecorderState.Active) command(RecordingService.ACTION_SENSORS)
    }

    /**
     * Drops a field marker at the latest position (Session 18B), saved straight to the database.
     * Returns false when there's no recording or no position yet.
     */
    suspend fun dropMarker(kind: MarkerKind, label: String): Boolean {
        val active = _state.value as? RecorderState.Active ?: return false
        val at = active.stats.position ?: return false
        recordings.addMarker(
            FieldMarker(
                recordingId = active.recordingId,
                time = clock.instant(),
                point = at.copy(elevationMeters = active.stats.altitudeMeters ?: at.elevationMeters),
                kind = kind,
                label = label.trim().take(MAX_LABEL),
            ),
        )
        return true
    }

    private fun command(action: String, extras: Intent.() -> Unit = {}) {
        val intent = Intent(context, RecordingService::class.java).setAction(action).apply(extras)
        ContextCompat.startForegroundService(context, intent)
    }

    /** A recording left unfinished (the app was killed or the phone restarted), if no recording is running. */
    suspend fun unfinished(): Recording? {
        if (_state.value is RecorderState.Active) return null
        val rec = recordings.findUnfinished() ?: return null
        // The saved totals lag by up to SAVE_EVERY points: count them again from the points themselves.
        return rec.withStats(StatsAccumulator.of(recordings.observeTrackPoints(rec.id).first()))
    }

    /** Marks an interrupted recording finished as it is, with stats from its saved points. */
    suspend fun finishUnfinished(id: Long) {
        val rec = recordings.observeRecording(id).first() ?: return
        val points = recordings.observeTrackPoints(id).first()
        val s = StatsAccumulator.of(points)
        // It ended at its last saved point, not when "Finish it" was tapped.
        val ended = rec.endedAt ?: points.maxOfOrNull { it.timestamp } ?: clock.instant()
        recordings.update(rec.withStats(s).copy(status = RecordingStatus.FINISHED, endedAt = ended))
        finishedListeners.forEach { runCatching { it.onRecordingFinished(id) } }
    }

    // --- The service's side. ---

    /** Begins a new recording, or picks up [resumeId] where its saved points end (a gap follows). */
    internal suspend fun begin(mode: RecordingMode, resumeId: Long?): Long = lock.withLock {
        filter = TrackFilter(mode)
        stats = StatsAccumulator()
        firstSinceBegin = true
        segmentPending = false
        keptSinceSave = 0
        lastHeartRate = null
        lastEnvironmental = null
        externalPressureAt = null
        externalPressure = false
        baroMeters = null
        physical = PhysicalAccumulator(preferences.preferences.first().bodyWeightKg)
        synchronized(pressureTrend) { pressureTrend.clear() }
        gpsAltitude = null
        gpsAltitudeAt = null
        gpsAltitudeAccuracy = null
        gpsAltitudeAvailable = false
        _pressure.value = null
        val existing = resumeId?.let { recordings.observeRecording(it).first() }
        val id: Long
        val name: String
        val startedAt: Instant
        var segment = 0
        if (existing != null) {
            id = existing.id
            name = existing.name
            startedAt = existing.startedAt
            val points = recordings.observeTrackPoints(id).first()
            // Rebuild the stats from what was saved, then carry on in a new segment so the gap shows.
            var seg = -1
            points.forEach { p ->
                stats.add(p.timestamp, p.point, p.point.elevationMeters, p.accuracyMeters, newSegment = p.segment != seg)
                seg = p.segment
            }
            segment = (points.maxOfOrNull { it.segment } ?: -1) + 1
            physical.restore(existing.averageHeartRate, existing.maxHeartRate, points.count { it.heartRate != null }, existing.caloriesKcal, existing.steps)
            recordings.update(existing.copy(status = RecordingStatus.RECORDING, endedAt = null))
        } else {
            startedAt = clock.instant()
            name = defaultName(startedAt)
            id = recordings.start(name)
        }
        _state.value = RecorderState.Active(id, name, startedAt, paused = false, mode = mode, stats = stats.stats, quality = FixQuality.NONE, segment = segment)
        id
    }

    /** A fix from the GPS, with its altitude and vertical accuracy if it has them. */
    internal suspend fun onFix(fix: Fix, vertAccuracy: Float?) = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        lastFixAt = fix.time
        val alt = altitude.update(fix.point.elevationMeters, vertAccuracy, baroMeters)
        gpsAltitudeAvailable = fix.point.elevationMeters != null
        gpsAltitudeAccuracy = vertAccuracy
        gpsAltitudeAt = fix.time.toEpochMilli()
        if (gpsAltitudeAvailable && vertAccuracy != null && vertAccuracy <= PressureTrend.ALTITUDE_ACCURACY_METERS) {
            val raw = fix.point.elevationMeters!!
            gpsAltitude = gpsAltitude?.let { it + (raw - it) * GPS_ALTITUDE_SMOOTHING } ?: raw
        }
        val decision = if (active.paused) null else filter.accept(fix)
        var segment = active.segment
        if (decision is FixDecision.Keep) {
            // A gap or a pause starts a new segment, except for the first point since begin(), which
            // already has its own (0 for a new recording, the next one after a restart).
            val newSegment = firstSinceBegin || decision.newSegment || segmentPending
            if (newSegment && !firstSinceBegin) segment = active.segment + 1
            firstSinceBegin = false
            segmentPending = false
            val point = fix.point.copy(elevationMeters = alt)
            val environment = lastEnvironmental?.fresh(clock.instant().toEpochMilli())
            val kept = TrackPoint(
                recordingId = active.recordingId,
                timestamp = fix.time,
                point = point,
                accuracyMeters = fix.accuracyMeters,
                speedMetersPerSecond = fix.speedMetersPerSecond,
                bearingDegrees = fix.bearingDegrees,
                segment = segment,
                heartRate = lastHeartRate?.takeIf { clock.instant() <= it.second }?.first,
                // FIT's cadence for walking and running counts strides (each foot once), half the steps.
                cadence = physical.stats.cadence?.let { (it + 1) / 2 },
                temperatureC = environment?.temperatureC,
                humidityPercent = environment?.humidityPercent,
                pressureHpa = environment?.pressureHpa,
            )
            recordings.addTrackPoint(kept)
            pointListeners.forEach { runCatching { it.onKeptPoint(kept) } }
            physical.point(kept)
            stats.add(fix.time, point, alt, fix.accuracyMeters, newSegment)
            if (++keptSinceSave >= SAVE_EVERY) {
                keptSinceSave = 0
                save(active.recordingId, RecordingStatus.RECORDING)
            }
        } else {
            stats.seen(fix.point, fix.accuracyMeters)
        }
        _state.value = active.copy(stats = stats.stats, quality = FixQuality.of(fix.accuracyMeters, 0), segment = segment, physical = physical.stats)
    }

    /** A reading from a heart-rate strap (Session 19B) or the watch (Session 24), good for [fresh]. Counted while recording, not while paused. */
    internal suspend fun onHeartRate(bpm: Int, fresh: Duration = HEART_RATE_FRESH) = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        if (active.paused) return@withLock
        val now = clock.instant()
        lastHeartRate = bpm to now.plus(fresh)
        physical.heartRate(bpm, now.toEpochMilli())
        _state.value = active.copy(physical = physical.stats)
    }

    /** The phone's step counter, a total since it booted (Session 19B). */
    internal suspend fun onSteps(total: Long) = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        if (active.paused) return@withLock
        physical.stepCounter(total, clock.instant().toEpochMilli())
        _state.value = active.copy(physical = physical.stats)
    }

    internal suspend fun onEnvironmental(reading: EnvironmentalReading) = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        if (active.paused) return@withLock
        lastEnvironmental = reading
    }

    /** The barometer: its altitude, metres, and the pressure it read, hPa. */
    internal fun onPressure(altitudeMeters: Double, hpa: Double, external: Boolean = false) {
        if (external && (_state.value as? RecorderState.Active)?.paused != false) return
        baroMeters = altitudeMeters
        externalPressure = external
        externalPressureAt = if (external) clock.instant().toEpochMilli() else null
        // The sensor's thread; a new recording clears the trend on another.
        synchronized(pressureTrend) {
            pressureTrend.add(clock.instant().toEpochMilli(), hpa, if (gpsAltitudeAvailable) gpsAltitude else null, gpsAltitudeAccuracy, gpsAltitudeAt)
            publishPressure()
        }
    }

    /** Every few seconds: notices when the fix has gone (a canyon, a building, the phone in a pocket). */
    internal fun tick() {
        val active = _state.value as? RecorderState.Active ?: return
        externalPressureAt?.let { if (clock.instant().toEpochMilli() - it > EnvironmentalReading.FRESH_MILLIS) { baroMeters = null; externalPressureAt = null } }
        val since = lastFixAt?.let { Duration.between(it, clock.instant()).toMillis() }
        val quality = FixQuality.of(active.stats.accuracyMeters, since)
        if (quality != active.quality) _state.value = active.copy(quality = quality)
        synchronized(pressureTrend) { publishPressure() }
    }

    private fun publishPressure() {
        val outlook = pressureTrend.outlook(clock.instant().toEpochMilli())
        if (outlook.latestStationHpa == null) return
        val reading = PressureReading(outlook.latestSeaLevelHpa, outlook.change3hHpa, outlook.tendency, outlook.latestStationHpa, outlook, externalPressure)
        if (reading != _pressure.value) _pressure.value = reading
    }

    internal suspend fun pauseRecording() = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        save(active.recordingId, RecordingStatus.PAUSED)
        physical.breakStretch()
        lastHeartRate = null
        _state.value = active.copy(paused = true)
    }

    internal suspend fun resumeRecording() = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock
        filter.breakSegment()
        segmentPending = true
        recordings.observeRecording(active.recordingId).first()?.let { recordings.update(it.copy(status = RecordingStatus.RECORDING)) }
        _state.value = active.copy(paused = false)
    }

    /** Finishes the recording; returns its ID. */
    internal suspend fun finish(): Long? = lock.withLock {
        val active = _state.value as? RecorderState.Active ?: return@withLock null
        save(active.recordingId, RecordingStatus.FINISHED, ended = clock.instant())
        _state.value = RecorderState.Idle
        _finished.value = active.recordingId
        finishedListeners.forEach { runCatching { it.onRecordingFinished(active.recordingId) } }
        active.recordingId
    }

    private val _finished = MutableStateFlow<Long?>(null)

    /** The recording just finished (the UI opens its page), until [consumeFinished]. */
    val finished: StateFlow<Long?> = _finished.asStateFlow()

    fun consumeFinished() {
        _finished.value = null
    }

    private suspend fun save(id: Long, status: RecordingStatus, ended: Instant? = null) {
        val rec = recordings.observeRecording(id).first() ?: return
        val p = physical.stats
        recordings.update(
            rec.withStats(stats.stats).copy(
                status = status,
                endedAt = ended ?: rec.endedAt,
                averageHeartRate = p.averageHeartRate ?: rec.averageHeartRate,
                maxHeartRate = p.maxHeartRate ?: rec.maxHeartRate,
                steps = p.steps ?: rec.steps,
                caloriesKcal = p.caloriesKcal ?: rec.caloriesKcal,
            ),
        )
    }

    private fun Recording.withStats(s: LiveStats) =
        copy(distanceMeters = s.distanceMeters, movingTimeMillis = s.movingMillis, ascentMeters = s.ascentMeters, descentMeters = s.descentMeters)

    private fun defaultName(at: Instant): String {
        val local = at.atZone(java.time.ZoneId.systemDefault())
        val part = when (local.hour) {
            in 5..11 -> "Morning"
            in 12..16 -> "Afternoon"
            in 17..20 -> "Evening"
            else -> "Night"
        }
        return "$part hike, ${local.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))}"
    }

    companion object {
        /** How much of each new GPS altitude goes into the smoothed one the barometer uses. */
        private const val GPS_ALTITUDE_SMOOTHING = 0.1

        /** The recording's stats are saved with every this many kept points (and on pause and stop). */
        const val SAVE_EVERY = 15
        const val MAX_LABEL = 120

        /** A strap reading older than this isn't put on a point (the strap dropped out). */
        val HEART_RATE_FRESH: Duration = Duration.ofSeconds(5)

        /** The watch sends its readings every few seconds, in batches with its screen off. */
        val WATCH_HEART_RATE_FRESH: Duration = Duration.ofSeconds(15)
        private const val REMOTE_TIMEOUT_MS = 4_000L
    }
}
