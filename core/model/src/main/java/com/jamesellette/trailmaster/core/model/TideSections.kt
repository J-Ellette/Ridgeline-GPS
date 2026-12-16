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

/**
 * A stretch of coast that can only be passed below a tide height (Session D01), hand-picked with the station
 * and height its land manager gives: never the nearest station picked automatically.
 */
data class TideSection(
    val id: String,
    val name: String,
    val area: String,
    /** The land manager's own description of it. */
    val where: String,
    val belowFeet: Double,
    val stationId: String,
    val source: String,
    val url: String,
    val line: List<GeoPoint>,
    val note: String? = null,
    /** The pace the land manager says to plan on through it, if any (the BLM's 1 mile an hour on the Lost Coast). */
    val mph: Double? = null,
) {
    val lengthMeters: Double = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()

    /** How long it takes at [mph]; null where there's no pace to go by (a single headland). */
    val crossing: Duration? = mph?.takeIf { it > 0 }?.let { Duration.ofSeconds((lengthMeters / METERS_PER_MILE / it * 3600).toLong()) }

    val middle: GeoPoint get() = line[line.size / 2]

    companion object {
        const val METERS_PER_MILE = 1609.344
    }
}

/** A tide-limited section on a line, and where along it. */
data class SectionOnLine(val section: TideSection, val fromMeters: Double, val toMeters: Double, val at: GeoPoint)

/** One day's tide for a section at its chosen station. */
data class SectionTide(
    val section: TideSection,
    val station: TideStation,
    /** From the section to its station. */
    val stationMeters: Double,
    val date: LocalDate,
    val zone: ZoneId,
    val extremes: List<TideExtreme>,
    /** The day's times below the section's height. */
    val windows: List<TideWindow>,
    /** Those times between sunrise and sunset. */
    val daylight: List<TideWindow>,
) {
    /** Whether there's a daylight window long enough to get through (with the land manager's pace, if given). */
    val passableInDaylight: Boolean get() = usable.isNotEmpty()

    /** The daylight windows long enough to get through. */
    val usable: List<TideWindow> get() = daylight.filter { w -> section.crossing?.let { w.duration >= it } ?: (w.duration >= MIN_WINDOW) }

    companion object {
        /** A window shorter than this isn't worth showing as a way through. */
        val MIN_WINDOW: Duration = Duration.ofMinutes(15)
    }
}

object TideSections {
    /** A section is on a line when part of it is this close. */
    const val ON_METERS = 150.0

    /** Coast within this distance of a line's start gets the nearest station's tides on the page, for reference. */
    const val STATION_NEAR_METERS = 5_000.0

    /** The sections [line] passes through, in order along it. */
    fun on(sections: List<TideSection>, line: List<GeoPoint>): List<SectionOnLine> {
        if (line.size < 2) return emptyList()
        val b = BoundingBox.of(line) ?: return emptyList()
        val pad = ON_METERS / 111_000.0
        val padLon = pad / kotlin.math.cos(Math.toRadians(b.center.latitude)).coerceAtLeast(0.1)
        val box = BoundingBox(b.south - pad, b.west - padLon, b.north + pad, b.east + padLon)
        return sections.mapNotNull { s ->
            val near = s.line.filter { it in box }.mapNotNull { p -> alongLine(line, p)?.takeIf { it.offMeters <= ON_METERS }?.let { p to it } }
            if (near.isEmpty()) return@mapNotNull null
            val first = near.minBy { it.second.alongMeters }
            val last = near.maxBy { it.second.alongMeters }
            SectionOnLine(s, first.second.alongMeters, last.second.alongMeters, first.first)
        }.sortedBy { it.fromMeters }
    }

    /**
     * The sections on any of a trail's [parts] (its main line, then its branches), each once: a trail's pieces
     * that don't join (the Lost Coast's King Range and Sinkyone halves) are branches.
     */
    fun onParts(sections: List<TideSection>, parts: List<List<GeoPoint>>): List<SectionOnLine> =
        parts.flatMap { on(sections, it) }.distinctBy { it.section.id }

    /** The section's tide on [date] (its station's day), or null without the station's constants. */
    fun day(stations: TideStations, section: TideSection, date: LocalDate): SectionTide? {
        val station = stations.byId(section.stationId) ?: return null
        val zone = runCatching { ZoneId.of(station.zone) }.getOrNull() ?: return null
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val curve = Tides.curve(stations, station, start, end) ?: return null
        val threshold = section.belowFeet / Tides.FEET_PER_METER
        val windows = Tides.below(curve, threshold)
        val sun = SunTimes.of(section.middle, date)
        val daylight = when {
            sun.sunrise != null && sun.sunset != null -> clip(windows, sun.sunrise, sun.sunset)
            sun.allDay == true -> windows
            else -> emptyList()
        }
        return SectionTide(section, station, distanceMeters(section.middle, station.point), date, zone, curve.extremes(), windows, daylight)
    }

    /** The day's highs and lows at the station nearest [point], within [STATION_NEAR_METERS]; for the tide card. */
    fun nearestDay(stations: TideStations, point: GeoPoint, date: LocalDate): Pair<Pair<TideStation, Double>, List<TideExtreme>>? {
        val (station, meters) = stations.near(point, STATION_NEAR_METERS, limit = 1).firstOrNull() ?: return null
        val zone = runCatching { ZoneId.of(station.zone) }.getOrNull() ?: return null
        val start = date.atStartOfDay(zone).toInstant()
        val curve = Tides.curve(stations, station, start, date.plusDays(1).atStartOfDay(zone).toInstant()) ?: return null
        return (station to meters) to curve.extremes()
    }

    private fun clip(windows: List<TideWindow>, from: Instant, to: Instant): List<TideWindow> = windows.mapNotNull { w ->
        val a = maxOf(w.start, from)
        val b = minOf(w.end, to)
        if (a < b) TideWindow(a, b) else null
    }
}
