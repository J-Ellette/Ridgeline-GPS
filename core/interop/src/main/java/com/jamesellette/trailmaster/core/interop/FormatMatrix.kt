/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Things a file can carry. */
enum class GeoField {
    NAMES,
    TRACKS,
    /** Tracks keep their segments (pauses, signal loss) apart. */
    SEGMENTS,
    TIMES,
    ELEVATION,
    HEART_RATE,
    CADENCE,
    TEMPERATURE,
    HUMIDITY,
    PRESSURE,
    /** Planned lines kept as routes, apart from tracks. */
    ROUTES,
    WAYPOINTS,
    WAYPOINT_DESCRIPTIONS,
    WAYPOINT_SYMBOLS,
}

/**
 * Which fields survive in each format: what a reader takes in and, for formats we write, what a
 * round trip through it keeps. The tests check exactly these, so the table can't drift from the code.
 */
object FormatMatrix {
    val fields: Map<GeoFormat, Set<GeoField>> = mapOf(
        GeoFormat.GPX to GeoField.entries.toSet(),
        GeoFormat.KML to setOf(
            GeoField.NAMES, GeoField.TRACKS, GeoField.SEGMENTS, GeoField.TIMES, GeoField.ELEVATION,
            GeoField.ROUTES, GeoField.WAYPOINTS, GeoField.WAYPOINT_DESCRIPTIONS,
        ),
        GeoFormat.KMZ to setOf(
            GeoField.NAMES, GeoField.TRACKS, GeoField.SEGMENTS, GeoField.TIMES, GeoField.ELEVATION,
            GeoField.ROUTES, GeoField.WAYPOINTS, GeoField.WAYPOINT_DESCRIPTIONS,
        ),
        GeoFormat.GEOJSON to setOf(
            GeoField.NAMES, GeoField.TRACKS, GeoField.SEGMENTS, GeoField.TIMES, GeoField.ELEVATION,
            GeoField.ROUTES, GeoField.WAYPOINTS, GeoField.WAYPOINT_DESCRIPTIONS, GeoField.WAYPOINT_SYMBOLS,
        ),
        // Activities only (recordings). Reading a TCX course also brings its name and course points.
        GeoFormat.TCX to setOf(GeoField.TRACKS, GeoField.SEGMENTS, GeoField.TIMES, GeoField.ELEVATION, GeoField.HEART_RATE, GeoField.CADENCE),
        GeoFormat.FIT to setOf(GeoField.TRACKS, GeoField.SEGMENTS, GeoField.TIMES, GeoField.ELEVATION, GeoField.HEART_RATE, GeoField.CADENCE),
    )

    fun keeps(format: GeoFormat, field: GeoField): Boolean = field in fields.getValue(format)
}

/** One hike's statistics, as a row of the CSV export. */
data class HikeStats(
    val name: String,
    val start: Instant,
    val distanceMeters: Double,
    val movingSeconds: Long,
    val elapsedSeconds: Long,
    val ascentMeters: Double,
    val descentMeters: Double,
)

/** Hike statistics as CSV (RFC 4180), in metric and imperial, for spreadsheets. */
object HikeStatsCsv {
    private val HEADER = listOf(
        "name", "date", "start_time", "distance_km", "distance_mi", "moving_time", "elapsed_time",
        "ascent_m", "ascent_ft", "descent_m", "descent_ft", "avg_moving_speed_kmh", "avg_moving_speed_mph",
    )

    fun write(rows: List<HikeStats>, output: OutputStream, zone: ZoneId = ZoneId.systemDefault()) {
        val w = output.bufferedWriter(Charsets.UTF_8)
        w.write(HEADER.joinToString(","))
        w.write("\r\n")
        val date = DateTimeFormatter.ISO_LOCAL_DATE.withZone(zone)
        val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)
        for (r in rows) {
            val km = r.distanceMeters / 1000
            val hours = r.movingSeconds / 3600.0
            w.write(
                listOf(
                    quote(r.name), date.format(r.start), time.format(r.start),
                    fmt(km, 2), fmt(km / 1.609344, 2), clock(r.movingSeconds), clock(r.elapsedSeconds),
                    fmt(r.ascentMeters, 0), fmt(r.ascentMeters * 3.28084, 0), fmt(r.descentMeters, 0), fmt(r.descentMeters * 3.28084, 0),
                    if (hours > 0) fmt(km / hours, 2) else "", if (hours > 0) fmt(km / 1.609344 / hours, 2) else "",
                ).joinToString(","),
            )
            w.write("\r\n")
        }
        w.flush()
    }

    private fun quote(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    private fun fmt(v: Double, decimals: Int) = String.format(Locale.ROOT, "%.${decimals}f", v)
    private fun clock(seconds: Long) = String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
}
