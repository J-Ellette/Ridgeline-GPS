/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compass arithmetic (Session 18B). Declination (east positive) comes from NOAA's World Magnetic
 * Model, which Android ships as `GeomagneticField`: true = magnetic + declination.
 */
object Compass {
    /** [degrees] in 0 until 360. */
    fun normalise(degrees: Double): Double {
        val d = degrees % 360.0
        return if (d < 0) d + 360.0 else d
    }

    fun magneticToTrue(magnetic: Double, declination: Double) = normalise(magnetic + declination)

    fun trueToMagnetic(trueHeading: Double, declination: Double) = normalise(trueHeading - declination)

    /** A true heading in the chosen [north]; magnetic needs the [declination] (null: left as true). */
    fun shown(trueHeading: Double, north: NorthReference, declination: Double?): Double =
        if (north == NorthReference.MAGNETIC && declination != null) trueToMagnetic(trueHeading, declination) else normalise(trueHeading)

    /** The signed shortest turn from [from] to [to], -180 to 180. */
    fun difference(from: Double, to: Double): Double {
        val d = normalise(to - from)
        return if (d > 180.0) d - 360.0 else d
    }

    /** Smooths a jittery heading, taking the short way round through north. */
    fun smooth(previous: Double?, next: Double, factor: Double = 0.2): Double =
        if (previous == null) normalise(next) else normalise(previous + difference(previous, next) * factor)

    /** N, NE, E … NW. */
    fun point(degrees: Double): String = POINTS[((normalise(degrees) + 22.5) / 45.0).toInt() % 8]

    /** "8.1° E", "3.4° W" or "0.0°". */
    fun declinationText(declination: Double): String {
        val tenths = (abs(declination) * 10).roundToInt()
        val side = when {
            tenths == 0 -> ""
            declination > 0 -> " E"
            else -> " W"
        }
        return "${tenths / 10}.${tenths % 10}°$side"
    }

    private val POINTS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
}
