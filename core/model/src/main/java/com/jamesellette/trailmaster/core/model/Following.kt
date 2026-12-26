/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** What kind of thing is being followed (Session 20A). */
enum class FollowKind {
    /** A saved route (Plan tab). */
    ROUTE,

    /** A trail's main line, from the trail files. */
    TRAIL,

    /** A recording's track: an imported GPX, or a past hike. */
    RECORDING,

    /** Back along the current recording's own track to where it started. */
    RETURN,

    /** Straight to one point: a marker, a place, a POI or typed coordinates. */
    POINT,
}

/**
 * What the user chose to follow, kept in the preferences so it survives the app being killed along with
 * the recording. [id] is the route, trail or recording ID; for [FollowKind.RETURN] it's
 * "recordingId:epochMillis", the track up to the moment the return began.
 */
data class FollowTarget(
    val kind: FollowKind,
    val id: String,
    val name: String,
    /** Walked from its far end. */
    val reversed: Boolean = false,
    /** For [FollowKind.POINT]. */
    val point: GeoPoint? = null,
)

/** A named place along a followed line: a route's waypoints, a trail's water and camps, the finish. */
/** A named place on a followed line; [story] is a historic stop's passage (Session 23G), read aloud if the hiker wants. */
data class NamedPoint(val name: String, val point: GeoPoint, val story: String? = null)

/** Off-route alerts (Session 20A): more than [distanceMeters] off the line for [delaySeconds]. */
data class OffRouteSettings(
    val enabled: Boolean = true,
    val distanceMeters: Int = DEFAULT_DISTANCE,
    val delaySeconds: Int = DEFAULT_DELAY,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
) {
    companion object {
        const val DEFAULT_DISTANCE = 50
        const val DEFAULT_DELAY = 30
        val DISTANCES = listOf(25, 50, 100, 200)
        val DELAYS = listOf(10, 30, 60, 120)
    }
}

/** Junction cues, the voice and the screen while navigating (Session 20B). */
data class NavigationSettings(
    /** Cues for forks and turns, from the downloaded trail network. */
    val turnCues: Boolean = true,
    /** Junctions, off route and back on route spoken by the phone's own (offline) text-to-speech. */
    val spoken: Boolean = false,
    /** The screen goes off on straight stretches and wakes before a cue, a difficult section or an alert. */
    val batterySavingScreen: Boolean = true,
    /** Named waypoints announced as they're reached (Session 23G), a historic walk's story stops with their date. */
    val waypointCues: Boolean = true,
    /** At a historic story stop, the passage from the book is read too (Session 23G). Off: they can be long. */
    val storyPassages: Boolean = false,
)

/**
 * Tracks where a moving position is along [line] (Session 20A). The nearest point on the whole line
 * isn't enough: on an out-and-back or a loop that touches itself, the way out and the way back are in
 * the same place. So the position is matched near where it was last, moving forward, and only jumps
 * elsewhere when that's clearly nearer (the hiker took a shortcut or started part-way along).
 */
class LineTracker(val line: List<GeoPoint>, startAlong: Double = 0.0) {
    init {
        require(line.size >= 2) { "a line needs two points" }
    }

    /** Distance from the start to each point of [line]. */
    val cumulative: DoubleArray = DoubleArray(line.size).also { c ->
        for (i in 1 until line.size) c[i] = c[i - 1] + distanceMeters(line[i - 1], line[i])
    }
    val lengthMeters: Double get() = cumulative.last()

    /** How far along the line the last position matched. */
    var alongMeters: Double = startAlong.coerceIn(0.0, lengthMeters)
        private set

    /** Where on the line the last position matched, and how far off it was. */
    data class Match(val alongMeters: Double, val offMeters: Double, val nearest: GeoPoint)

    fun update(position: GeoPoint): Match {
        val candidates = candidates(position)
        val best = candidates.minBy { it.offMeters }
        // Near the last match: the nearest of the candidates that are about as close as the best one,
        // choosing the one that follows on from where the hiker was.
        val window = candidates.filter { it.alongMeters >= alongMeters - BACK_METERS && it.alongMeters <= alongMeters + AHEAD_METERS }
        val inWindow = window.minByOrNull { it.offMeters }
        // Ties are the same spot on the ground reached at different distances along (the two sides of an
        // out-and-back), not merely other points about as far away, which far off a line is most of them.
        fun sameSpot(a: Match, b: Match) = abs(a.offMeters - b.offMeters) <= TIE_METERS && distanceMeters(a.nearest, b.nearest) <= TIE_METERS
        val chosen = if (inWindow != null && inWindow.offMeters <= best.offMeters + SWITCH_MARGIN_METERS) {
            window.filter { sameSpot(it, inWindow) }.minBy { abs(it.alongMeters - alongMeters) }
        } else {
            // Clearly somewhere else on the line: the earliest of the passes through the nearest spot.
            candidates.filter { sameSpot(it, best) }.minBy { it.alongMeters }
        }
        alongMeters = chosen.alongMeters
        return chosen
    }

    /** The point [meters] along the line. */
    fun pointAt(meters: Double): GeoPoint {
        val m = meters.coerceIn(0.0, lengthMeters)
        var i = cumulative.binarySearch(m).let { if (it >= 0) it else -it - 2 }.coerceIn(0, line.size - 2)
        while (i < line.size - 2 && cumulative[i + 1] < m) i++
        val span = cumulative[i + 1] - cumulative[i]
        val t = if (span > 0) (m - cumulative[i]) / span else 0.0
        val a = line[i]
        val b = line[i + 1]
        return GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    /** The nearest point of each segment, as (along, off). Each segment's own nearest point. */
    private fun candidates(p: GeoPoint): List<Match> {
        val k = cos(Math.toRadians(p.latitude))
        fun x(g: GeoPoint) = (g.longitude - p.longitude) * M_PER_DEG * k
        fun y(g: GeoPoint) = (g.latitude - p.latitude) * M_PER_DEG
        val out = ArrayList<Match>(line.size)
        for (i in 0 until line.lastIndex) {
            val ax = x(line[i])
            val ay = y(line[i])
            val dx = x(line[i + 1]) - ax
            val dy = y(line[i + 1]) - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
            val px = ax + t * dx
            val py = ay + t * dy
            val a = line[i]
            val b = line[i + 1]
            out += Match(
                alongMeters = cumulative[i] + t * (cumulative[i + 1] - cumulative[i]),
                offMeters = sqrt(px * px + py * py),
                nearest = GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t),
            )
        }
        return out
    }

    companion object {
        private const val M_PER_DEG = 111_195.0

        /** GPS wobble can put a hiker a little behind where they were. */
        const val BACK_METERS = 150.0

        /** How far ahead the next match is looked for before the whole line is searched. */
        const val AHEAD_METERS = 1_000.0

        /** The whole line wins only when it's this much nearer than the stretch near the last match. */
        const val SWITCH_MARGIN_METERS = 40.0

        /** Matches within this of each other count as equally near (the two sides of an out-and-back). */
        const val TIE_METERS = 15.0
    }
}

/**
 * Off route or back on it (Session 20A). Off: more than the set distance from the line for the set
 * time. Back on: within 60% of that distance for [BACK_ON_MILLIS], so a hiker walking along the edge
 * of the corridor doesn't set it off again and again. Fixes too vague to tell are skipped.
 */
class OffRouteMonitor(private val settings: OffRouteSettings) {
    enum class Event { OFF_ROUTE, BACK_ON_ROUTE }

    var offRoute: Boolean = false
        private set

    private var driftingSince: Long? = null
    private var returningSince: Long? = null

    fun update(offMeters: Double, accuracyMeters: Float?, timeMillis: Long): Event? {
        val distance = settings.distanceMeters.toDouble()
        if (accuracyMeters != null && accuracyMeters > distance) return null
        if (!offRoute) {
            if (offMeters > distance) {
                val since = driftingSince ?: timeMillis.also { driftingSince = it }
                if (timeMillis - since >= settings.delaySeconds * 1000L) {
                    offRoute = true
                    driftingSince = null
                    returningSince = null
                    return Event.OFF_ROUTE
                }
            } else {
                driftingSince = null
            }
        } else {
            if (offMeters <= distance * BACK_ON_SHARE) {
                val since = returningSince ?: timeMillis.also { returningSince = it }
                if (timeMillis - since >= BACK_ON_MILLIS) {
                    offRoute = false
                    returningSince = null
                    return Event.BACK_ON_ROUTE
                }
            } else {
                returningSince = null
            }
        }
        return null
    }

    companion object {
        const val BACK_ON_SHARE = 0.6
        const val BACK_ON_MILLIS = 5_000L
    }
}

/**
 * Time on the move from any point of a line to its end, at the user's pace, slowed on climbs and
 * steep descents (Tobler's function, as the route pages use). Without a profile the line is taken
 * as flat.
 */
class TimeTable(lengthMeters: Double, profile: ElevationProfile?, pace: HikingPace) {
    private val distances: DoubleArray
    private val seconds: DoubleArray

    init {
        val usable = profile?.takeIf { it.points.size >= 2 && it.lengthMeters > 0 }
        if (usable == null) {
            distances = doubleArrayOf(0.0, lengthMeters)
            seconds = doubleArrayOf(0.0, lengthMeters / 1000.0 / pace.flatKmh * 3600)
        } else {
            // The profile may be measured on a slightly different length (sampling): scale it to the line.
            val scale = lengthMeters / usable.lengthMeters
            val grades = RouteStats.grades(usable)
            distances = DoubleArray(usable.points.size) { usable.points[it].distanceMeters * scale }
            seconds = DoubleArray(usable.points.size)
            for (i in 1 until usable.points.size) {
                val run = distances[i] - distances[i - 1]
                seconds[i] = seconds[i - 1] + if (run > 0) run / 1000.0 / RouteStats.speedKmh(grades[i - 1], pace) * 3600 else 0.0
            }
        }
    }

    /** Seconds on the move from the start to [meters] along. */
    fun secondsTo(meters: Double): Double {
        val m = meters.coerceIn(0.0, distances.last())
        var i = distances.binarySearch(m).let { if (it >= 0) return seconds[it] else -it - 2 }.coerceIn(0, distances.size - 2)
        while (i < distances.size - 2 && distances[i + 1] < m) i++
        val span = distances[i + 1] - distances[i]
        val t = if (span > 0) (m - distances[i]) / span else 0.0
        return seconds[i] + (seconds[i + 1] - seconds[i]) * t
    }

    /** Seconds on the move from [fromMeters] to [toMeters] (the end by default). */
    fun secondsBetween(fromMeters: Double, toMeters: Double = distances.last()): Double = (secondsTo(toMeters) - secondsTo(fromMeters)).coerceAtLeast(0.0)
}

/** Everything the Record tab, the notification and the alerts need about the line being followed. */
data class Guidance(
    val target: FollowTarget,
    /** The line's full length; for a point, the straight distance when following began. */
    val lengthMeters: Double,
    val alongMeters: Double,
    val remainingMeters: Double,
    /** How far the position is from the line (0 for a point). */
    val offMeters: Double,
    val offRoute: Boolean,
    /** The nearest point on the line, or the point itself. */
    val nearest: GeoPoint,
    /** True bearing from the position to [nearest] (off route) or to the point; null when on the line. */
    val bearingDegrees: Double?,
    /** The next named place ahead, and how far along the line it is from here. */
    val next: NamedPoint? = null,
    val nextMeters: Double? = null,
    /** Time on the move to the end, adjusted to how fast the hiker has actually been going. */
    val remainingTime: Duration? = null,
    val eta: Instant? = null,
    /** Within [Follower.ARRIVED_METERS] of the end. */
    val arrived: Boolean = false,
    /** The next junction cue (Session 20B), when the way to it is matched to the trail network. */
    val cue: TurnCue? = null,
    val cueMeters: Double? = null,
    /** Whether junction cues are being given here. */
    val cues: CueState = CueState.OFF,
    /** Off the matched network: how far until cues resume. */
    val cuesResumeMeters: Double? = null,
    /** The next difficult section (Session 16B's warnings), and how far to its start (0 while in it). */
    val section: RouteWarning? = null,
    val sectionMeters: Double? = null,
    /** A cue, a section or the off-route alert is near: the battery-saving screen stays on (Session 20B). */
    val attention: Boolean = false,
) {
    val progress: Float get() = if (lengthMeters <= 0) 0f else (alongMeters / lengthMeters).toFloat().coerceIn(0f, 1f)
}

/** Junction cues for the line being followed (Session 20B). */
enum class CueState {
    /** Not for this target (a point), or turned off. */
    OFF,

    /** The routing data isn't on the phone. */
    NO_DATA,

    /** Matching the line to the trail network. */
    WORKING,

    /** Cues are given here. */
    ON,

    /** This stretch isn't matched to the network: no cues until it is. */
    UNMATCHED,
}

/** One position's worth of following: the guidance, any off-route change, and what to announce. */
data class FollowStep(
    val guidance: Guidance,
    val event: OffRouteMonitor.Event?,
    val announcements: List<Announcement> = emptyList(),
)

/**
 * Follows a line or heads for a point (Session 20A), one position at a time. [waypoints] are the named
 * places along the line; the finish is added as the last.
 */
class Follower(
    val target: FollowTarget,
    line: List<GeoPoint>,
    waypoints: List<NamedPoint>,
    private val settings: OffRouteSettings,
    pace: HikingPace,
    profile: ElevationProfile? = null,
    /**
     * Where along the line the hiker last was, when following resumes after a restart (Session E02): the
     * first position is matched near it, so an out-and-back's way back isn't taken for its way out.
     */
    resumeAlong: Double? = null,
) {
    private val tracker: LineTracker? = line.takeIf { target.kind != FollowKind.POINT && it.size >= 2 }?.let { LineTracker(it, resumeAlong ?: 0.0) }
    private val monitor = OffRouteMonitor(settings)
    private val pace = pace
    private var table: TimeTable? = tracker?.let { TimeTable(it.lengthMeters, profile, pace) }

    /** Named places with how far along the line each one is, in order. */
    private val stops: List<Pair<NamedPoint, Double>> = tracker?.let { t ->
        waypoints.mapNotNull { w -> alongLine(t.line, w.point)?.takeIf { it.offMeters <= WAYPOINT_OFF_METERS }?.let { w to it.alongMeters } }
            .sortedBy { it.second }
    }.orEmpty()

    /** Where following began, for the hiker's own speed and a point's progress. */
    private var startAlong: Double? = null
    private var startMovingMillis: Long? = null
    private var pointStartMeters: Double? = null

    val line: List<GeoPoint> = tracker?.line.orEmpty()

    /** A profile measured after following began (it needs the elevation tiles). */
    fun setProfile(profile: ElevationProfile?) {
        tracker?.let { table = TimeTable(it.lengthMeters, profile, pace) }
    }

    private var plan: CuePlan = CuePlan.EMPTY
    private var cuesWorking: CueState = CueState.OFF
    private var warnings: List<RouteWarning> = emptyList()
    private val announcer = Announcer()

    /** Junction cues found so far (Session 20B), and whether more are being worked out or can't be. */
    fun setCues(plan: CuePlan, state: CueState) {
        this.plan = plan
        cuesWorking = state
    }

    /** The difficult sections along this line (Session 20B), in metres along it. */
    fun setWarnings(warnings: List<RouteWarning>) {
        this.warnings = warnings.sortedBy { it.fromMeters }
    }

    /** How far along the line the hiker was last matched, or null before the first position. */
    val alongMeters: Double? get() = tracker?.alongMeters?.takeIf { startAlong != null }

    /**
     * A new position. [movingMillis] is the recording's moving time so far, for the hiker's own pace.
     * Returns the guidance and, when it changes, an off-route or back-on-route event.
     */
    fun update(position: GeoPoint, accuracyMeters: Float?, now: Instant, movingMillis: Long): FollowStep {
        if (tracker == null) return FollowStep(pointGuidance(position, now, movingMillis), null)
        val match = tracker.update(position)
        val event = if (settings.enabled) monitor.update(match.offMeters, accuracyMeters, now.toEpochMilli()) else null
        val offRoute = settings.enabled && monitor.offRoute
        val along = match.alongMeters
        if (startAlong == null) {
            startAlong = along
            startMovingMillis = movingMillis
        }
        val remaining = (tracker.lengthMeters - along).coerceAtLeast(0.0)
        val nextStop = stops.firstOrNull { it.second > along + PASSED_METERS }
        val time = remainingTime(along, movingMillis)
        val arrived = remaining <= ARRIVED_METERS && match.offMeters <= ARRIVED_METERS * 2
        // Junction cues: only where the way to the cue is matched, and not while off the line.
        val cue = if (offRoute) null else plan.next(along)
        val cueMeters = cue?.let { it.alongMeters - along }
        val cueState = when {
            cuesWorking == CueState.OFF || cuesWorking == CueState.NO_DATA -> cuesWorking
            plan.matchedAt(along) -> CueState.ON
            cuesWorking == CueState.WORKING -> CueState.WORKING
            else -> CueState.UNMATCHED
        }
        val section = warnings.firstOrNull { it.toMeters >= along }
        val sectionMeters = section?.let { (it.fromMeters - along).coerceAtLeast(0.0) }
        // Session 23G: a named waypoint reached (a historic walk's story stop among them).
        val reached = stops.firstOrNull { kotlin.math.abs(it.second - along) <= WAYPOINT_SAY_METERS && match.offMeters <= WAYPOINT_OFF_METERS }
        val said = announcer.update(along, cue, cueMeters, section, sectionMeters, offRoute, reached?.first, reached?.second)
        val guidance = Guidance(
            target = target,
            lengthMeters = tracker.lengthMeters,
            alongMeters = along,
            remainingMeters = remaining,
            offMeters = match.offMeters,
            offRoute = offRoute,
            nearest = match.nearest,
            bearingDegrees = if (match.offMeters > ON_LINE_METERS) StatsAccumulator.bearing(position, match.nearest) else null,
            next = nextStop?.first ?: if (!arrived) NamedPoint(FINISH, tracker.line.last()) else null,
            nextMeters = (nextStop?.second ?: tracker.lengthMeters) - along,
            remainingTime = time,
            eta = time?.let { now.plus(it) },
            arrived = arrived,
            cue = cue,
            cueMeters = cueMeters,
            cues = cueState,
            cuesResumeMeters = if (cueState == CueState.UNMATCHED) plan.resumesAt(along)?.minus(along) else null,
            section = section,
            sectionMeters = sectionMeters,
            attention = announcer.attention(cueMeters, sectionMeters, offRoute),
        )
        return FollowStep(guidance, event, said)
    }

    private fun pointGuidance(position: GeoPoint, now: Instant, movingMillis: Long): Guidance {
        val point = requireNotNull(target.point) { "a point target needs its point" }
        val distance = distanceMeters(position, point)
        val start = pointStartMeters ?: distance.also { pointStartMeters = it }
        val time = Duration.ofSeconds((distance / 1000.0 / pace.flatKmh * 3600).toLong())
        val arrived = distance <= ARRIVED_METERS
        return Guidance(
            target = target,
            lengthMeters = start,
            alongMeters = (start - distance).coerceAtLeast(0.0),
            remainingMeters = distance,
            offMeters = 0.0,
            offRoute = false,
            nearest = point,
            bearingDegrees = StatsAccumulator.bearing(position, point),
            next = NamedPoint(target.name, point),
            nextMeters = distance,
            remainingTime = time,
            eta = now.plus(time),
            arrived = arrived,
        ).also { if (startMovingMillis == null) startMovingMillis = movingMillis }
    }

    /**
     * The table's time to the end, scaled by how the hiker's moving time compares with the table's
     * over what they've walked since following began (once that's enough to judge, and within reason).
     */
    private fun remainingTime(along: Double, movingMillis: Long): Duration? {
        val table = table ?: return null
        val planned = table.secondsBetween(along)
        val fromAlong = startAlong ?: along
        val walkedPlanned = table.secondsBetween(fromAlong, along)
        val walkedActual = (movingMillis - (startMovingMillis ?: movingMillis)) / 1000.0
        val factor = if (along - fromAlong >= MIN_JUDGE_METERS && walkedPlanned > 0 && walkedActual > 0) {
            (walkedActual / walkedPlanned).coerceIn(MIN_FACTOR, MAX_FACTOR)
        } else {
            1.0
        }
        return Duration.ofSeconds((planned * factor).toLong())
    }

    companion object {
        /** Name used for the end of the line when nothing else is named there. */
        const val FINISH = ""

        /** A waypoint this far from the line isn't on it. */
        const val WAYPOINT_OFF_METERS = 150.0

        /** A waypoint is behind once this far past it. */
        const val PASSED_METERS = 20.0

        /** A named waypoint is announced once the hiker is this near it along the line (Session 23G). */
        const val WAYPOINT_SAY_METERS = 30.0

        /** Close enough to the end (or the point) to have arrived. */
        const val ARRIVED_METERS = 30.0

        /** Under this off the line, there's no arrow back to it. */
        const val ON_LINE_METERS = 15.0

        /** The hiker's own pace counts once they've walked this far along. */
        const val MIN_JUDGE_METERS = 800.0
        const val MIN_FACTOR = 0.5
        const val MAX_FACTOR = 2.0
    }
}
