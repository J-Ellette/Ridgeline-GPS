/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.trails

import com.jamesellette.trailmaster.core.database.encodeProfile
import com.jamesellette.trailmaster.core.database.entity.LongDistanceRouteEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceSectionEntity
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Every route in the long-distance routes file, checked and ready to install. */
data class LongDistanceContents(val routes: List<LongDistanceRouteEntity>, val sections: List<LongDistanceSectionEntity>)

/**
 * Reads the long-distance routes file (tools/mapbuild/longdistance.py): gzipped JSON lines, a header
 * and then one route per line, each with its sections in order. Everything is checked before
 * anything is installed.
 */
object LongDistanceFileReader {
    const val FORMAT_VERSION = 1

    /** The routes' trail miles, alternates and towns (Session 17C): fields older apps ignore. */
    private val EXTRAS = setOf("miles", "alternates", "towns", "wikipedia")
    private const val FORMAT = "ridgeline-long-distance"

    fun read(gzipped: InputStream, expected: TrailRegionFile): LongDistanceContents {
        val lines = GZIPInputStream(gzipped).bufferedReader(Charsets.UTF_8).lineSequence().iterator()
        if (!lines.hasNext()) throw TrailFileException("Empty routes file")
        val header = parse(lines.next())
        if ((header["format"] as? JsonPrimitive)?.content != FORMAT) throw TrailFileException("Not a Ridgeline routes file")
        val version = header.int("format_version")
        if (version > FORMAT_VERSION) throw TrailFileException("This routes file needs a newer version of the app")
        if (header.string("version") != expected.version) throw TrailFileException("Wrong version of the routes file")
        val count = header.int("count")
        val routes = ArrayList<LongDistanceRouteEntity>()
        val sections = ArrayList<LongDistanceSectionEntity>()
        val ids = HashSet<String>()
        for (line in lines) {
            if (line.isBlank()) continue
            val o = parse(line)
            val id = o.string("id").ifBlank { throw TrailFileException("A route has no ID") }
            if (!ids.add(id)) throw TrailFileException("Route $id appears twice")
            val bounds = o.numbers("bounds", id)
            if (bounds.size != 4) throw TrailFileException("$id: bad bounds")
            routes += LongDistanceRouteEntity(
                id = id,
                name = o.string("name").ifBlank { throw TrailFileException("$id: no name") },
                officialName = (o["official_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                lengthMeters = o.nonNegative("length_m", id),
                ascentMeters = o.nonNegative("ascent_m", id),
                descentMeters = o.nonNegative("descent_m", id),
                south = bounds[0], west = bounds[1], north = bounds[2], east = bounds[3],
                profileSpacingMeters = o.nonNegative("profile_spacing_m", id).takeIf { it > 0 } ?: throw TrailFileException("$id: bad spacing"),
                agencyMatch = (o["agency_match"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull,
                // Session 17C: kept as JSON for the app to read; older files simply haven't got them.
                extras = JsonObject(o.filterKeys { it in EXTRAS }).takeIf { it.isNotEmpty() }?.toString(),
            )
            val list = o["sections"] as? JsonArray ?: throw TrailFileException("$id: no sections")
            if (list.isEmpty()) throw TrailFileException("$id: no sections")
            list.forEachIndexed { i, element ->
                val s = element as? JsonObject ?: throw TrailFileException("$id: bad section $i")
                val where = "$id section $i"
                val geometry = s.string("geometry")
                val line = try {
                    PolylineCodec.decode(geometry)
                } catch (e: IllegalArgumentException) {
                    throw TrailFileException("$where: bad geometry")
                }
                if (line.size < 2) throw TrailFileException("$where: no line")
                val profile = s.numbers("profile", where)
                if (profile.isEmpty()) throw TrailFileException("$where: no profile")
                sections += LongDistanceSectionEntity(
                    routeId = id,
                    idx = i,
                    trailId = s.string("trail_id"),
                    name = s.string("name"),
                    lengthMeters = s.nonNegative("length_m", where),
                    ascentMeters = s.nonNegative("ascent_m", where),
                    descentMeters = s.nonNegative("descent_m", where),
                    gapBeforeMeters = s.nonNegative("gap_before_m", where),
                    geometryPolyline = geometry,
                    profile = encodeProfile(profile),
                )
            }
        }
        if (routes.size != count) throw TrailFileException("Expected $count routes, found ${routes.size}")
        return LongDistanceContents(routes, sections)
    }

    private fun parse(text: String): JsonObject = try {
        Json.parseToJsonElement(text).jsonObject
    } catch (e: IllegalArgumentException) {
        throw TrailFileException("Not valid JSON")
    }

    private fun JsonObject.string(key: String): String =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw TrailFileException("$key isn't text")

    private fun JsonObject.int(key: String): Int =
        (get(key) as? JsonPrimitive)?.intOrNull ?: throw TrailFileException("$key isn't a whole number")

    private fun JsonObject.nonNegative(key: String, where: String): Double =
        (get(key) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 } ?: throw TrailFileException("$where: bad $key")

    private fun JsonObject.numbers(key: String, where: String): List<Double> =
        (get(key) as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { d -> d.isFinite() } ?: throw TrailFileException("$where: bad $key") }
            ?: throw TrailFileException("$where: no $key")
}
