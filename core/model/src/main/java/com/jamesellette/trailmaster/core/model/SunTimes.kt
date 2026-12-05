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
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Sunrise, sunset and the end of civil twilight for a day and place (Session 21A), worked out on the
 * phone with NOAA's solar equations (good to about a minute below the polar circles). All instants are
 * UTC; null when the sun doesn't rise or set that day.
 */
data class SunTimes(
    val date: LocalDate,
    val sunrise: Instant?,
    val sunset: Instant?,
    /** Civil dusk: the sun 6° below the horizon, the end of usable light. */
    val dusk: Instant?,
    /** The sun up all day (midnight sun) or down all day (polar night), when there's no sunrise. */
    val allDay: Boolean? = null,
) {
    /** Daylight left at [now]: until sunset, zero after it, null if the day has no sunset. */
    fun daylightLeft(now: Instant): Duration? {
        val set = sunset ?: return null
        if (sunrise != null && now.isBefore(sunrise)) return Duration.between(sunrise, set)
        return if (now.isBefore(set)) Duration.between(now, set) else Duration.ZERO
    }

    companion object {
        /** [date] is the local calendar day at [point]; pass the date in the place's time zone. */
        fun of(point: GeoPoint, date: LocalDate): SunTimes {
            // The longitude gives a first guess at local noon in UTC, so the day's terms are taken near it.
            val (eqTime, decl) = terms(date, 12.0 - point.longitude / 15.0)
            val noonMinutes = 720 - 4 * point.longitude - eqTime
            val rise = hourAngle(point.latitude, decl, SUNRISE_ZENITH)
            val civil = hourAngle(point.latitude, decl, CIVIL_ZENITH)
            val midnight = date.atStartOfDay().toInstant(ZoneOffset.UTC)
            fun at(minutes: Double): Instant = midnight.plusMillis((minutes * 60_000).toLong())
            if (rise == null) {
                // Above the horizon at noon: midnight sun; below: polar night.
                return SunTimes(date, null, null, civil?.let { at(noonMinutes + 4 * it) }, allDay = noonCosZenith(point, date) > 0)
            }
            return SunTimes(
                date = date,
                sunrise = at(noonMinutes - 4 * rise),
                sunset = at(noonMinutes + 4 * rise),
                dusk = civil?.let { at(noonMinutes + 4 * it) },
            )
        }

        /** The cosine of the sun's zenith angle at solar noon: 1 overhead, 0 on the horizon. */
        fun noonCosZenith(point: GeoPoint, date: LocalDate): Double {
            val (_, decl) = terms(date, 12.0 - point.longitude / 15.0)
            val lat = Math.toRadians(point.latitude)
            return sin(lat) * sin(decl) + cos(lat) * cos(decl)
        }

        private const val SUNRISE_ZENITH = 90.833
        private const val CIVIL_ZENITH = 96.0

        /** The equation of time (minutes) and declination (radians) at [utcHour] on [date]. */
        private fun terms(date: LocalDate, utcHour: Double): Pair<Double, Double> {
            val g = 2 * PI / (if (date.isLeapYear) 366 else 365) * (date.dayOfYear - 1 + (utcHour - 12) / 24)
            val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
            val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) +
                0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
            return eqTime to decl
        }

        /** The hour angle (degrees) at which the sun's zenith is [zenith], or null if it never is that day. */
        private fun hourAngle(latitude: Double, decl: Double, zenith: Double): Double? {
            val lat = Math.toRadians(latitude)
            val x = cos(Math.toRadians(zenith)) / (cos(lat) * cos(decl)) - tan(lat) * tan(decl)
            if (x < -1 || x > 1) return null
            return Math.toDegrees(acos(x))
        }
    }
}
