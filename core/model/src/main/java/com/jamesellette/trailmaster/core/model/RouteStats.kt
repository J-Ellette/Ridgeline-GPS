/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import kotlin.math.abs
import kotlin.math.exp

/** How fast the user hikes, for time estimates (a setting; Session 16). */
enum class HikingPace(
    /** Speed on flat ground, km/h; hills slow it by Tobler's hiking function. */
    val flatKmh: Double,
) {
    RELAXED(3.2),
    AVERAGE(4.0),
    BRISK(4.8),
}

/** How steep a stretch is, up or down, by its grade. */
enum class Steepness(
    /** Grades below this (percent, either way) are in this band. */
    val belowPercent: Double,
    /** Line colour on the map and the profile. */
    val color: String,
) {
    GENTLE(10.0, "#2E7D32"),
    MODERATE(20.0, "#F9A825"),
    STEEP(30.0, "#EF6C00"),
    VERY_STEEP(Double.POSITIVE_INFINITY, "#C62828"),
    ;

    companion object {
        fun of(gradePercent: Double): Steepness = entries.first { abs(gradePercent) < it.belowPercent }
    }
}

/** A run of the line in one steepness band. */
data class SteepRun(
    val steepness: Steepness,
    val fromMeters: Double,
    val toMeters: Double,
    val points: List<GeoPoint>,
)

/**
 * Route statistics from an elevation profile (Session 16): moving time for a pace, and the line split
 * into steepness bands. Grades are measured over [GRADE_WINDOW_METERS] so the elevation model's
 * small bumps don't count as steep pitches.
 */
object RouteStats {
    const val GRADE_WINDOW_METERS = 100.0

    /** Tobler's hiking function, scaled so flat ground goes at [pace]'s speed: km/h on a grade (rise/run). */
    fun speedKmh(grade: Double, pace: HikingPace): Double = pace.flatKmh * exp(-3.5 * abs(grade + 0.05)) / exp(-3.5 * 0.05)

    /** Time on the move to walk [profile] at [pace], with no stops. */
    fun movingTime(profile: ElevationProfile, pace: HikingPace): Duration {
        val grades = grades(profile)
        var hours = 0.0
        for (i in 1 until profile.points.size) {
            val run = profile.points[i].distanceMeters - profile.points[i - 1].distanceMeters
            if (run <= 0) continue
            hours += run / 1000.0 / speedKmh(grades[i - 1], pace)
        }
        return Duration.ofSeconds((hours * 3600).toLong())
    }

    /** Moving time for a line with no elevation: flat ground at [pace]. */
    fun movingTime(lengthMeters: Double, pace: HikingPace): Duration =
        Duration.ofSeconds((lengthMeters / 1000.0 / pace.flatKmh * 3600).toLong())

    /** The profile split into runs of one steepness band, in order, each with its stretch of line. */
    fun steepness(profile: ElevationProfile): List<SteepRun> {
        val points = profile.points
        if (points.size < 2) return emptyList()
        val grades = grades(profile)
        val runs = mutableListOf<SteepRun>()
        var start = 0
        var band = Steepness.of(grades[0] * 100)
        for (i in 1 until points.size - 1) {
            val next = Steepness.of(grades[i] * 100)
            if (next != band) {
                runs += run(profile, start, i, band)
                start = i
                band = next
            }
        }
        runs += run(profile, start, points.lastIndex, band)
        return runs
    }

    /** The steepest grade along [profile] (percent, either way), over the grade window. */
    fun steepestPercent(profile: ElevationProfile): Double = grades(profile).maxOfOrNull { abs(it) * 100 } ?: 0.0

    private fun run(profile: ElevationProfile, from: Int, to: Int, band: Steepness) = SteepRun(
        band,
        profile.points[from].distanceMeters,
        profile.points[to].distanceMeters,
        profile.points.subList(from, to + 1).map { it.point },
    )

    /**
     * The grade (rise/run) at each sample going forward, measured across [GRADE_WINDOW_METERS] centred on
     * it (shorter at the ends); one per segment, so `grades[i]` is for the step from sample i to i + 1.
     */
    internal fun grades(profile: ElevationProfile): DoubleArray {
        val p = profile.points
        if (p.size < 2) return DoubleArray(0)
        val out = DoubleArray(p.size - 1)
        var lo = 0
        var hi = 0
        for (i in 0 until p.size - 1) {
            val mid = (p[i].distanceMeters + p[i + 1].distanceMeters) / 2
            while (lo < i && p[lo + 1].distanceMeters <= mid - GRADE_WINDOW_METERS / 2) lo++
            if (hi < i + 1) hi = i + 1
            while (hi < p.lastIndex && p[hi].distanceMeters < mid + GRADE_WINDOW_METERS / 2) hi++
            val run = p[hi].distanceMeters - p[lo].distanceMeters
            out[i] = if (run > 0) (p[hi].elevationMeters - p[lo].elevationMeters) / run else 0.0
        }
        return out
    }
}
