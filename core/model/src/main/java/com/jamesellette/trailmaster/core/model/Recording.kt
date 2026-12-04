/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** How often the recorder asks for a fix (Session 18A): every second, or less often to save battery. */
enum class RecordingMode(val intervalMillis: Long, val minDistanceMeters: Float, val maxAccuracyMeters: Float) {
    HIGH_ACCURACY(1_000, 0f, 30f),
    BATTERY_SAVER(10_000, 10f, 50f),
}

/** A fix from the phone's GPS, before filtering. */
data class Fix(
    val time: Instant,
    val point: GeoPoint,
    /** Horizontal accuracy, metres (68%). */
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
)

/** What the recorder made of a fix. */
sealed interface FixDecision {
    /** Kept: written to the track ([newSegment] after a pause or a long gap). */
    data class Keep(val newSegment: Boolean) : FixDecision

    /** Too inaccurate to draw or count. */
    data object TooInaccurate : FixDecision

    /** A jump no hiker makes (a reflection or a bad fix). */
    data object Jump : FixDecision

    /** Standing still: not worth a point (jitter would add distance). */
    data object Stationary : FixDecision
}

/**
 * Cleans the GPS stream for the track (Session 18A): drops fixes worse than the mode's accuracy, jumps
 * faster than [MAX_SPEED] from the last kept point, and points within half the fix's accuracy (from
 * [MIN_STEP_METERS] to [MAX_STILL_RADIUS]) of the last one (standing still would otherwise add jitter). A gap of more
 * than [GAP_MILLIS] without a kept fix starts a new segment, so the track shows it.
 */
class TrackFilter(private val mode: RecordingMode) {
    private var last: Fix? = null
    var lastKeptTime: Instant? = null
        private set

    /** The next fix is the first of a new segment (after resuming or a restart). */
    fun breakSegment() {
        last = null
    }

    fun accept(fix: Fix): FixDecision {
        val accuracy = fix.accuracyMeters ?: Float.MAX_VALUE
        if (accuracy > mode.maxAccuracyMeters) return FixDecision.TooInaccurate
        val prev = last
        if (prev == null) {
            last = fix
            lastKeptTime = fix.time
            return FixDecision.Keep(newSegment = true)
        }
        val seconds = Duration.between(prev.time, fix.time).toMillis() / 1000.0
        val d = distanceMeters(prev.point, fix.point)
        val gap = seconds * 1000 > GAP_MILLIS
        if (!gap && seconds > 0 && d / seconds > MAX_SPEED && d > accuracy * 2) return FixDecision.Jump
        if (!gap && d < (accuracy.toDouble() * 0.5).coerceIn(MIN_STEP_METERS, MAX_STILL_RADIUS)) return FixDecision.Stationary
        last = fix
        lastKeptTime = fix.time
        return FixDecision.Keep(newSegment = gap)
    }

    companion object {
        /** Faster than any hiker or runner on foot, m/s (about 34 mph). */
        const val MAX_SPEED = 15.0
        const val MIN_STEP_METERS = 3.0

        /** A poor fix's jitter is ignored up to this; beyond it, a slow walk with poor fixes would be lost. */
        const val MAX_STILL_RADIUS = 10.0
        const val GAP_MILLIS = 120_000L
    }
}

/**
 * Altitude for climb figures (Session 18A): the barometer where the phone has one (smooth and quick to
 * respond, but it drifts with the weather), pulled slowly towards GPS altitude (noisy, but doesn't drift).
 * Without a barometer, GPS altitude smoothed.
 */
class AltitudeBlender {
    private var offset: Double? = null
    private var smoothedGps: Double? = null

    /** The blended altitude after a GPS altitude of [gpsMeters] (with [verticalAccuracy], if known) and a barometric altitude [baroMeters]. */
    fun update(gpsMeters: Double?, verticalAccuracy: Float?, baroMeters: Double?): Double? {
        // GPS altitude only with a vertical accuracy that says it's good: phones report one, and an
        // altitude without it (0 from a test provider, a first rough fix) can't be trusted.
        val goodGps = gpsMeters?.takeIf { verticalAccuracy != null && verticalAccuracy <= 25f }
        if (baroMeters != null) {
            if (goodGps != null) {
                val target = goodGps - baroMeters
                offset = offset?.let { it + (target - it) * OFFSET_RATE } ?: target
            }
            // Before any good GPS altitude, the barometer's own (standard-atmosphere) reading: off by the
            // weather, but its changes, which are what climb counts, are right.
            return baroMeters + (offset ?: 0.0)
        }
        if (goodGps == null) return smoothedGps
        smoothedGps = smoothedGps?.let { it + (goodGps - it) * GPS_RATE } ?: goodGps
        return smoothedGps
    }

    companion object {
        /** How fast the barometer's offset follows GPS: about a minute at one fix a second. */
        const val OFFSET_RATE = 0.02
        const val GPS_RATE = 0.2
    }
}

/** A recording's live numbers (Session 18A). */
data class LiveStats(
    val distanceMeters: Double = 0.0,
    val movingMillis: Long = 0,
    val elapsedMillis: Long = 0,
    val ascentMeters: Double = 0.0,
    val descentMeters: Double = 0.0,
    val altitudeMeters: Double? = null,
    /** Course over ground, degrees from north. */
    val headingDegrees: Double? = null,
    /** Grade over the last [StatsAccumulator.GRADE_WINDOW_METERS], percent (+ up). */
    val gradePercent: Double? = null,
    val accuracyMeters: Float? = null,
    val position: GeoPoint? = null,
    /** Not moving for [StatsAccumulator.AUTO_PAUSE_MILLIS]: moving time stops. */
    val autoPaused: Boolean = false,
) {
    /** Average moving pace, seconds per km; null before any moving time. */
    val paceSecondsPerKm: Double?
        get() = if (distanceMeters < 10 || movingMillis <= 0) null else movingMillis / 1000.0 / (distanceMeters / 1000.0)
}

/**
 * Builds [LiveStats] from the kept points (Session 18A). Climb counts changes of 3 m, the trail
 * pipeline's rule, on the blended altitude. Moving time stops when the speed stays under
 * [STILL_SPEED] for [AUTO_PAUSE_MILLIS] and between segments.
 */
class StatsAccumulator {
    var stats = LiveStats()
        private set
    private var lastPoint: GeoPoint? = null
    private var lastTime: Instant? = null
    private var lastMovingAt: Instant? = null
    private var climbRef: Double? = null
    private var lastAltitude: Double? = null
    private val recent = ArrayDeque<Pair<Double, Double>>() // (distance, altitude) for the grade

    /** A kept point; [newSegment] means the gap before it isn't walked or timed. */
    fun add(time: Instant, point: GeoPoint, altitude: Double?, accuracy: Float?, newSegment: Boolean) {
        val prevPoint = lastPoint
        val prevTime = lastTime
        var s = stats
        if (prevPoint != null && prevTime != null && !newSegment) {
            val d = distanceMeters(prevPoint, point)
            val dt = Duration.between(prevTime, time).toMillis().coerceAtLeast(0)
            val speed = if (dt > 0) d / (dt / 1000.0) else 0.0
            if (speed >= STILL_SPEED) lastMovingAt = time
            val still = lastMovingAt?.let { Duration.between(it, time).toMillis() > AUTO_PAUSE_MILLIS } ?: false
            s = s.copy(
                distanceMeters = s.distanceMeters + d,
                movingMillis = s.movingMillis + if (still) 0 else dt,
                elapsedMillis = s.elapsedMillis + dt,
                headingDegrees = if (d >= 2) bearing(prevPoint, point) else s.headingDegrees,
                autoPaused = still,
            )
        } else {
            lastMovingAt = time
        }
        if (altitude != null) {
            val ref = climbRef
            val jumped = lastAltitude?.let { kotlin.math.abs(altitude - it) > MAX_ALTITUDE_STEP } ?: false
            lastAltitude = altitude
            if (ref == null || jumped) {
                // The first altitude, or one that jumped (the barometer taking over from GPS, a recalibration):
                // start counting from here rather than count the jump as climb.
                climbRef = altitude
            } else if (altitude - ref >= ElevationProfile.CLIMB_THRESHOLD_METERS) {
                s = s.copy(ascentMeters = s.ascentMeters + (altitude - ref))
                climbRef = altitude
            } else if (ref - altitude >= ElevationProfile.CLIMB_THRESHOLD_METERS) {
                s = s.copy(descentMeters = s.descentMeters + (ref - altitude))
                climbRef = altitude
            }
            recent.addLast(s.distanceMeters to altitude)
            while (recent.size > 2 && s.distanceMeters - recent.first().first > GRADE_WINDOW_METERS) recent.removeFirst()
            val (d0, a0) = recent.first()
            val run = s.distanceMeters - d0
            s = s.copy(gradePercent = if (run >= GRADE_WINDOW_METERS / 2) (altitude - a0) / run * 100 else s.gradePercent)
        }
        stats = s.copy(altitudeMeters = altitude ?: s.altitudeMeters, accuracyMeters = accuracy, position = point)
        lastPoint = point
        lastTime = time
    }

    /** The latest fix's accuracy and position when it wasn't kept (shown, not counted). */
    fun seen(point: GeoPoint, accuracy: Float?) {
        stats = stats.copy(accuracyMeters = accuracy, position = stats.position ?: point)
    }

    companion object {
        const val STILL_SPEED = 0.3
        const val AUTO_PAUSE_MILLIS = 60_000L
        const val GRADE_WINDOW_METERS = 100.0

        /** More than this between two points isn't walking: it's the altitude source changing. */
        const val MAX_ALTITUDE_STEP = 30.0

        fun bearing(a: GeoPoint, b: GeoPoint): Double {
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            return (Math.toDegrees(atan2(y, x)) + 360) % 360
        }

        /** Stats for a recording's saved points (after a restart), segment by segment. */
        fun of(points: List<TrackPoint>): LiveStats {
            val acc = StatsAccumulator()
            var segment = -1
            points.sortedBy { it.timestamp }.forEach { p ->
                acc.add(p.timestamp, p.point, p.point.elevationMeters, p.accuracyMeters, newSegment = p.segment != segment)
                segment = p.segment
            }
            return acc.stats
        }
    }
}

/** Is the GPS fix good enough to show a confident position (Session 18A)? */
enum class FixQuality {
    GOOD,
    /** Accuracy worse than 25 m: shown, with a warning. */
    POOR,
    /** No fix for [NO_FIX_MILLIS]. */
    NONE,
    ;

    companion object {
        const val NO_FIX_MILLIS = 30_000L

        fun of(accuracy: Float?, sinceLastFixMillis: Long?): FixQuality = when {
            sinceLastFixMillis == null || sinceLastFixMillis > NO_FIX_MILLIS -> NONE
            accuracy == null || accuracy > 25f -> POOR
            else -> GOOD
        }
    }
}


/** The one-tap labels for a field marker (Session 18B); [NOTE] is free text. */
enum class MarkerKind(
    /** The GPX `sym` that Garmin, Gaia GPS and CalTopo draw for it. */
    val gpxSymbol: String,
) {
    WATER_DRY("Drinking Water"),
    CAR_PARKED("Parking Area"),
    CHECK_ON_RETURN("Flag, Red"),
    NOTE("Pin, Blue"),
}

/**
 * A private, timestamped pin dropped while recording (Session 18B). Saved straight to the
 * database, shown on the track and exported as a GPX waypoint. Never shared on its own.
 */
data class FieldMarker(
    val id: Long = 0,
    val recordingId: Long,
    val time: Instant,
    val point: GeoPoint,
    val kind: MarkerKind,
    /** What it says: the preset's label as shown when dropped, or the user's text. */
    val label: String,
)
