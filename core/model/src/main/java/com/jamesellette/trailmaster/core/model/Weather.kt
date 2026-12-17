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
import kotlin.math.pow

/** One hour of the National Weather Service's hourly forecast (Session 21A). */
data class HourlyForecast(
    val start: Instant,
    val temperatureC: Double,
    /** Relative humidity, percent. */
    val humidity: Int?,
    val windKmh: Double?,
    /** "SW", as the NWS gives it. */
    val windDirection: String?,
    /** Chance of precipitation, percent. */
    val precipitationChance: Int?,
    /** "Mostly Cloudy". */
    val summary: String,
    val isDaytime: Boolean,
) {
    val feelsLikeC: Double get() = FeelsLike.celsius(temperatureC, humidity, windKmh)
}

/** An active NWS alert: a watch, warning or advisory. */
data class WeatherAlert(
    val id: String,
    /** "Flash Flood Warning". */
    val event: String,
    /** Extreme, Severe, Moderate, Minor or Unknown. */
    val severity: String,
    val headline: String?,
    val description: String,
    val instruction: String?,
    /** The counties or zones it covers. */
    val area: String,
    val onset: Instant?,
    /** When the hazard ends, else when the alert expires. */
    val ends: Instant?,
) {
    /** Over: past its end. */
    fun over(now: Instant): Boolean = ends != null && ends.isBefore(now)

    /** Warnings and severe or extreme alerts are shown first, and in red. */
    val serious: Boolean get() = severity == "Extreme" || severity == "Severe" || event.endsWith("Warning")
}

/** Where a UV index came from. */
enum class UvSource {
    /** The EPA's daily forecast for the ZIP code. */
    EPA,

    /** Worked out on the phone for a clear sky: no ZIP code there, or no signal. */
    CLEAR_SKY_ESTIMATE,
}

data class UvReading(val index: Int, val date: LocalDate, val source: UvSource) {
    val level: UvLevel get() = UvLevel.of(index)
}

/** The EPA / WHO bands. */
enum class UvLevel {
    LOW, MODERATE, HIGH, VERY_HIGH, EXTREME;

    companion object {
        fun of(index: Int): UvLevel = when {
            index <= 2 -> LOW
            index <= 5 -> MODERATE
            index <= 7 -> HIGH
            index <= 10 -> VERY_HIGH
            else -> EXTREME
        }
    }
}

/**
 * The weather saved for a place (Session 21A): the forecast, the alerts and the UV index, each with when
 * it was fetched, so it can be shown with its age when there's no signal.
 */
data class WeatherReport(
    val point: GeoPoint,
    /** "Boulder, CO": the NWS's nearest place. */
    val place: String?,
    val forecastFetchedAt: Instant?,
    val hours: List<HourlyForecast>,
    /** Null if the alerts have never been checked here. */
    val alertsCheckedAt: Instant?,
    val alerts: List<WeatherAlert>,
    val uv: UvReading?,
    /** The place's time zone ("America/Denver"), so times show as they are there. */
    val timeZone: String? = null,
) {
    /** The hours from the current one on. */
    fun hoursFrom(now: Instant): List<HourlyForecast> = hours.filter { it.start.plus(Duration.ofHours(1)).isAfter(now) }

    /** The forecast hour that [now] falls in, or null if the forecast doesn't reach it. */
    fun hourAt(now: Instant): HourlyForecast? = hours.lastOrNull { !it.start.isAfter(now) }?.takeIf { it.start.plus(Duration.ofHours(1)).isAfter(now) }

    fun forecastAge(now: Instant): Freshness = Freshness.of(Feed.FORECAST, forecastFetchedAt, now)

    fun alertsStatus(now: Instant): AlertsStatus = AlertsStatus.of(alertsCheckedAt, alerts, now)
}

/** The feeds whose age matters offline. Session 21B and 21D's feeds join this list. */
enum class Feed(
    /** Up to this age it's current: no warning. */
    val freshFor: Duration,
    /** From this age it's expired: shown as such, and not relied on. */
    val expiresAfter: Duration,
) {
    /** Forecasts change through the day, but a morning's forecast is still a fair guide that afternoon. */
    FORECAST(Duration.ofHours(3), Duration.ofHours(24)),

    /** Alerts can be issued at any minute: after 3 h without checking, say they're unavailable. */
    ALERTS(Duration.ofHours(1), Duration.ofHours(3)),

    /** A daily forecast: good for the day it's for (checked by date, not age). */
    UV(Duration.ofHours(12), Duration.ofHours(24)),

    /** Session 21B: fire perimeters are remapped about daily; a fire can grow fast. */
    FIRE(Duration.ofHours(6), Duration.ofHours(48)),

    /** Avalanche forecasts are issued each morning; also checked against the forecast's own end. */
    AVALANCHE(Duration.ofHours(12), Duration.ofHours(36)),

    /** SNOTEL daily values: yesterday's are current. */
    SNOTEL(Duration.ofHours(30), Duration.ofHours(96)),

    /** Stream gauges report every 15 minutes; a river can rise in hours. */
    STREAMFLOW(Duration.ofHours(6), Duration.ofHours(48)),

    /** Radar is only useful live. */
    RADAR(Duration.ofMinutes(15), Duration.ofHours(1)),

    /** Daily satellite imagery and snow cover, by the date they show (a few days behind). */
    IMAGERY(Duration.ofDays(4), Duration.ofDays(8)),

    /** Session 21D: satellite fire hotspots arrive within hours of each pass; a fire can start any time. */
    HOTSPOTS(Duration.ofHours(3), Duration.ofHours(24)),
    EARTHQUAKES(Duration.ofMinutes(30), Duration.ofHours(6)),

    /** Session 21D: air quality is reported hourly, and smoke can arrive within hours. */
    AIR_QUALITY(Duration.ofHours(2), Duration.ofHours(6)),

    /** Session 21D: air quality forecasts, issued each afternoon for today and tomorrow (also checked by date). */
    AIR_FORECAST(Duration.ofHours(12), Duration.ofHours(30)),

    /** Session X6: fire restrictions, checked by our job every 4 hours; orders often start the next morning. */
    FIRE_RULES(Duration.ofHours(8), Duration.ofHours(30)),
}

/** How old saved data is (Session 21A's freshness rules). */
enum class FreshnessLevel { FRESH, AGING, EXPIRED, NEVER }

data class Freshness(val level: FreshnessLevel, val fetchedAt: Instant?, val age: Duration?) {
    companion object {
        fun of(feed: Feed, fetchedAt: Instant?, now: Instant): Freshness {
            if (fetchedAt == null) return Freshness(FreshnessLevel.NEVER, null, null)
            val age = Duration.between(fetchedAt, now).coerceAtLeast(Duration.ZERO)
            val level = when {
                age < feed.freshFor -> FreshnessLevel.FRESH
                age < feed.expiresAfter -> FreshnessLevel.AGING
                else -> FreshnessLevel.EXPIRED
            }
            return Freshness(level, fetchedAt, age)
        }

        private fun Duration.coerceAtLeast(min: Duration) = if (this < min) min else this
    }
}

/**
 * The alerts as they can honestly be shown: active alerts, none active, or unavailable. "None active"
 * needs a recent check; an old check, or none, is "unavailable", never "no alerts".
 */
sealed interface AlertsStatus {
    data class Active(val alerts: List<WeatherAlert>, val checkedAt: Instant, val aging: Boolean) : AlertsStatus
    data class NoneActive(val checkedAt: Instant, val aging: Boolean) : AlertsStatus

    /** Never checked here, or last checked too long ago to count. */
    data class Unavailable(val lastCheckedAt: Instant?) : AlertsStatus

    companion object {
        fun of(checkedAt: Instant?, alerts: List<WeatherAlert>, now: Instant): AlertsStatus {
            val f = Freshness.of(Feed.ALERTS, checkedAt, now)
            if (checkedAt == null || f.level == FreshnessLevel.EXPIRED || f.level == FreshnessLevel.NEVER) return Unavailable(checkedAt)
            val current = alerts.filterNot { it.over(now) }.sortedByDescending { it.serious }
            val aging = f.level == FreshnessLevel.AGING
            return if (current.isEmpty()) NoneActive(checkedAt, aging) else Active(current, checkedAt, aging)
        }
    }
}

/** The NWS's apparent temperature: wind chill when cold and windy, heat index when hot. */
object FeelsLike {
    fun celsius(temperatureC: Double, humidity: Int?, windKmh: Double?): Double {
        val wind = windKmh ?: 0.0
        if (temperatureC <= 10.0 && wind > 4.8) {
            val v = wind.pow(0.16)
            return 13.12 + 0.6215 * temperatureC - 11.37 * v + 0.3965 * temperatureC * v
        }
        if (temperatureC >= 26.7 && humidity != null) {
            val t = temperatureC * 9 / 5 + 32
            val r = humidity.toDouble()
            val hi = -42.379 + 2.04901523 * t + 10.14333127 * r - 0.22475541 * t * r - 0.00683783 * t * t -
                0.05481717 * r * r + 0.00122874 * t * t * r + 0.00085282 * t * r * r - 0.00000199 * t * t * r * r
            return (hi - 32) * 5 / 9
        }
        return temperatureC
    }
}

/**
 * The pressure trend from the phone's barometer (Session 21A), reduced to sea level with the altitude so
 * climbing a hill doesn't read as a storm coming. A fall of [WARN_HPA] or more in three hours is the
 * classic sign of a front: worth a warning.
 */
class PressureTrend {
    private data class Sample(val atMillis: Long, val seaLevelHpa: Double)

    private val samples = ArrayDeque<Sample>()

    /** A reading: the barometer's [stationHpa] at [altitudeMeters] (GPS or the map's elevation). */
    fun add(atMillis: Long, stationHpa: Double, altitudeMeters: Double) {
        if (stationHpa !in 300.0..1100.0) return
        val last = samples.lastOrNull()
        // One a minute is plenty, and keeps six hours small.
        if (last != null && atMillis - last.atMillis < SAMPLE_MILLIS) return
        samples.addLast(Sample(atMillis, seaLevel(stationHpa, altitudeMeters)))
        while (samples.isNotEmpty() && atMillis - samples.first().atMillis > KEEP_MILLIS) samples.removeFirst()
    }

    fun clear() = samples.clear()

    /** The change over the last three hours, hPa (a least-squares slope), or null with under 90 minutes of readings. */
    fun changeOver3h(): Double? {
        val end = samples.lastOrNull()?.atMillis ?: return null
        val window = samples.filter { end - it.atMillis <= WINDOW_MILLIS }
        if (window.size < MIN_SAMPLES || end - window.first().atMillis < MIN_SPAN_MILLIS) return null
        val xs = window.map { (it.atMillis - end) / 3_600_000.0 }
        val ys = window.map { it.seaLevelHpa }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx == 0.0) return null
        val slope = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
        return slope * 3
    }

    val latestHpa: Double? get() = samples.lastOrNull()?.seaLevelHpa

    fun tendency(): PressureTendency? = changeOver3h()?.let { PressureTendency.of(it) }

    companion object {
        const val WARN_HPA = 3.0
        private const val SAMPLE_MILLIS = 60_000L
        private const val KEEP_MILLIS = 6 * 3_600_000L
        private const val WINDOW_MILLIS = 3 * 3_600_000L
        private const val MIN_SPAN_MILLIS = 90 * 60_000L
        private const val MIN_SAMPLES = 20

        /** The barometric formula: station pressure at [altitudeMeters] as it would read at sea level. */
        fun seaLevel(stationHpa: Double, altitudeMeters: Double): Double =
            stationHpa / (1 - 0.0065 * altitudeMeters / 288.15).pow(5.255)
    }
}

/** The barometer now: sea-level pressure, hPa, and the change over three hours when there's enough history. */
data class PressureReading(val seaLevelHpa: Double, val change3hHpa: Double?, val tendency: PressureTendency?)

enum class PressureTendency {
    RISING, STEADY, FALLING, FALLING_FAST;

    companion object {
        fun of(changeHpa: Double): PressureTendency = when {
            changeHpa <= -PressureTrend.WARN_HPA -> FALLING_FAST
            changeHpa <= -1.0 -> FALLING
            changeHpa >= 1.0 -> RISING
            else -> STEADY
        }
    }
}

/** A clear-sky UV index, for where the EPA has no forecast (Session 21A). Labelled as an estimate. */
object UvEstimate {
    /**
     * The day's peak UV index on [date] at [point], [elevationMeters] up, under a clear sky with average ozone
     * (Madronich's 12.5 μ^2.42 rule, about 7% more per kilometre of height). Clouds only lower it.
     */
    fun clearSkyPeak(point: GeoPoint, date: LocalDate, elevationMeters: Double = 0.0): Int {
        val mu = SunTimes.noonCosZenith(point, date)
        if (mu <= 0) return 0
        val uvi = 12.5 * mu.pow(2.42) * (1 + 0.07 * (elevationMeters / 1000).coerceAtLeast(0.0))
        return Math.round(uvi).toInt()
    }
}
