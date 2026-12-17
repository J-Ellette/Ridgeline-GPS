/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate

/**
 * An active wildfire's perimeter (Session 21B), from the NIFC's interagency current perimeters (WFIGS).
 * [rings] are the outer rings of its polygons, as longitude/latitude points.
 */
data class FirePerimeter(
    val id: String,
    val name: String,
    val acres: Double?,
    /** Percent contained, 0 to 100. */
    val containedPercent: Double?,
    /** When the perimeter was last mapped. */
    val updated: Instant?,
    val rings: List<List<GeoPoint>>,
    /** NIFC's incident type: WF a wildfire, RX a prescribed burn, CX a complex (null: not asked for). */
    val category: String? = null,
) {
    /** A planned burn, not a wildfire (Session D03: Guardian doesn't announce these as fires). */
    val prescribed: Boolean get() = category.equals("RX", ignoreCase = true)

    /** The nearest the perimeter comes to [line], in metres (0 if the line crosses it). */
    fun distanceTo(line: List<GeoPoint>): Double = Hazards.distance(rings, line)
}

/** A fire near a line: how far, and the perimeter. */
data class FireNear(val fire: FirePerimeter, val distanceMeters: Double)

/**
 * The North American Public Avalanche Danger Scale, with its standard colours, as avalanche.org's display
 * guidelines require: [NO_RATING] is a grey fill with a blue outline, [NO_INFORMATION] (no current
 * forecast: expired, not yet started or off season) no fill with a black outline, and [EXTREME] a
 * thick red outline.
 */
enum class AvalancheDanger(val level: Int, val fill: String?, val outline: String, val outlineWidth: Float = 1.5f) {
    NO_INFORMATION(-2, null, "#000000"),
    NO_RATING(-1, "#888888", "#104EFB"),
    LOW(1, "#50B848", "#000000"),
    MODERATE(2, "#FFF200", "#000000"),
    CONSIDERABLE(3, "#F7941E", "#000000"),
    HIGH(4, "#ED1C24", "#000000"),
    EXTREME(5, "#231F20", "#ED1C24", 4f);

    val rated: Boolean get() = level >= 1

    companion object {
        /** The feed's danger_level (1–5; -1 or anything else is no rating). */
        fun of(level: Int?): AvalancheDanger = entries.firstOrNull { it.rated && it.level == level } ?: NO_RATING
    }
}

/**
 * An avalanche forecast zone (Session 21B), from avalanche.org's public map layer: today's danger, and
 * a link to the local avalanche center's full forecast, which is what to read before going.
 */
data class AvalancheZone(
    val id: String,
    val name: String,
    val center: String,
    val danger: AvalancheDanger,
    val travelAdvice: String?,
    val forecastUrl: String?,
    val offSeason: Boolean,
    val validFrom: Instant?,
    val validUntil: Instant?,
    val rings: List<List<GeoPoint>>,
) {
    fun contains(point: GeoPoint): Boolean = rings.any { Hazards.inside(it, point) }

    /** The forecast is past its end: say so, never show it as current. */
    fun expired(now: Instant): Boolean = validUntil != null && validUntil.isBefore(now)

    /** Within its start and end times, strictly: a rating with no times is never treated as current. */
    fun current(now: Instant): Boolean =
        !offSeason && validFrom != null && validUntil != null && !now.isBefore(validFrom) && now.isBefore(validUntil)

    /**
     * The danger to show at [now]: the rating only while the forecast is current; a zone the center
     * doesn't rate stays [AvalancheDanger.NO_RATING]; otherwise [AvalancheDanger.NO_INFORMATION].
     */
    fun dangerAt(now: Instant): AvalancheDanger = when {
        offSeason -> AvalancheDanger.NO_INFORMATION
        !danger.rated -> AvalancheDanger.NO_RATING
        current(now) -> danger
        else -> AvalancheDanger.NO_INFORMATION
    }
}

/** A SNOTEL station's latest daily values (Session 21B), from the NRCS Air and Water Database. */
data class SnotelReading(
    val stationId: String,
    val name: String,
    val point: GeoPoint,
    val elevationFeet: Double?,
    val distanceMeters: Double,
    val date: LocalDate,
    val snowDepthInches: Double?,
    val snowWaterInches: Double?,
    val temperatureF: Double?,
    val fetchedAt: Instant,
)

/** How a gauge's flow compares with the same day in past years (USGS day-of-year percentiles). */
enum class FlowLevel { MUCH_BELOW, BELOW, NORMAL, ABOVE, RUNNING_HIGH, VERY_HIGH }

/** The percentiles of daily mean flow on this day of the year, from the gauge's record. */
data class FlowNormals(val percentiles: Map<Int, Double>, val years: Int) {
    /** Where [cfs] falls: above the 90th percentile is running high; above the 95th, very high. */
    fun level(cfs: Double): FlowLevel? {
        fun p(n: Int) = percentiles[n]
        val p10 = p(10) ?: return null
        val p25 = p(25) ?: return null
        val p75 = p(75) ?: return null
        val p90 = p(90) ?: return null
        val p95 = p(95)
        return when {
            p95 != null && cfs > p95 -> FlowLevel.VERY_HIGH
            cfs > p90 -> FlowLevel.RUNNING_HIGH
            cfs > p75 -> FlowLevel.ABOVE
            cfs >= p25 -> FlowLevel.NORMAL
            cfs >= p10 -> FlowLevel.BELOW
            else -> FlowLevel.MUCH_BELOW
        }
    }
}

/** Geometry for hazards: points in polygons and distances to lines, on a local flat grid. */
object Hazards {
    /** Ray casting on longitude/latitude; fine at the scale of a fire or a forecast zone. */
    fun inside(ring: List<GeoPoint>, p: GeoPoint): Boolean {
        var inside = false
        var j = ring.lastIndex
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[j]
            if ((a.latitude > p.latitude) != (b.latitude > p.latitude) &&
                p.longitude < (b.longitude - a.longitude) * (p.latitude - a.latitude) / (b.latitude - a.latitude) + a.longitude
            ) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    /** The nearest [rings] come to [line]: 0 if any line point is inside, else the closest approach. */
    fun distance(rings: List<List<GeoPoint>>, line: List<GeoPoint>): Double {
        if (line.isEmpty() || rings.isEmpty()) return Double.MAX_VALUE
        val sampled = if (line.size > MAX_LINE_POINTS) line.filterIndexed { i, _ -> i % (line.size / MAX_LINE_POINTS + 1) == 0 } + line.last() else line
        if (sampled.any { p -> rings.any { inside(it, p) } }) return 0.0
        if (rings.any { crosses(it, sampled) }) return 0.0
        var best = Double.MAX_VALUE
        for (ring in rings) {
            val step = (ring.size / MAX_RING_POINTS + 1).coerceAtLeast(1)
            for (k in ring.indices step step) {
                val v = ring[k]
                val along = alongLine(sampled, v)
                if (along != null) best = minOf(best, along.offMeters) else best = minOf(best, distanceMeters(v, sampled.first()))
            }
        }
        return best
    }

    /** Whether any segment of [line] crosses an edge of [ring]: a line can cut a fire with no point inside. */
    private fun crosses(ring: List<GeoPoint>, line: List<GeoPoint>): Boolean {
        if (line.maxOf { it.latitude } < ring.minOf { it.latitude } || line.minOf { it.latitude } > ring.maxOf { it.latitude } ||
            line.maxOf { it.longitude } < ring.minOf { it.longitude } || line.minOf { it.longitude } > ring.maxOf { it.longitude }
        ) {
            return false
        }
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val b = line[i]
            for (j in 1 until ring.size) {
                if (segmentsCross(a, b, ring[j - 1], ring[j])) return true
            }
        }
        return false
    }

    private fun segmentsCross(p1: GeoPoint, p2: GeoPoint, q1: GeoPoint, q2: GeoPoint): Boolean {
        fun side(a: GeoPoint, b: GeoPoint, c: GeoPoint) =
            Math.signum((b.longitude - a.longitude) * (c.latitude - a.latitude) - (b.latitude - a.latitude) * (c.longitude - a.longitude))
        return side(p1, p2, q1) * side(p1, p2, q2) < 0 && side(q1, q2, p1) * side(q1, q2, p2) < 0
    }

    private const val MAX_LINE_POINTS = 400
    private const val MAX_RING_POINTS = 300
}

/** A gauge near the line and how its flow compares with normal for the day. */
data class GaugeCondition(val reading: GaugeReading, val level: FlowLevel?)

/**
 * Fire, snow and water along a trail or route (Session 21B), each with when it was fetched, so it can
 * be shown with its age offline. Empty lists with a fetch time mean "checked: none"; a null time means
 * never checked here.
 */
data class RouteConditions(
    val firesFetchedAt: Instant? = null,
    val fires: List<FireNear> = emptyList(),
    val avalancheFetchedAt: Instant? = null,
    /** Forecast zones the line passes through. */
    val avalanche: List<AvalancheZone> = emptyList(),
    val snotelFetchedAt: Instant? = null,
    val snotel: List<SnotelReading> = emptyList(),
    val gaugesFetchedAt: Instant? = null,
    val gauges: List<GaugeCondition> = emptyList(),
    /** Session 21D: satellite hotspots near the line (null with a fetch time: none). */
    val hotspotsFetchedAt: Instant? = null,
    val hotspots: HotspotsNear? = null,
    /** Session 21D: the worst air quality along the line in the latest hour (null: no monitors near it). */
    val airFetchedAt: Instant? = null,
    val air: AirNow? = null,
    /** Session 21D: the forecasts for the reporting areas the line passes through, from today on. */
    val airForecastFetchedAt: Instant? = null,
    val airForecasts: List<AirForecast> = emptyList(),
    /** Session M1: snow along the line from the day's SNODAS grid on the phone (null: no grid, or outside it). */
    val snowOnLine: SnowOnLine? = null,
    /** Session M2: burned areas the line runs through (null: not known now, e.g. no signal and no saved tiles). */
    val burns: BurnsOnLine? = null,
    /** Session X6: fire restrictions along the line from the phone's file (null: no file on the phone yet). */
    val fireRules: FireRulesHere? = null,
) {
    companion object {
        /** Fires this close to the line are listed; within [FIRE_WARN_METERS], warned about. */
        const val FIRE_NEAR_METERS = 40_000.0
        const val FIRE_WARN_METERS = 8_000.0

        /** SNOTEL stations this close to the line. */
        const val SNOTEL_NEAR_METERS = 25_000.0
    }
}
