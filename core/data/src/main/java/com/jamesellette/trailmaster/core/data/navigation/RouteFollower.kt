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
import com.jamesellette.trailmaster.core.model.Announcement
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.CuePlan
import com.jamesellette.trailmaster.core.model.CueState
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.PlannedLeg
import com.jamesellette.trailmaster.core.model.RouteDraft
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.model.RouteWarnings
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.Follower
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.OffRouteMonitor
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Retrace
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
import kotlinx.coroutines.Job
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

/**
 * The line being followed, loaded from its route, trail or recording. Following your track back (Session
 * 23H) carries the [gaps] in it: pauses walked on from and lost GPS, crossed by a straight line.
 */
data class FollowLine(
    val target: FollowTarget,
    val points: List<GeoPoint>,
    val waypoints: List<NamedPoint>,
    val gaps: List<com.jamesellette.trailmaster.core.model.TrackGap> = emptyList(),
)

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
    private val cueFinder: TurnCueFinder,
    private val spoken: SpokenCues,
    private val waker: ScreenWaker,
    /** A historic walk's story stops (Session 23G). */
    private val historic: com.jamesellette.trailmaster.core.data.historic.HistoricRepository,
    /** Tide-limited sections (Session D01). */
    private val tides: com.jamesellette.trailmaster.core.data.hazards.TideRepository,
    /** An expedition's place along its route, to resume on the right leg (Session E02). */
    private val resume: FollowResume,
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

    private val _profile = MutableStateFlow<ElevationProfile?>(null)

    /** The followed line's elevation profile, once measured: the profile ahead on the Record tab (Session 20B). */
    val profileFlow: StateFlow<ElevationProfile?> = _profile.asStateFlow()

    private val _warnings = MutableStateFlow<List<RouteWarning>>(emptyList())

    /** The difficult sections along the followed line, in metres along it (Session 20B). */
    val warnings: StateFlow<List<RouteWarning>> = _warnings.asStateFlow()

    private val _cues = MutableStateFlow(CuePlan.EMPTY)

    /** The junction cues found so far along the followed line (Session 20B), for the map. */
    val cues: StateFlow<CuePlan> = _cues.asStateFlow()

    // Junction cues (Session 20B): matched a window at a time ahead of the hiker. Guarded by [lock].
    private var cueJob: Job? = null
    private var cueState = CueState.OFF
    private var cueWindows = mutableListOf<ClosedFloatingPointRange<Double>>()
    private var cueMissingData = false
    private var baseWarnings: List<RouteWarning> = emptyList()
    private var matchedHazards: List<RouteWarning> = emptyList()
    private var warningsJob: Job? = null
    private var pendingProfile: Pair<FollowLine, ElevationProfile?>? = null

    /** An off-route alert held back in a track gap, so its "back on route" is held back too. */
    @Volatile private var quietOffRoute = false

    /** Starts following [target] (from a trail or route page, or the Record tab). */
    suspend fun follow(target: FollowTarget) = preferences.setFollowing(target)

    /** Back along the current recording's track to its start. */
    suspend fun returnToStart(recordingId: Long, name: String) =
        follow(FollowTarget(FollowKind.RETURN, "$recordingId:${clock.millis()}", name))

    /** Stops following. */
    suspend fun stop() {
        preferences.setFollowing(null)
        lock.withLock { reset(null) }
        alerts.clear()
        spoken.release()
    }

    /** Forgets everything about the last line; [line] is the new one (or none). Under [lock]. */
    private fun reset(line: FollowLine?) {
        cueJob?.cancel()
        warningsJob?.cancel()
        cueJob = null
        warningsJob = null
        follower = null
        followerLine = line
        profile = null
        if (line == null) pendingProfile = null
        cueState = CueState.OFF
        cueWindows = mutableListOf()
        cueMissingData = false
        baseWarnings = emptyList()
        matchedHazards = emptyList()
        _guidance.value = null
        _profile.value = null
        _warnings.value = emptyList()
        _cues.value = CuePlan.EMPTY
    }

    /** The line's elevation profile, measured on the phone (it needs the elevation tiles), for better times. */
    fun setProfile(forLine: FollowLine, profile: ElevationProfile?) {
        scope.launch {
            lock.withLock {
                if (followerLine != forLine) {
                    // Measured before the first position: kept for when following starts.
                    pendingProfile = forLine to profile
                    return@withLock
                }
                this@RouteFollower.profile = profile
                _profile.value = profile
                follower?.setProfile(profile)
                // Very steep stretches come from the profile.
                startWarnings(forLine, profile)
            }
        }
    }

    /** A new recorder state from the recording service: the guidance and any alert. */
    suspend fun onRecorder(state: RecorderState.Active) {
        val position = state.stats.position ?: return
        val current = line.value ?: return
        val settings = preferences.preferences.first()
        val resumeAlong = if (follower == null || followerLine != current) runCatching { resume.resumeAlong(current.target) }.getOrNull() else null
        val step = lock.withLock {
            if (follower == null || followerLine != current) {
                val keepProfile = profile.takeIf { followerLine == current } ?: pendingProfile?.takeIf { it.first == current }?.second
                reset(current)
                profile = keepProfile
                _profile.value = keepProfile
                follower = Follower(current.target, current.points, current.waypoints, settings.offRoute, settings.hikingPace, keepProfile, resumeAlong).also { f ->
                    if (current.target.kind != FollowKind.POINT && current.points.size >= 2) {
                        cueState = if (settings.navigation.turnCues) CueState.WORKING else CueState.OFF
                        f.setCues(CuePlan.EMPTY, cueState)
                        startWarnings(current, keepProfile)
                    }
                }
                alerts.clear()
            }
            val f = follower ?: return
            val step = f.update(position, state.stats.accuracyMeters, clock.instant(), state.stats.movingMillis)
            _guidance.value = step.guidance
            f.alongMeters?.let { along -> resume.onAlong(current.target, along) }
            if (settings.navigation.turnCues) f.alongMeters?.let { along -> moreCues(current, along) }
            step
        }
        // Paused: still show where the line is, but don't sound alerts or cues for a rest stop.
        if (state.paused) return
        val nav = settings.navigation
        val say = nav.spoken && !alerts.quiet()
        val g = step.guidance
        // Session 23H: in a gap in your own track the line is a straight guess, so being off it says little.
        val event = step.event?.let { e ->
            when (e) {
                OffRouteMonitor.Event.OFF_ROUTE -> if (current.gaps.isNotEmpty() && Retrace.inGap(current.gaps, g.alongMeters)) {
                    quietOffRoute = true
                    null
                } else {
                    quietOffRoute = false
                    e
                }
                OffRouteMonitor.Event.BACK_ON_ROUTE -> if (quietOffRoute) {
                    quietOffRoute = false
                    null
                } else {
                    e
                }
            }
        }
        event?.let { e ->
            when (e) {
                OffRouteMonitor.Event.OFF_ROUTE -> {
                    alerts.offRoute(g, settings.offRoute, settings.unitSystem)
                    if (say) spoken.say(alerts.saidOffRoute(g, settings.unitSystem))
                }
                OffRouteMonitor.Event.BACK_ON_ROUTE -> {
                    alerts.backOnRoute(g, settings.offRoute)
                    if (say) spoken.say(alerts.saidBackOnRoute())
                }
            }
            if (nav.batterySavingScreen) waker.wake()
        }
        for (a in step.announcements) {
            if (a is Announcement.Junction && !nav.turnCues) continue
            if (a is Announcement.Waypoint && !nav.waypointCues) continue
            alerts.cue(a, settings.unitSystem, settings.offRoute)
            if (say) spoken.say(alerts.words(a, UnitFormatter(settings.unitSystem), spoken = true))
            // Session 23G: at a historic stop, the book's own words, if the hiker turned that on.
            if (say && nav.storyPassages && a is Announcement.Waypoint) a.point.story?.takeIf { it.isNotBlank() }?.let(spoken::say)
            if (nav.batterySavingScreen) waker.wake()
        }
    }

    /**
     * Matches the next window of the line to the trail network when the hiker nears the end of what's been
     * matched (or is somewhere not yet matched, having joined part-way). Under [lock].
     */
    private fun moreCues(line: FollowLine, along: Double) {
        if (cueJob?.isActive == true) return
        val length = line.points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        val inWindow = CuePlan.mergeRanges(cueWindows).firstOrNull { along >= it.start && along <= it.endInclusive }
        val from = when {
            inWindow == null -> (along - CUE_BEHIND_METERS).coerceAtLeast(0.0)
            inWindow.endInclusive >= length -> return
            inWindow.endInclusive - along > CUE_AHEAD_MARGIN_METERS -> return
            // Overlapping the window before, so a junction at the seam is inside one of them.
            else -> inWindow.endInclusive - 2 * com.jamesellette.trailmaster.core.model.CueMatching.OVERLAP_METERS
        }
        val to = (from + CUE_WINDOW_METERS).coerceAtMost(length)
        cueWindows += from..to
        cueJob = scope.launch {
            val found = runCatching { cueFinder.find(line.points, from, to) }.getOrNull() ?: return@launch
            lock.withLock {
                if (followerLine != line) return@withLock
                cueMissingData = cueMissingData || found.missingData
                val plan = _cues.value.plus(found.plan)
                _cues.value = plan
                cueState = if (plan.matched.isEmpty() && cueMissingData) CueState.NO_DATA else CueState.ON
                follower?.setCues(plan, cueState)
                if (line.target.kind != FollowKind.ROUTE && found.hazards.isNotEmpty()) {
                    matchedHazards = matchedHazards + found.hazards
                    publishWarnings()
                }
            }
        }
    }

    /** Works out the difficult sections along [line] (with [measured] for the steep ones). Under [lock]. */
    private fun startWarnings(line: FollowLine, measured: ElevationProfile?) {
        warningsJob?.cancel()
        warningsJob = scope.launch {
            val found = runCatching { warningsFor(line, measured) }.getOrDefault(emptyList())
            lock.withLock {
                if (followerLine != line) return@withLock
                baseWarnings = found
                publishWarnings()
            }
        }
    }

    /** Under [lock]. */
    private fun publishWarnings() {
        // A hazard the route's own legs already flag needn't be listed twice from the matched ways.
        val extra = matchedHazards.filter { m -> baseWarnings.none { it.hazard == m.hazard && m.fromMeters <= it.toMeters + 30 && m.toMeters >= it.fromMeters - 30 } }
        val all = (baseWarnings + extra).sortedBy { it.fromMeters }
        _warnings.value = all
        follower?.setWarnings(all)
    }

    /**
     * Session 16B's warnings for the line: a saved route's own (its legs' way tags), else none from tags here
     * (the matched ways add them); and for every line, very steep stretches and stream crossings.
     */
    private suspend fun warningsFor(line: FollowLine, measured: ElevationProfile?): List<RouteWarning> {
        val points = line.points
        if (points.size < 2) return emptyList()
        val length = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
        val crossings = crossingsNear(points)
        val route = if (line.target.kind == FollowKind.ROUTE) routes.observeRoute(line.target.id.toLong()).first() else null
        val draft = route?.let { r -> RouteDrafts.of(r).let { if (line.target.reversed) it.reversed() else it } }?.takeIf { it.line.size >= 2 }
            ?: RouteDraft(listOf(points.first(), points.last()), listOf(PlannedLeg(RoutingMode.STRAIGHT_LINE, points, LegSource.ROUTED)))
        // Avalanche terrain only where the profile carries slopes (measured in the snow season).
        val found = RouteWarnings.find(draft, measured, crossings, avalancheTerrain = RouteWarnings.avalancheSeasonNow(), tides = tides.context())
        // The saved route's line and the followed one can differ a little in length: scale onto the followed one.
        val scale = draft.lengthMeters.takeIf { it > 0 }?.let { length / it } ?: 1.0
        return found.map { it.copy(fromMeters = it.fromMeters * scale, toMeters = it.toMeters * scale) }
    }

    private suspend fun crossingsNear(line: List<GeoPoint>): List<GeoPoint> {
        val b = BoundingBox.of(line) ?: return emptyList()
        val pad = 0.001
        val area = BoundingBox((b.south - pad).coerceAtLeast(-90.0), (b.west - pad).coerceAtLeast(-180.0), (b.north + pad).coerceAtMost(90.0), (b.east + pad).coerceAtMost(180.0))
        return runCatching { pois.poisInArea(area, setOf(PoiCategory.STREAM_CROSSING)).first().map { it.point } }.getOrDefault(emptyList())
    }

    /** The recording finished: following ends with it. */
    override fun onRecordingFinished(recordingId: Long) {
        scope.launch { stop() }
    }

    private suspend fun load(t: FollowTarget): FollowLine? = when (t.kind) {
        FollowKind.POINT -> t.point?.let { FollowLine(t, emptyList(), listOf(NamedPoint(t.name, it))) }
        FollowKind.ROUTE -> routes.observeRoute(t.id.toLong()).first()?.let { r ->
            val named = r.waypoints.filter { !it.name.isNullOrBlank() }.map { w ->
                val story = runCatching { historic.storyStop(r.name, w) }.getOrNull()
                NamedPoint(w.name!!, w.point, story?.passage)
            }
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
            val track = recordings.observeTrackPoints(id).first().filter { until == null || it.timestamp.toEpochMilli() <= until }
            val markers = recordings.observeMarkers(id).first().map { NamedPoint(it.label, it.point) }
            // Walked backwards: the line is the track reversed, ending where it began, with its gaps (Session 23H).
            val back = Retrace.of(track)
            if (back.points.size < 2) null else FollowLine(t.copy(reversed = false), back.points, markers, back.gaps)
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
        /** Junction cues are matched this far ahead at a time, */
        const val CUE_WINDOW_METERS = 8_000.0

        /** the next window once the hiker is this near the end of the last, */
        const val CUE_AHEAD_MARGIN_METERS = 3_000.0

        /** and from a little behind a hiker who joined part-way. */
        const val CUE_BEHIND_METERS = 200.0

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
