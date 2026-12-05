/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.Follower
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.OffRouteMonitor
import com.jamesellette.trailmaster.core.model.PoiCategory
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The line being followed, loaded from its route, trail or recording. */
data class FollowLine(val target: FollowTarget, val points: List<GeoPoint>, val waypoints: List<NamedPoint>)

/**
 * Follow mode (Session 20A): a route, a trail, a recording, the way back to the start or a point. The
 * target is kept in the preferences, so it survives the app being killed with the recording. The
 * recording service hands every position to [onRecorder], which works out the guidance and sounds the
 * off-route and back-on-route alerts; the Record tab shows [guidance]. Following ends with the recording.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RouteFollower @Inject constructor(
    private val preferences: UserPreferencesRepository,
    private val routes: RouteRepository,
    private val trails: TrailRepository,
    private val recordings: RecordingRepository,
    private val pois: PoiRepository,
    private val alerts: NavigationAlerts,
    private val clock: Clock,
) : RecordingFinishedListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()

    /** What's being followed, or null. */
    val target: StateFlow<FollowTarget?> = preferences.preferences.map { it.following }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The target's line (empty points for a point), once loaded; null when nothing is followed or it's gone. */
    val line: StateFlow<FollowLine?> = target.mapLatest { t -> t?.let { runCatching { load(it) }.getOrNull() } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val _guidance = MutableStateFlow<Guidance?>(null)

    /** Where the hiker is relative to the target, updated with each position while recording. */
    val guidance: StateFlow<Guidance?> = _guidance.asStateFlow()

    private var follower: Follower? = null
    private var followerLine: FollowLine? = null
    private var profile: ElevationProfile? = null

    /** Starts following [target] (from a trail or route page, or the Record tab). */
    suspend fun follow(target: FollowTarget) = preferences.setFollowing(target)

    /** Back along the current recording's track to its start. */
    suspend fun returnToStart(recordingId: Long, name: String) =
        follow(FollowTarget(FollowKind.RETURN, "$recordingId:${clock.millis()}", name))

    /** Stops following. */
    suspend fun stop() {
        preferences.setFollowing(null)
        lock.withLock {
            follower = null
            followerLine = null
            profile = null
            _guidance.value = null
        }
        alerts.clear()
    }

    /** The line's elevation profile, measured on the phone (it needs the elevation tiles), for better times. */
    fun setProfile(forLine: FollowLine, profile: ElevationProfile?) {
        scope.launch {
            lock.withLock {
                if (followerLine != forLine) return@withLock
                this@RouteFollower.profile = profile
                follower?.setProfile(profile)
            }
        }
    }

    /** A new recorder state from the recording service: the guidance and any alert. */
    suspend fun onRecorder(state: RecorderState.Active) {
        val position = state.stats.position ?: return
        val current = line.value ?: return
        val settings = preferences.preferences.first()
        val event = lock.withLock {
            if (follower == null || followerLine != current) {
                followerLine = current
                follower = Follower(current.target, current.points, current.waypoints, settings.offRoute, settings.hikingPace, profile)
                alerts.clear()
            }
            val f = follower ?: return
            // Paused: still show where the line is, but don't sound alerts for a rest stop.
            val (g, e) = f.update(position, state.stats.accuracyMeters, clock.instant(), state.stats.movingMillis)
            _guidance.value = g
            if (state.paused) null else e?.let { it to g }
        }
        event?.let { (e, g) ->
            when (e) {
                OffRouteMonitor.Event.OFF_ROUTE -> alerts.offRoute(g, settings.offRoute, settings.unitSystem)
                OffRouteMonitor.Event.BACK_ON_ROUTE -> alerts.backOnRoute(g, settings.offRoute)
            }
        }
    }

    /** The recording finished: following ends with it. */
    override fun onRecordingFinished(recordingId: Long) {
        scope.launch { stop() }
    }

    private suspend fun load(t: FollowTarget): FollowLine? = when (t.kind) {
        FollowKind.POINT -> t.point?.let { FollowLine(t, emptyList(), listOf(NamedPoint(t.name, it))) }
        FollowKind.ROUTE -> routes.observeRoute(t.id.toLong()).first()?.let { r ->
            val named = r.waypoints.filter { !it.name.isNullOrBlank() }.map { NamedPoint(it.name!!, it.point) }
            line(t, r.geometry.ifEmpty { r.waypoints.sortedBy { it.order }.map { it.point } }, named)
        }
        FollowKind.TRAIL -> trails.observeTrail(t.id).first()?.let { trail ->
            line(t, trail.geometry, stopsNear(trail.geometry))
        }
        FollowKind.RECORDING -> {
            val points = recordings.observeTrackPoints(t.id.toLong()).first().sortedBy { it.timestamp }.map { it.point }
            val markers = recordings.observeMarkers(t.id.toLong()).first().map { NamedPoint(it.label, it.point) }
            line(t, points, markers)
        }
        FollowKind.RETURN -> {
            val (id, until) = t.id.split(':').let { it[0].toLong() to it.getOrNull(1)?.toLongOrNull() }
            val points = recordings.observeTrackPoints(id).first()
                .filter { until == null || it.timestamp.toEpochMilli() <= until }
                .sortedBy { it.timestamp }.map { it.point }
            val markers = recordings.observeMarkers(id).first().map { NamedPoint(it.label, it.point) }
            // Walked backwards: the line is the track reversed, ending where it began.
            line(t.copy(reversed = false), points.asReversed(), markers)
        }
    }

    private fun line(t: FollowTarget, points: List<GeoPoint>, waypoints: List<NamedPoint>): FollowLine? {
        // Repeated points (a pause in a recording) don't help and make zero-length segments.
        val clean = points.fold(ArrayList<GeoPoint>()) { acc, p -> if (acc.lastOrNull() != p) acc.add(p); acc }
        if (clean.size < 2) return null
        return FollowLine(t, if (t.reversed) clean.asReversed() else clean, waypoints)
    }

    /** Named water, camps, shelters and trailheads near a trail, as its waypoints. */
    private suspend fun stopsNear(line: List<GeoPoint>): List<NamedPoint> {
        val b = BoundingBox.of(line) ?: return emptyList()
        val pad = 0.002
        val area = BoundingBox((b.south - pad).coerceAtLeast(-90.0), (b.west - pad).coerceAtLeast(-180.0), (b.north + pad).coerceAtMost(90.0), (b.east + pad).coerceAtMost(180.0))
        return runCatching { pois.poisInArea(area, STOP_CATEGORIES, limit = 500).first() }.getOrDefault(emptyList())
            .filter { it.name.isNotBlank() }
            .map { NamedPoint(it.name, it.point) }
    }

    private companion object {
        val STOP_CATEGORIES = setOf(
            PoiCategory.DRINKING_WATER, PoiCategory.SPRING, PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.SHELTER,
            PoiCategory.TRAILHEAD_PARKING, PoiCategory.FIRE_LOOKOUT, PoiCategory.PEAK, PoiCategory.VIEWPOINT,
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class FollowModule {
    @Binds @IntoSet
    abstract fun endsWithRecording(impl: RouteFollower): RecordingFinishedListener
}
