/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate
import kotlin.math.cos

/**
 * A satellite fire detection (Session 21D), from NASA FIRMS: a 375 m VIIRS pixel (or 1 km MODIS) that
 * was hot when the satellite passed. Often a fire nobody has mapped yet; sometimes a flare or a burn pile.
 */
data class FireHotspot(
    val point: GeoPoint,
    val detectedAt: Instant,
    /** The satellite: NOAA-20, NOAA-21, Suomi NPP, Terra or Aqua. */
    val satellite: String,
    /** VIIRS: low, nominal or high; MODIS: 0–100. */
    val confidence: String?,
    /** Fire radiative power, megawatts. */
    val frpMw: Double?,
)

/** Hotspots near a line: how many, the nearest and how far it is, and the latest detection. */
data class HotspotsNear(val count: Int, val nearest: FireHotspot, val nearestMeters: Double, val latest: Instant)

/**
 * The Air Quality Index's categories with the EPA's official colours (AQI Technical Assistance Document),
 * which AirNow's guidelines ask apps to keep.
 */
enum class AqiCategory(val code: Int, val color: String, val textColor: String) {
    GOOD(1, "#00E400", "#000000"),
    MODERATE(2, "#FFFF00", "#000000"),
    SENSITIVE(3, "#FF7E00", "#000000"),
    UNHEALTHY(4, "#FF0000", "#FFFFFF"),
    VERY_UNHEALTHY(5, "#8F3F97", "#FFFFFF"),
    HAZARDOUS(6, "#7E0023", "#FFFFFF"),
    ;

    /** Unhealthy for sensitive groups and worse: worth a warning. */
    val warns: Boolean get() = code >= SENSITIVE.code

    companion object {
        fun of(code: Int?): AqiCategory? = entries.firstOrNull { it.code == code }

        /** AirNow's category names. */
        fun named(name: String?): AqiCategory? = when (name?.trim()?.lowercase()) {
            "good" -> GOOD
            "moderate" -> MODERATE
            "unhealthy for sensitive groups", "usg" -> SENSITIVE
            "unhealthy" -> UNHEALTHY
            "very unhealthy" -> VERY_UNHEALTHY
            "hazardous" -> HAZARDOUS
            else -> null
        }
    }
}

/** An area of one AQI category in the latest hour (AirNow's contours, ozone and PM2.5 combined). */
data class AqiArea(val category: AqiCategory, val observedAt: Instant?, val rings: List<List<GeoPoint>>) {
    fun contains(point: GeoPoint): Boolean = rings.any { Hazards.inside(it, point) }
}

/** A reporting area's air quality forecast for one day (AirNow, from the state or local air agency). */
data class AirForecast(
    val area: String,
    val agency: String,
    val date: LocalDate,
    val category: AqiCategory?,
    /** The pollutant that sets the category: PM2.5, ozone, PM10, NO2 or CO. */
    val pollutant: String?,
    /** The agency has called an air quality action day. */
    val actionDay: Boolean,
)

/** Air quality now along a line: the worst category it passes through, and the hour it's for. */
data class AirNow(val category: AqiCategory, val observedAt: Instant?)

object AirAndHotspots {
    /** Hotspots this close to the line are counted; within [RouteConditions.FIRE_WARN_METERS], warned about. */
    const val HOTSPOT_NEAR_METERS = 40_000.0

    /** The worst AQI category along [line], or null where AirNow has no contour (no monitors nearby). */
    fun airAlong(areas: List<AqiArea>, line: List<GeoPoint>): AirNow? {
        if (line.isEmpty() || areas.isEmpty()) return null
        val points = sample(line)
        val worst = areas.filter { a -> points.any(a::contains) }.maxByOrNull { it.category.code } ?: return null
        return AirNow(worst.category, worst.observedAt)
    }

    /** The hotspots within [within] metres of [line]: how many, the nearest, and the latest. */
    fun hotspotsNear(spots: List<FireHotspot>, line: List<GeoPoint>, within: Double = HOTSPOT_NEAR_METERS): HotspotsNear? {
        if (line.isEmpty() || spots.isEmpty()) return null
        val pad = within / 111_195.0
        val minLat = line.minOf { it.latitude } - pad
        val maxLat = line.maxOf { it.latitude } + pad
        val padLon = pad / cos(Math.toRadians(line.first().latitude)).coerceAtLeast(0.2)
        val minLon = line.minOf { it.longitude } - padLon
        val maxLon = line.maxOf { it.longitude } + padLon
        val sampled = sample(line)
        val near = spots.asSequence()
            .filter { it.point.latitude in minLat..maxLat && it.point.longitude in minLon..maxLon }
            .map { s -> s to distance(sampled, s.point) }
            .filter { it.second <= within }
            .toList()
        val nearest = near.minByOrNull { it.second } ?: return null
        return HotspotsNear(near.size, nearest.first, nearest.second, near.maxOf { it.first.detectedAt })
    }

    /** The forecasts for the reporting areas [line] passes through, worst first for each day. */
    fun forecastsFor(forecasts: List<AirForecast>, today: LocalDate): List<AirForecast> =
        forecasts.filter { !it.date.isBefore(today) }
            .sortedWith(compareBy<AirForecast> { it.date }.thenByDescending { it.category?.code ?: 0 })

    private fun distance(line: List<GeoPoint>, p: GeoPoint): Double =
        if (line.size >= 2) alongLine(line, p)?.offMeters ?: distanceMeters(line.first(), p) else distanceMeters(line.first(), p)

    private fun sample(line: List<GeoPoint>): List<GeoPoint> =
        if (line.size <= MAX_POINTS) line else line.filterIndexed { i, _ -> i % (line.size / MAX_POINTS + 1) == 0 } + line.last()

    private const val MAX_POINTS = 300
}
