/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToLong

/** A formatted number and its unit, kept apart so the UI can style them differently. */
data class Measurement(val value: String, val unit: String) {
    override fun toString() = "$value $unit"
}

/**
 * Formats distances, elevations, pace, speed and durations in the user's unit system.
 * All inputs are SI (metres, seconds, metres per second). Imperial is the default.
 */
class UnitFormatter(
    val unitSystem: UnitSystem = UnitSystem.IMPERIAL,
    private val locale: Locale = Locale.getDefault(),
) {
    private val oneDecimal = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }
    private val twoDecimals = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    private val whole = NumberFormat.getIntegerInstance(locale)

    /** Miles or kilometres; switches to feet below 0.1 mi or metres below 1 km. */
    fun distance(meters: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> {
            val miles = meters / METERS_PER_MILE
            if (miles < 0.1) {
                Measurement(whole.format((meters * FEET_PER_METER).roundToLong()), "ft")
            } else {
                Measurement(oneDecimal.format(miles), "mi")
            }
        }
        UnitSystem.METRIC -> {
            if (meters < 1000) {
                Measurement(whole.format(meters.roundToLong()), "m")
            } else {
                Measurement(oneDecimal.format(meters / 1000), "km")
            }
        }
    }

    /**
     * A distance to be spoken (Session 20B's spoken cues): rounded as people say it ("200 feet", "0.3 miles",
     * "150 metres"), with the unit as a word.
     */
    fun spokenDistance(meters: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> {
            val miles = meters / METERS_PER_MILE
            if (miles < 0.1) {
                val feet = (meters * FEET_PER_METER / 50.0).roundToLong().coerceAtLeast(1) * 50
                Measurement(whole.format(feet), "feet")
            } else {
                val text = oneDecimal.format(miles)
                Measurement(text, if (text == oneDecimal.format(1.0)) "mile" else "miles")
            }
        }
        UnitSystem.METRIC -> {
            if (meters < 1000) {
                val step = if (meters < 200) 10.0 else 50.0
                Measurement(whole.format(((meters / step).roundToLong().coerceAtLeast(1) * step).toLong()), "metres")
            } else {
                val text = oneDecimal.format(meters / 1000)
                Measurement(text, if (text == oneDecimal.format(1.0)) "kilometre" else "kilometres")
            }
        }
    }

    /** Elevation or elevation gain, in whole feet or metres. */
    fun elevation(meters: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(whole.format((meters * FEET_PER_METER).roundToLong()), "ft")
        UnitSystem.METRIC -> Measurement(whole.format(meters.roundToLong()), "m")
    }

    /** Minutes per mile or per kilometre, e.g. "18:30 /mi". Shows "--" when not moving. */
    fun pace(metersPerSecond: Double): Measurement {
        val unit = if (unitSystem == UnitSystem.IMPERIAL) "/mi" else "/km"
        if (metersPerSecond <= MIN_MOVING_SPEED) return Measurement("--", unit)
        val unitMeters = if (unitSystem == UnitSystem.IMPERIAL) METERS_PER_MILE else 1000.0
        val totalSeconds = (unitMeters / metersPerSecond).roundToLong()
        if (totalSeconds >= 100 * 60) return Measurement("--", unit)
        return Measurement(String.format(locale, "%d:%02d", totalSeconds / 60, totalSeconds % 60), unit)
    }

    fun speed(metersPerSecond: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(oneDecimal.format(metersPerSecond * SECONDS_PER_HOUR / METERS_PER_MILE), "mph")
        UnitSystem.METRIC -> Measurement(oneDecimal.format(metersPerSecond * SECONDS_PER_HOUR / 1000), "km/h")
    }

    /** "38°F" or "3°C" (Session 21A); the unit is part of the value. */
    fun temperature(celsius: Double): String = when (unitSystem) {
        UnitSystem.IMPERIAL -> "${whole.format(Math.round(celsius * 9 / 5 + 32))}°F"
        UnitSystem.METRIC -> "${whole.format(Math.round(celsius))}°C"
    }

    fun temperaturePrecise(celsius: Double): String = when (unitSystem) {
        UnitSystem.IMPERIAL -> "${oneDecimal.format(celsius * 9 / 5 + 32)}°F"
        UnitSystem.METRIC -> "${oneDecimal.format(celsius)}°C"
    }

    /** Wind, in whole mph or km/h (Session 21A). */
    fun windSpeed(kmh: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(whole.format(Math.round(kmh * 1000 / METERS_PER_MILE)), "mph")
        UnitSystem.METRIC -> Measurement(whole.format(Math.round(kmh)), "km/h")
    }

    /** Sea-level pressure: "29.92 inHg" or "1013 hPa" (Session 21A). */
    fun pressure(hpa: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(twoDecimals.format(hpa * INHG_PER_HPA), "inHg")
        UnitSystem.METRIC -> Measurement(whole.format(Math.round(hpa)), "hPa")
    }

    fun pressurePrecise(hpa: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(twoDecimals.format(hpa * INHG_PER_HPA), "inHg")
        UnitSystem.METRIC -> Measurement(twoDecimals.format(hpa), "hPa")
    }

    /** A pressure change, signed: "-0.12 inHg" or "-4 hPa". */
    fun pressureChange(hpa: Double): Measurement = when (unitSystem) {
        UnitSystem.IMPERIAL -> Measurement(signed(twoDecimals.format(hpa * INHG_PER_HPA), hpa), "inHg")
        UnitSystem.METRIC -> Measurement(signed(oneDecimal.format(hpa), hpa), "hPa")
    }

    private fun signed(text: String, value: Double) = if (value > 0 && !text.startsWith("+")) "+$text" else text

    /** "2 h 05 min", "45 min" or "< 1 min". Unit-system independent. */
    fun duration(seconds: Long): String {
        val minutes = seconds / 60
        return when {
            seconds < 60 -> "< 1 min"
            minutes < 60 -> "$minutes min"
            else -> String.format(locale, "%d h %02d min", minutes / 60, minutes % 60)
        }
    }

    /** "1:02:03" style clock for live recording time. */
    fun clock(seconds: Long): String =
        String.format(locale, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)

    companion object {
        const val METERS_PER_MILE = 1609.344
        const val FEET_PER_METER = 3.280839895
        const val INHG_PER_HPA = 0.0295299830714
        private const val SECONDS_PER_HOUR = 3600.0
        private const val MIN_MOVING_SPEED = 0.05
    }
}
