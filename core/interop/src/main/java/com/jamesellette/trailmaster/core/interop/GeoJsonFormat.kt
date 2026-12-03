/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.interop.GpxFormat.num
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * GeoJSON (RFC 7946): Points are waypoints; LineStrings and MultiLineStrings are planned lines, or
 * recorded tracks when they carry times in `coordTimes` (the convention of togeojson, Gaia GPS and
 * CalTopo; per segment for a MultiLineString). Elevation is the third coordinate. We write the same,
 * with a `type` property ("track", "route" or "waypoint") so a round trip keeps tracks apart from routes.
 */
internal object GeoJsonFormat {
    fun read(input: InputStream): GeoFile {
        val root = Json.parseToJsonElement(input.bufferedReader(Charsets.UTF_8).readText()) as? JsonObject
            ?: throw GeoFormatException("Not a GeoJSON object")
        val tracks = mutableListOf<Track>()
        val lines = mutableListOf<PlannedLine>()
        val points = mutableListOf<FileWaypoint>()
        val features: List<JsonObject> = when (root.string("type")) {
            "FeatureCollection" -> (root["features"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            "Feature" -> listOf(root)
            else -> listOf(JsonObject(mapOf("type" to JsonPrimitive("Feature"), "geometry" to root)))
        }
        for (f in features) {
            val props = f["properties"] as? JsonObject ?: JsonObject(emptyMap())
            val name = props.string("name") ?: props.string("title")
            val description = props.string("description") ?: props.string("desc")
            val kind = props.string("type")
            val geometry = f["geometry"] as? JsonObject ?: continue
            val times = props["coordTimes"] ?: (props["coordinateProperties"] as? JsonObject)?.get("times")
            when (geometry.string("type")) {
                "Point" -> points += FileWaypoint(name, point(geometry["coordinates"]), description, props.string("time")?.let(Xml::parseTime), props.string("sym"))
                "MultiPoint" -> (geometry["coordinates"] as? JsonArray)?.forEach { points += FileWaypoint(name, point(it), description) }
                "LineString" -> add(name, description, kind, listOf(line(geometry["coordinates"])), (times as? JsonArray)?.let { listOf(it) }, tracks, lines)
                "MultiLineString" -> {
                    val parts = (geometry["coordinates"] as? JsonArray)?.map { line(it) }.orEmpty()
                    val partTimes = (times as? JsonArray)?.let { t -> if (t.firstOrNull() is JsonArray) t.map { it as JsonArray } else null }
                    add(name, description, kind, parts, partTimes, tracks, lines)
                }
                else -> Unit // Polygons and others aren't routes.
            }
        }
        return GeoFile(root.string("name"), tracks, lines, points)
    }

    private fun add(
        name: String?,
        description: String?,
        kind: String?,
        parts: List<List<GeoPoint>>,
        times: List<JsonArray>?,
        tracks: MutableList<Track>,
        lines: MutableList<PlannedLine>,
    ) {
        val withTimes = times != null && times.size == parts.size && times.zip(parts).all { (t, p) -> t.size == p.size }
        if (withTimes || kind == "track") {
            tracks += Track(name, parts.mapIndexed { i, part ->
                part.mapIndexed { j, p -> TrackPoint(p, times?.getOrNull(i)?.getOrNull(j)?.let(::time)) }
            })
        } else if (parts.size == 1) {
            lines += PlannedLine(name, parts[0], description)
        } else {
            parts.forEachIndexed { i, part -> lines += PlannedLine(name?.let { "$it (${i + 1})" }, part, description) }
        }
    }

    /** A time as an ISO string or as milliseconds since 1970 (both occur). */
    private fun time(e: JsonElement): Instant? = (e as? JsonPrimitive)?.let { p ->
        if (p.isString) Xml.parseTime(p.content) else p.doubleOrNull?.let { Instant.ofEpochMilli(it.toLong()) }
    }

    private fun point(e: JsonElement?): GeoPoint {
        val v = (e as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull } ?: throw GeoFormatException("Bad coordinates")
        val lon = v.getOrNull(0) ?: throw GeoFormatException("Bad coordinates")
        val lat = v.getOrNull(1) ?: throw GeoFormatException("Bad coordinates")
        return geoPoint(lat, lon, v.getOrNull(2))
    }

    private fun line(e: JsonElement?): List<GeoPoint> = (e as? JsonArray)?.map { point(it) } ?: throw GeoFormatException("Bad line")

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull?.ifBlank { null }

    fun write(file: GeoFile, output: OutputStream) {
        val w = output.bufferedWriter(Charsets.UTF_8)
        val features = buildList {
            file.waypoints.forEach { p ->
                add(feature(props("waypoint", p.name, p.description, extra = listOfNotNull(p.time?.let { "time" to str(Xml.time(it)) }, p.symbol?.let { "sym" to str(it) })),
                    """{"type":"Point","coordinates":${coord(p.point)}}"""))
            }
            file.routes.forEach { r ->
                add(feature(props("route", r.name, r.description), """{"type":"LineString","coordinates":[${r.points.joinToString(",") { coord(it) }}]}"""))
            }
            file.tracks.forEach { t ->
                val times = if (t.hasTimes) {
                    val perSegment = t.segments.map { seg -> seg.joinToString(",", "[", "]") { p -> p.time?.let { str(Xml.time(it)) } ?: "null" } }
                    listOf("coordTimes" to if (t.segments.size == 1) perSegment[0] else perSegment.joinToString(",", "[", "]"))
                } else {
                    emptyList()
                }
                val geometry = if (t.segments.size == 1) {
                    """{"type":"LineString","coordinates":[${t.segments[0].joinToString(",") { coord(it.point) }}]}"""
                } else {
                    """{"type":"MultiLineString","coordinates":[${t.segments.joinToString(",") { seg -> seg.joinToString(",", "[", "]") { coord(it.point) } }}]}"""
                }
                add(feature(props("track", t.name, null, extra = times), geometry))
            }
        }
        w.write("""{"type":"FeatureCollection",""")
        file.name?.let { w.write(""""name":${str(it)},""") }
        w.write(""""features":[""")
        w.write(features.joinToString(",\n"))
        w.write("]}\n")
        w.flush()
    }

    private fun feature(props: String, geometry: String) = """{"type":"Feature","properties":$props,"geometry":$geometry}"""

    private fun props(kind: String, name: String?, description: String?, extra: List<Pair<String, String>> = emptyList()): String {
        val all = listOf("type" to str(kind)) + listOfNotNull(name?.let { "name" to str(it) }, description?.let { "description" to str(it) }) + extra
        return all.joinToString(",", "{", "}") { (k, v) -> "${str(k)}:$v" }
    }

    private fun coord(p: GeoPoint) = "[${num(p.longitude)},${num(p.latitude)}" + (p.elevationMeters?.let { "," + num(it, 1) } ?: "") + "]"

    private fun str(s: String) = JsonPrimitive(s).toString()
}
