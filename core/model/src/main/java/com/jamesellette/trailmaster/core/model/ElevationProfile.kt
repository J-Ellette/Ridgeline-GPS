/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan

/**
 * One sample of a profile: how far along the line, where, and how high (metres). [slopeDegrees] is the
 * steepest ground on or right beside the line there (Session 21C, for avalanche terrain), when measured.
 */
data class ProfilePoint(val distanceMeters: Double, val point: GeoPoint, val elevationMeters: Double, val slopeDegrees: Double? = null)

/**
 * Elevation along a line, sampled at even spacing. Climb and descent use the trail pipeline's
 * rule (a change counts once it passes [CLIMB_THRESHOLD_METERS]), so they match the trail file.
 */
data class ElevationProfile(val points: List<ProfilePoint>) {
    val lengthMeters: Double get() = points.lastOrNull()?.distanceMeters ?: 0.0
    val minElevation: Double get() = points.minOfOrNull { it.elevationMeters } ?: 0.0
    val maxElevation: Double get() = points.maxOfOrNull { it.elevationMeters } ?: 0.0

    val ascentMeters: Double get() = climb(points.map { it.elevationMeters }).first
    val descentMeters: Double get() = climb(points.map { it.elevationMeters }).second

    /** The same line walked the other way: distances restart from the far end. */
    fun reversed(): ElevationProfile {
        val length = lengthMeters
        return ElevationProfile(points.asReversed().map { it.copy(distanceMeters = length - it.distanceMeters) })
    }

    /** The stretch from [fromMeters] to [toMeters], with distances from its own start (a day of a route; Session 17A). */
    fun slice(fromMeters: Double, toMeters: Double): ElevationProfile =
        ElevationProfile(points.filter { it.distanceMeters >= fromMeters - 1e-6 && it.distanceMeters <= toMeters + 1e-6 }.map { it.copy(distanceMeters = it.distanceMeters - fromMeters) })

    /** The sample nearest [distanceMeters] along the line. */
    fun at(distanceMeters: Double): ProfilePoint? {
        if (points.isEmpty()) return null
        val i = points.binarySearch { it.distanceMeters.compareTo(distanceMeters) }
        if (i >= 0) return points[i]
        val after = (-i - 1).coerceAtMost(points.lastIndex)
        val before = (after - 1).coerceAtLeast(0)
        return if (abs(points[before].distanceMeters - distanceMeters) <= abs(points[after].distanceMeters - distanceMeters)) points[before] else points[after]
    }

    companion object {
        const val CLIMB_THRESHOLD_METERS = 3.0

        /** Ascent and descent, ignoring changes smaller than the threshold: the same rule as `climb` in trails.py. */
        fun climb(elevations: List<Double>): Pair<Double, Double> {
            if (elevations.size < 2) return 0.0 to 0.0
            var up = 0.0
            var down = 0.0
            var reference = elevations.first()
            for (e in elevations) {
                if (e - reference >= CLIMB_THRESHOLD_METERS) {
                    up += e - reference
                    reference = e
                } else if (reference - e >= CLIMB_THRESHOLD_METERS) {
                    down += reference - e
                    reference = e
                }
            }
            return up to down
        }
    }
}

/** Where to sample a line for its profile, and how to find the elevation-tile pixel for a point. */
object ProfileSampling {
    /** The trail pipeline samples every 25 m. */
    const val SPACING_METERS = 25.0

    /** Keeps long routes to a size a phone draws and fetches quickly. */
    const val MAX_SAMPLES = 2_000

    /** Evenly spaced points along [line], first and last included, with their distance from the start. */
    fun positions(line: List<GeoPoint>, spacingMeters: Double = SPACING_METERS, maxSamples: Int = MAX_SAMPLES): List<Pair<Double, GeoPoint>> {
        if (line.size < 2) return line.map { 0.0 to it }
        val segments = line.zipWithNext { a, b -> distanceMeters(a, b) }
        val total = segments.sum()
        if (total <= 0.0) return listOf(0.0 to line.first())
        val count = ceil(total / spacingMeters).toInt().coerceIn(1, maxSamples - 1)
        val step = total / count
        val out = ArrayList<Pair<Double, GeoPoint>>(count + 1)
        var segment = 0
        var segmentStart = 0.0
        for (k in 0..count) {
            val target = if (k == count) total else k * step
            while (segment < segments.lastIndex && segmentStart + segments[segment] < target) {
                segmentStart += segments[segment]
                segment++
            }
            val a = line[segment]
            val b = line[segment + 1]
            val t = if (segments[segment] > 0) ((target - segmentStart) / segments[segment]).coerceIn(0.0, 1.0) else 0.0
            out += target to GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
        }
        return out
    }

    /** The point's position in Web Mercator pixels at [zoom] (256-pixel tiles): x, y. */
    fun pixel(point: GeoPoint, zoom: Int): Pair<Double, Double> {
        val size = 256.0 * (1 shl zoom)
        val x = (point.longitude + 180.0) / 360.0 * size
        val lat = Math.toRadians(point.latitude.coerceIn(-85.05112878, 85.05112878))
        val y = (1.0 - ln(tan(lat) + 1.0 / kotlin.math.cos(lat)) / PI) / 2.0 * size
        return x to y
    }

    /** A zoom fine enough for the line without fetching hundreds of tiles: 13 (the pipeline's) up to ~100 km. */
    fun zoomFor(lengthMeters: Double): Int = when {
        lengthMeters <= 100_000 -> 13
        lengthMeters <= 400_000 -> 12
        else -> max(9, 11 - (lengthMeters / 1_000_000).toInt())
    }
}

/** The lists a trail can be saved to on this phone. */
enum class SavedList { WISHLIST, DONE }

/**
 * Climb for the hike most people do, as the trail page shows it: a loop once round; anything
 * else out and back, which climbs the trail's ascent going and its descent coming back.
 */
val Trail.hikeAscentMeters: Double get() = if (form == TrailForm.LOOP) ascentMeters else ascentMeters + descentMeters

/** Length of the hike most people do: a loop once, anything else there and back. */
val Trail.hikeLengthMeters: Double get() = if (form == TrailForm.LOOP) lengthMeters else lengthMeters * 2

/** The trail's page on OpenStreetMap, from its ID (`r123` a route relation, `w123` a way). */
val Trail.openStreetMapUrl: String?
    get() = when {
        id.length > 1 && id[0] == 'r' && id.substring(1).all(Char::isDigit) -> "https://www.openstreetmap.org/relation/${id.substring(1)}"
        id.length > 1 && id[0] == 'w' && id.substring(1).all(Char::isDigit) -> "https://www.openstreetmap.org/way/${id.substring(1)}"
        else -> null
    }
