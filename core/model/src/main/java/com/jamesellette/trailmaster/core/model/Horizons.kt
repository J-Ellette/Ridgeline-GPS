/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** The ground's height in metres at a place, or null where the phone has no elevation for it. */
fun interface ElevationLookup {
    fun at(latitude: Double, longitude: Double, distanceMeters: Double): Double?
}

/** Whether a peak can be seen from where the hiker stands. */
enum class Sight {
    VISIBLE,

    /** Higher ground between here and the peak hides it. */
    HIDDEN,

    /** Part of the line to it has no elevation on the phone (offline, outside the downloaded area). */
    UNCHECKED,
}

/** A named peak around the hiker, as Horizons sees it (Session 24B). */
data class HorizonPeak(
    val id: String,
    val name: String,
    val point: GeoPoint,
    val elevationMeters: Double,
    val distanceMeters: Double,
    /** True bearing from the hiker, degrees. */
    val bearingDegrees: Double,
    /** Degrees above level, with the earth's curve and refraction. */
    val angleDegrees: Double,
    val sight: Sight,
)

/**
 * Which way the camera looks: true heading, pitch above level and roll, in degrees. Roll is how far the
 * picture's up is turned clockwise from straight up.
 */
data class CameraPose(val headingDegrees: Double, val pitchDegrees: Double, val rollDegrees: Double)

/** The hiker's corrections to the sensors, dragged, turned and pinched on the horizon line. */
data class HorizonCalibration(
    val headingDegrees: Double = 0.0,
    val pitchDegrees: Double = 0.0,
    val rollDegrees: Double = 0.0,
    val zoom: Double = 1.0,
) {
    fun applyTo(pose: CameraPose) = CameraPose(
        Compass.normalise(pose.headingDegrees + headingDegrees),
        (pose.pitchDegrees + pitchDegrees).coerceIn(-89.0, 89.0),
        pose.rollDegrees + rollDegrees,
    )

    /** After a drag of ([dx], [dy]) pixels, a turn of [turnDegrees] clockwise and a pinch of [scale]. */
    fun moved(dx: Double, dy: Double, turnDegrees: Double, scale: Double, focalPixels: Double): HorizonCalibration = copy(
        // Dragging the line right means the camera points further left than the sensors say.
        headingDegrees = Compass.normalise(headingDegrees - Math.toDegrees(atan(dx / focalPixels)) + 180.0) - 180.0,
        pitchDegrees = (pitchDegrees + Math.toDegrees(atan(dy / focalPixels))).coerceIn(-30.0, 30.0),
        rollDegrees = (rollDegrees - turnDegrees).coerceIn(-30.0, 30.0),
        zoom = (zoom * scale).coerceIn(0.5, 2.0),
    )

    val isDefault get() = this == HorizonCalibration()
}

/**
 * The geometry behind Horizons (Session 24B): line of sight to peaks over the terrain, the skyline,
 * and where a direction lands on the camera's picture.
 */
object Horizons {
    const val EARTH_RADIUS = 6_371_008.8

    /** Light bends down over long sights; the usual coefficient for surveying. */
    const val REFRACTION = 0.13

    /** The hiker's eyes above the ground. */
    const val EYE_METERS = 1.7

    /** Peaks are looked for this far away. */
    const val RANGE_METERS = 60_000.0

    /** The skyline is drawn every half degree. */
    const val SKYLINE_STEP_DEGREES = 0.5

    /** Ground right by the hiker is skipped: the elevation there is smoothed and would hide everything. */
    const val NEAR_SKIP_METERS = 60.0

    /** Elevation tiles are smoothed and a little off; ground must stand this far above the line to hide a peak. */
    const val HIDE_MARGIN_METERS = 12.0

    /** The peak's own slopes, this far from the top, can't hide it. */
    const val SUMMIT_SKIP_METERS = 250.0

    /** How far the earth's curve and refraction lower something [distance] away, metres. */
    fun drop(distance: Double): Double = distance * distance / (2 * EARTH_RADIUS) * (1 - REFRACTION)

    /** Degrees above level from eyes at [eye] metres to [height] metres, [distance] away. */
    fun angle(eye: Double, height: Double, distance: Double): Double =
        Math.toDegrees(atan2(height - drop(distance) - eye, distance))

    /** Distances along a sight line: every 20 m close by, spreading to about 1/150th of the distance far away. */
    fun steps(until: Double): DoubleArray {
        val out = ArrayList<Double>()
        var d = NEAR_SKIP_METERS
        while (d < until) {
            out += d
            d += max(20.0, d / 150.0)
        }
        return out.toDoubleArray()
    }

    /** The hiker's eye height: the ground there plus [EYE_METERS], or null without elevation. */
    fun eyeAt(at: GeoPoint, terrain: ElevationLookup): Double? = terrain.at(at.latitude, at.longitude, 0.0)?.plus(EYE_METERS)

    /**
     * Every peak in [candidates] within [RANGE_METERS], with its direction, angle and whether it can be seen.
     * A peak's height is the higher of its own (OSM's `ele`) and the ground there.
     */
    fun peaks(from: GeoPoint, eye: Double, candidates: List<Poi>, terrain: ElevationLookup): List<HorizonPeak> =
        candidates.mapNotNull { poi ->
            val distance = distanceMeters(from, poi.point)
            if (distance > RANGE_METERS || distance < 30.0) return@mapNotNull null
            val ground = terrain.at(poi.point.latitude, poi.point.longitude, distance)
            val height = listOfNotNull(poi.point.elevationMeters, ground).maxOrNull() ?: return@mapNotNull null
            val bearing = LoopPlanning.bearing(from, poi.point)
            val toPeak = angle(eye, height, distance)
            HorizonPeak(poi.id, poi.name, poi.point, height, distance, bearing, toPeak, sight(from, eye, bearing, distance, toPeak, terrain))
        }

    /** Whether ground between here and a peak [distance] away on [bearing] rises above the sight line to it. */
    fun sight(from: GeoPoint, eye: Double, bearing: Double, distance: Double, toPeak: Double, terrain: ElevationLookup): Sight {
        val slope = tan(Math.toRadians(toPeak))
        var unknown = false
        for (d in steps(distance - SUMMIT_SKIP_METERS)) {
            val p = LoopPlanning.destination(from, d, bearing)
            val ground = terrain.at(p.latitude, p.longitude, d)
            if (ground == null) {
                unknown = true
                continue
            }
            // The sight line's height above the eyes here, against the ground's (lowered by the curve).
            if (ground - drop(d) - eye - HIDE_MARGIN_METERS > slope * d) return Sight.HIDDEN
        }
        return if (unknown) Sight.UNCHECKED else Sight.VISIBLE
    }

    /**
     * The skyline: for each [SKYLINE_STEP_DEGREES] of true bearing from north, the highest angle of the
     * ground out to [RANGE_METERS], or NaN where the phone has no elevation in that direction at all.
     */
    fun skyline(from: GeoPoint, eye: Double, terrain: ElevationLookup, range: Double = RANGE_METERS): DoubleArray {
        val distances = steps(range)
        val count = (360.0 / SKYLINE_STEP_DEGREES).toInt()
        return DoubleArray(count) { i ->
            val bearing = i * SKYLINE_STEP_DEGREES
            var best = Double.NaN
            for (d in distances) {
                val p = LoopPlanning.destination(from, d, bearing)
                val ground = terrain.at(p.latitude, p.longitude, d) ?: continue
                val a = angle(eye, ground, d)
                if (best.isNaN() || a > best) best = a
            }
            best
        }
    }

    /**
     * Where a direction ([bearingDegrees] true, [angleDegrees] above level) lands on a picture whose centre is
     * ([centreX], [centreY]) and whose focal length is [focalPixels], seen from [pose]; null if it's behind the
     * camera. Screen y grows downwards.
     */
    fun project(bearingDegrees: Double, angleDegrees: Double, pose: CameraPose, focalPixels: Double, centreX: Double, centreY: Double): Pair<Double, Double>? {
        val basis = Basis.of(pose)
        val az = Math.toRadians(bearingDegrees)
        val el = Math.toRadians(angleDegrees)
        val v = doubleArrayOf(sin(az) * cos(el), cos(az) * cos(el), sin(el))
        val z = dot(v, basis.forward)
        if (z < 0.05) return null
        val x = dot(v, basis.right)
        val y = dot(v, basis.up)
        return (centreX + focalPixels * x / z) to (centreY - focalPixels * y / z)
    }

    /**
     * The pose of a camera looking along [forward] with the picture's up along [up], both east-north-up
     * vectors (as the phone's rotation sensor gives them), with [declination] degrees east added to turn
     * magnetic headings to true.
     */
    fun poseOf(forward: DoubleArray, up: DoubleArray, declination: Double): CameraPose {
        val f = normalised(forward)
        val heading = Compass.normalise(Math.toDegrees(atan2(f[0], f[1])) + declination)
        val pitch = Math.toDegrees(asin(f[2].coerceIn(-1.0, 1.0)))
        // Level up for this forward direction, and right; roll is how far the picture's up is turned from it.
        val level = Basis.of(CameraPose(Math.toDegrees(atan2(f[0], f[1])), pitch, 0.0))
        val roll = Math.toDegrees(atan2(dot(up, level.right), dot(up, level.up)))
        return CameraPose(heading, pitch, roll)
    }

    /** The bearing difference from [from] to [to], -180 to 180. */
    fun turn(from: Double, to: Double): Double = Compass.difference(from, to)

    /**
     * Labels that fit: peaks in view, nearer and higher-looking ones first, each given a row so names on
     * the same row don't overlap, and only on rows where [fits] says it can go (above its peak, on screen).
     * Returns (item, row) pairs; items that don't fit are left out.
     */
    fun <T> rows(
        items: List<T>,
        x: (T) -> Double,
        halfWidth: (T) -> Double,
        rows: Int,
        gap: Double,
        fits: (T, Int) -> Boolean = { _, _ -> true },
    ): List<Pair<T, Int>> {
        val taken = List(rows) { ArrayList<ClosedFloatingPointRange<Double>>() }
        val out = ArrayList<Pair<T, Int>>()
        for (item in items) {
            val cx = x(item)
            val span = (cx - halfWidth(item) - gap)..(cx + halfWidth(item) + gap)
            val row = taken.indices.firstOrNull { r ->
                fits(item, r) && taken[r].none { it.start < span.endInclusive && span.start < it.endInclusive }
            } ?: -1
            if (row < 0) continue
            taken[row] += span
            out += item to row
        }
        return out
    }

    /** Peaks in the order they get labels: visible ones, the more prominent in the view first. */
    fun ranked(peaks: List<HorizonPeak>): List<HorizonPeak> = peaks
        .filter { it.sight != Sight.HIDDEN }
        .sortedWith(compareBy<HorizonPeak> { it.sight != Sight.VISIBLE }.thenByDescending { it.angleDegrees - it.distanceMeters / 20_000.0 })

    /** The skyline's angle at [bearing], between the stored half degrees; NaN where unknown. */
    fun skylineAt(skyline: DoubleArray, bearing: Double): Double {
        if (skyline.isEmpty()) return Double.NaN
        val pos = Compass.normalise(bearing) / SKYLINE_STEP_DEGREES
        val i = pos.toInt() % skyline.size
        val j = (i + 1) % skyline.size
        val t = pos - pos.toInt()
        val a = skyline[i]
        val b = skyline[j]
        return when {
            a.isNaN() -> b
            b.isNaN() -> a
            else -> a + (b - a) * t
        }
    }

    /** A horizontal field of view in degrees for [focalPixels] across [width] pixels. */
    fun fieldOfView(focalPixels: Double, width: Double): Double = Math.toDegrees(2 * atan(width / 2 / focalPixels))

    /** The focal length in pixels for a field of view of [degrees] across [width] pixels. */
    fun focalFor(degrees: Double, width: Double): Double = width / 2 / tan(Math.toRadians(degrees) / 2)

    private class Basis(val forward: DoubleArray, val up: DoubleArray, val right: DoubleArray) {
        companion object {
            fun of(pose: CameraPose): Basis {
                val h = Math.toRadians(pose.headingDegrees)
                val p = Math.toRadians(pose.pitchDegrees)
                val r = Math.toRadians(pose.rollDegrees)
                val f = doubleArrayOf(sin(h) * cos(p), cos(h) * cos(p), sin(p))
                val u0 = doubleArrayOf(-sin(h) * sin(p), -cos(h) * sin(p), cos(p))
                val r0 = cross(f, u0)
                val up = DoubleArray(3) { u0[it] * cos(r) + r0[it] * sin(r) }
                val right = DoubleArray(3) { r0[it] * cos(r) - u0[it] * sin(r) }
                return Basis(f, up, right)
            }
        }
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    )

    private fun normalised(v: DoubleArray): DoubleArray {
        val n = sqrt(dot(v, v)).takeIf { it > 1e-9 } ?: return doubleArrayOf(0.0, 1.0, 0.0)
        return DoubleArray(3) { v[it] / n }
    }
}
