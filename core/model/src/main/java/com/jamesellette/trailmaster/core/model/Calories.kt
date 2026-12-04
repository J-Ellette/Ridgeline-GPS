/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration

/**
 * Energy for a hike (Session 19A) from the ACSM walking equation:
 * VO2 (ml/kg/min) = 0.1 × speed + 1.8 × speed × grade + 3.5, speed in m/min, grade as a fraction
 * (downhill counts as flat: the equation isn't meant for it), and 5 kcal per litre of oxygen.
 * Only moving stretches count; stops and gaps between segments don't. A watch's own figure is
 * better when there is one.
 */
object Calories {
    /** Faster than this between two points isn't walking (a car, a GPS jump): not counted. */
    private const val MAX_SPEED_MPS = 3.0

    /** Slower than this is standing: not counted. */
    private const val MIN_SPEED_MPS = 0.3

    /** Longer than this between points is a gap, not walking. */
    private val MAX_GAP: Duration = Duration.ofMinutes(5)

    fun hiking(points: List<TrackPoint>, weightKg: Double): Double {
        if (weightKg <= 0) return 0.0
        var kcal = 0.0
        points.groupBy { it.segment }.values.forEach { seg ->
            seg.sortedBy { it.timestamp }.zipWithNext { a, b ->
                val dt = Duration.between(a.timestamp, b.timestamp)
                if (dt.isNegative || dt.isZero || dt > MAX_GAP) return@zipWithNext
                val minutes = dt.toMillis() / 60_000.0
                val meters = distanceMeters(a.point, b.point)
                val speedMps = meters / (minutes * 60)
                if (speedMps < MIN_SPEED_MPS || speedMps > MAX_SPEED_MPS) return@zipWithNext
                val from = a.point.elevationMeters
                val to = b.point.elevationMeters
                // No altitude: counted as flat.
                val grade = if (from != null && to != null && meters > 0) ((to - from) / meters).coerceIn(0.0, 0.45) else 0.0
                kcal += perMinute(speedMps * 60, grade, weightKg, minutes)
            }
        }
        return kcal
    }

    private fun perMinute(speedMPerMin: Double, grade: Double, weightKg: Double, minutes: Double): Double {
        val vo2 = 0.1 * speedMPerMin + 1.8 * speedMPerMin * grade + 3.5
        return vo2 * weightKg / 1000.0 * 5.0 * minutes
    }
}
