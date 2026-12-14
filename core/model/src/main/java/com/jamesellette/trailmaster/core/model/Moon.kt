/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** The moon's phase, by its angle from the sun as seen from Earth. */
enum class MoonPhase { NEW, WAXING_CRESCENT, FIRST_QUARTER, WAXING_GIBBOUS, FULL, WANING_GIBBOUS, LAST_QUARTER, WANING_CRESCENT }

/**
 * The moon tonight (Session M3), from sunset to the next sunrise where the hiker is: how much of it is lit,
 * when it rises or sets in those hours, and how long the night is without it. Worked out on the phone
 * (low-precision formulas, good to a few minutes), so it needs no signal.
 */
data class MoonTonight(
    /** Lit share of the disc, 0 (new) to 1 (full), at nightfall. */
    val illumination: Double,
    val phase: MoonPhase,
    val duskAt: Instant,
    val dawnAt: Instant,
    /** Up at nightfall. */
    val upAtDusk: Boolean,
    /** Rises after nightfall and before dawn (null: doesn't). */
    val rises: Instant?,
    /** Sets after nightfall and before dawn (null: doesn't). */
    val sets: Instant?,
    /** The hours of the night with the moon down. */
    val moonless: Duration,
) {
    val night: Duration get() = Duration.between(duskAt, dawnAt)

    companion object {
        private val STEP: Duration = Duration.ofMinutes(10)

        /** The night that starts on [date] at [point], as the clocks of [zone] show it. */
        fun of(point: GeoPoint, date: LocalDate, zone: ZoneId): MoonTonight {
            val sun = SunTimes.of(point, date)
            val next = SunTimes.of(point, date.plusDays(1))
            val dusk = sun.sunset ?: date.atTime(20, 0).atZone(zone).toInstant()
            val dawn = next.sunrise?.takeIf { it.isAfter(dusk) } ?: date.plusDays(1).atTime(6, 0).atZone(zone).toInstant()
            var rises: Instant? = null
            var sets: Instant? = null
            var t = dusk
            var alt = Moon.altitude(t, point) - Moon.HORIZON
            val upAtDusk = alt > 0
            var downSeconds = 0L
            while (t.isBefore(dawn)) {
                val u = minOf(t.plus(STEP), dawn)
                val a = Moon.altitude(u, point) - Moon.HORIZON
                val seconds = Duration.between(t, u).seconds
                if ((alt > 0) != (a > 0)) {
                    val f = alt / (alt - a)
                    val at = t.plusSeconds((seconds * f).toLong())
                    if (a > 0) rises = rises ?: at else sets = sets ?: at
                    downSeconds += if (a > 0) (seconds * f).toLong() else (seconds * (1 - f)).toLong()
                } else if (a <= 0) {
                    downSeconds += seconds
                }
                t = u
                alt = a
            }
            val elongation = Moon.elongation(dusk)
            return MoonTonight(
                illumination = (1 - cos(elongation)) / 2,
                phase = Moon.phase(elongation),
                duskAt = dusk,
                dawnAt = dawn,
                upAtDusk = upAtDusk,
                rises = rises,
                sets = sets,
                moonless = Duration.ofSeconds(downSeconds),
            )
        }
    }
}

/** Where the moon is: the low-precision series (about a degree), plenty for rise and set to a few minutes. */
internal object Moon {
    /** The moon's centre rises and sets at about this altitude (parallax, refraction and its half-width). */
    const val HORIZON = 0.125 * PI / 180

    private const val RAD = PI / 180
    private const val J2000_MILLIS = 946_728_000_000L // 2000-01-01T12:00:00Z
    private const val OBLIQUITY = 23.4397 * RAD

    private fun days(t: Instant): Double = (t.toEpochMilli() - J2000_MILLIS) / 86_400_000.0

    /** The moon's ecliptic longitude and latitude, in radians. */
    private fun ecliptic(d: Double): Pair<Double, Double> {
        val l = (218.316 + 13.176396 * d) * RAD
        val m = (134.963 + 13.064993 * d) * RAD
        val f = (93.272 + 13.229350 * d) * RAD
        return (l + 6.289 * RAD * sin(m)) to (5.128 * RAD * sin(f))
    }

    private fun sunLongitude(d: Double): Double {
        val m = (357.5291 + 0.98560028 * d) * RAD
        val c = (1.9148 * sin(m) + 0.02 * sin(2 * m) + 0.0003 * sin(3 * m)) * RAD
        return m + c + 102.9372 * RAD + PI
    }

    /** The moon's angle east of the sun along the ecliptic, 0 (new) to 2π. */
    fun elongation(t: Instant): Double {
        val d = days(t)
        val e = (ecliptic(d).first - sunLongitude(d)) % (2 * PI)
        return if (e < 0) e + 2 * PI else e
    }

    fun phase(elongation: Double): MoonPhase {
        val eighth = ((elongation / (2 * PI) * 8 + 0.5).toInt()) % 8
        return MoonPhase.entries[eighth]
    }

    /** The moon's altitude above the horizon at [point], in radians (geocentric). */
    fun altitude(t: Instant, point: GeoPoint): Double {
        val d = days(t)
        val (l, b) = ecliptic(d)
        val ra = atan2(sin(l) * cos(OBLIQUITY) - tan(b) * sin(OBLIQUITY), cos(l))
        val dec = asin(sin(b) * cos(OBLIQUITY) + cos(b) * sin(OBLIQUITY) * sin(l))
        val sidereal = (280.16 + 360.9856235 * d) * RAD + point.longitude * RAD
        val h = sidereal - ra
        val phi = point.latitude * RAD
        return asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h))
    }
}
