/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.distanceMeters
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant

/**
 * What a GPS file holds, whatever its format: recorded tracks (with times, in segments), planned
 * routes (lines without times) and waypoints. Readers fill what their format has; writers keep what
 * theirs can (see [FormatMatrix]).
 */
data class GeoFile(
    val name: String? = null,
    val tracks: List<Track> = emptyList(),
    val routes: List<PlannedLine> = emptyList(),
    val waypoints: List<FileWaypoint> = emptyList(),
    /**
     * The tracks are the days of one multi-day route, written by Ridgeline GPS (Session 17A): other apps see
     * a track per day, and our import puts them back together as one route with its days.
     */
    val staged: Boolean = false,
) {
    val isEmpty: Boolean get() = tracks.none { t -> t.segments.any { it.size >= 2 } } && routes.none { it.points.size >= 2 } && waypoints.isEmpty()
}

/** A recorded track: segments of points, usually with times (a pause or signal loss starts a new segment). */
data class Track(val name: String? = null, val segments: List<List<TrackPoint>>) {
    val points: List<TrackPoint> get() = segments.flatten()
    val lengthMeters: Double get() = segments.sumOf { seg -> seg.zipWithNext { a, b -> distanceMeters(a.point, b.point) }.sum() }
    val startTime: Instant? get() = points.firstNotNullOfOrNull { it.time }
    val hasTimes: Boolean get() = points.count { it.time != null } >= 2
}

data class TrackPoint(
    val point: GeoPoint,
    val time: Instant? = null,
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val temperatureC: Double? = null,
    val humidityPercent: Double? = null,
    val pressureHpa: Double? = null,
)

/** A planned line with no times: a GPX route, a KML or GeoJSON line. */
data class PlannedLine(val name: String? = null, val points: List<GeoPoint>, val description: String? = null) {
    val lengthMeters: Double get() = points.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
}

data class FileWaypoint(
    val name: String?,
    val point: GeoPoint,
    val description: String? = null,
    val time: Instant? = null,
    /** GPX's `sym` (e.g. "Campground"), kept so it survives a round trip. */
    val symbol: String? = null,
    /** GPX's `link` (Session 23G: a hike photo's file, beside the GPX in the zip); written, not read. */
    val link: String? = null,
)

/** A file that can't be read: not the format it claims, damaged, or with nothing in it. */
class GeoFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class GeoFormat(val extension: String, val mimeType: String, val canRead: Boolean, val canWrite: Boolean) {
    GPX("gpx", "application/gpx+xml", canRead = true, canWrite = true),
    KML("kml", "application/vnd.google-earth.kml+xml", canRead = true, canWrite = true),
    KMZ("kmz", "application/vnd.google-earth.kmz", canRead = true, canWrite = true),
    GEOJSON("geojson", "application/geo+json", canRead = true, canWrite = true),
    FIT("fit", "application/vnd.ant.fit", canRead = true, canWrite = true),
    TCX("tcx", "application/vnd.garmin.tcx+xml", canRead = true, canWrite = true),
    ;

    companion object {
        /** The formats anything can be exported in. */
        val EXPORTABLE = entries.filter { it.canWrite }

        /** Activity formats (Session 19A): only for recordings, which have times. */
        val ACTIVITY_ONLY = setOf(FIT, TCX)

        /** The formats a route or trail (no times) can be exported in. */
        val FOR_ROUTES = EXPORTABLE.filter { it !in ACTIVITY_ONLY }

        /**
         * The format of a file from its first bytes, falling back to its name (content first: shared
         * files often arrive as "file.txt" or with no name at all).
         */
        fun detect(head: ByteArray, fileName: String?): GeoFormat? {
            if (head.size >= 12 && head[8] == '.'.code.toByte() && head[9] == 'F'.code.toByte() && head[10] == 'I'.code.toByte() && head[11] == 'T'.code.toByte()) return FIT
            if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return KMZ
            val text = String(head, Charsets.UTF_8).trimStart('﻿', ' ', '\n', '\r', '\t')
            return when {
                "<gpx" in text -> GPX
                "<kml" in text -> KML
                "<TrainingCenterDatabase" in text -> TCX
                text.startsWith("{") && ("\"Feature" in text || "\"type\"" in text) -> GEOJSON
                else -> fileName?.substringAfterLast('.', "")?.lowercase()?.let { ext ->
                    entries.firstOrNull { it.extension == ext } ?: if (ext == "json") GEOJSON else null
                }
            }
        }
    }
}

/** Reads and writes [GeoFile]s in every supported format. */
object GeoFiles {
    fun read(input: InputStream, format: GeoFormat): GeoFile {
        val file = try {
            when (format) {
                GeoFormat.GPX -> GpxFormat.read(input)
                GeoFormat.KML -> KmlFormat.read(input)
                GeoFormat.KMZ -> KmlFormat.readKmz(input)
                GeoFormat.GEOJSON -> GeoJsonFormat.read(input)
                GeoFormat.FIT -> FitFormat.read(input)
                GeoFormat.TCX -> TcxFormat.read(input)
            }
        } catch (e: GeoFormatException) {
            throw e
        } catch (e: Exception) {
            throw GeoFormatException("Couldn't read this ${format.name} file: ${e.message}", e)
        }
        if (file.isEmpty) throw GeoFormatException("The file has no tracks, routes or waypoints")
        return file
    }

    fun write(file: GeoFile, format: GeoFormat, output: OutputStream) {
        when (format) {
            GeoFormat.GPX -> GpxFormat.write(file, output)
            GeoFormat.KML -> KmlFormat.write(file, output)
            GeoFormat.KMZ -> KmlFormat.writeKmz(file, output)
            GeoFormat.GEOJSON -> GeoJsonFormat.write(file, output)
            GeoFormat.FIT -> FitFormat.write(file, output)
            GeoFormat.TCX -> TcxFormat.write(file, output)
        }
    }
}

/** A coordinate pair checked for range; files from other apps occasionally carry junk. */
internal fun geoPoint(lat: Double, lon: Double, elevation: Double? = null): GeoPoint {
    if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
        throw GeoFormatException("Coordinates out of range: $lat, $lon")
    }
    return GeoPoint(lat, lon, elevation?.takeIf { it.isFinite() })
}
