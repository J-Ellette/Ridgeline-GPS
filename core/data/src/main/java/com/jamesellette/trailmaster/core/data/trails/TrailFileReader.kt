/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.trails

import com.jamesellette.trailmaster.core.database.encodeDetails
import com.jamesellette.trailmaster.core.database.encodeNames
import com.jamesellette.trailmaster.core.database.entity.PoiEntity
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.TrailAliasEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.TrailSpeciesEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.LongDistanceFile
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.SpeciesGroup
import com.jamesellette.trailmaster.core.model.TrailManifest
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.VerificationStatus
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** A trail file or manifest that can't be used. Nothing is installed from it. */
class TrailFileException(message: String) : Exception(message)

/** Everything in one trail file, checked and ready to install. */
data class TrailFileContents(
    val trails: List<TrailEntity>,
    /** Species the trails list (older files have none). */
    val species: List<SpeciesEntity> = emptyList(),
    val trailSpecies: List<TrailSpeciesEntity> = emptyList(),
    /** Hiker POIs in the region (format 2 on; older files have none). */
    val pois: List<PoiEntity> = emptyList(),
    /** IDs of trails merged into others (copies and pieces; Session 14B), pointing at the merged trail. */
    val aliases: List<TrailAliasEntity> = emptyList(),
)

/**
 * Reads our trail files (tools/mapbuild/trails.py): a gzipped file of JSON lines, a header first, then
 * one trail per line. Everything is checked before anything is installed: size and SHA-256 against the
 * manifest, then the header, every trail, and the count.
 */
object TrailFileReader {
    /** The newest file format this app understands. */
    const val FORMAT_VERSION = 2
    private const val FORMAT = "ridgeline-trails"

    fun manifest(text: String): TrailManifest {
        val root = parse(text)
        checkFormat(root, "manifest")
        val regions = root.array("regions").map { element ->
            val r = element.jsonObject
            TrailRegionFile(
                code = r.string("code"),
                name = r.string("name"),
                version = r.string("version"),
                path = r.string("path"),
                bytes = r.long("bytes"),
                sha256 = r.string("sha256"),
                trailCount = r.int("count"),
                bounds = r.array("bounds").doubles(4).let { BoundingBox(it[0], it[1], it[2], it[3]) },
            )
        }
        // The long-distance routes file (longdistance.py) is listed alongside the states.
        val longDistance = (root["long_distance"] as? JsonObject)?.let { r ->
            TrailRegionFile(
                code = LongDistanceFile.CODE,
                name = LongDistanceFile.NAME,
                version = r.string("version"),
                path = r.string("path"),
                bytes = r.long("bytes"),
                sha256 = r.string("sha256"),
                trailCount = r.int("count"),
                bounds = LongDistanceFile.BOUNDS,
            )
        }
        return TrailManifest(version = root.string("version"), regions = regions + listOfNotNull(longDistance))
    }

    /** Checks a downloaded file's size and SHA-256 against the manifest. */
    fun verify(file: File, expected: TrailRegionFile) {
        if (file.length() != expected.bytes) {
            throw TrailFileException("Download incomplete (${file.length()} of ${expected.bytes} bytes)")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (!hex.equals(expected.sha256, ignoreCase = true)) throw TrailFileException("Download corrupted (checksum mismatch)")
    }

    /** Reads every trail (and the species reported near it) in a gzipped trail file for [expected]'s region. */
    fun read(gzipped: InputStream, expected: TrailRegionFile, installedAt: Instant): TrailFileContents {
        val lines = GZIPInputStream(gzipped).bufferedReader(Charsets.UTF_8).lineSequence().iterator()
        if (!lines.hasNext()) throw TrailFileException("Empty trail file")
        val header = parse(lines.next())
        checkFormat(header, "trail file")
        if (header.string("region") != expected.code) {
            throw TrailFileException("Wrong region: expected ${expected.code}, got ${header.string("region")}")
        }
        val count = header.int("count")
        val poiCount = (header["poi_count"] as? JsonPrimitive)?.intOrNull ?: 0
        val pois = ArrayList<PoiEntity>(poiCount)
        var poiLines = 0
        val species = species(header)
        val trailSpecies = ArrayList<TrailSpeciesEntity>()
        val trails = ArrayList<TrailEntity>(count)
        val aliases = ArrayList<TrailAliasEntity>()
        val ids = HashSet<String>(count * 2)
        var lineNumber = 1
        for (line in lines) {
            lineNumber++
            if (line.isBlank()) continue
            val o = parse(line)
            if (o.containsKey("poi")) {
                poiLines++
                try {
                    poi(o, expected.code, installedAt)?.let { pois += it }
                } catch (e: TrailFileException) {
                    throw TrailFileException("POI on line $lineNumber: ${e.message}")
                }
                continue
            }
            val trail = try {
                trail(o, installedAt, "transit" !in header).also { t ->
                    trailSpecies += trailSpecies(o, t.id, species)
                    (o["aliases"] as? JsonArray)?.forEach { a ->
                        (a as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { aliases += TrailAliasEntity(it, t.id) }
                    }
                }
            } catch (e: TrailFileException) {
                throw TrailFileException("Trail on line $lineNumber: ${e.message}")
            }
            if (!ids.add(trail.id)) throw TrailFileException("Trail ${trail.id} appears twice")
            trails += trail
        }
        if (trails.size != count) throw TrailFileException("Expected $count trails, found ${trails.size}")
        if (poiLines != poiCount) throw TrailFileException("Expected $poiCount POIs, found $poiLines")
        val listed = trailSpecies.mapTo(HashSet()) { it.scientificName }
        // An ID that's a trail in its own right in this file isn't an alias.
        val realAliases = aliases.filter { it.aliasId !in ids }.distinctBy { it.aliasId }
        return TrailFileContents(trails, species.filter { it.scientificName in listed }, trailSpecies, pois, realAliases)
    }

    /** The header's species list: [[scientific name, English name or null, group], ...]. */
    private fun species(header: JsonObject): List<SpeciesEntity> {
        val list = header["species"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return list.mapIndexed { i, element ->
            val entry = element as? JsonArray ?: throw TrailFileException("Species $i isn't a list")
            if (entry.size < 3) throw TrailFileException("Species $i is incomplete")
            val scientific = (entry[0] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                ?: throw TrailFileException("Species $i has no name")
            if (!seen.add(scientific)) throw TrailFileException("Species $scientific appears twice")
            val common = (entry[1] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            val group = (entry[2] as? JsonPrimitive)?.takeIf { it.isString }?.content
            SpeciesEntity(scientific, common, enumOr(group, SpeciesGroup.OTHER_ANIMAL).name)
        }
    }

    /** A trail's species: [[index into the header's list, observations, month bits], ...]. */
    private fun trailSpecies(o: JsonObject, id: String, species: List<SpeciesEntity>): List<TrailSpeciesEntity> {
        val list = o["species"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return list.map { element ->
            val v = (element as? JsonArray)?.takeIf { it.size >= 3 }?.map { (it as? JsonPrimitive)?.intOrNull }
                ?: throw TrailFileException("$id: bad species entry")
            val index = v[0]?.takeIf { it in species.indices } ?: throw TrailFileException("$id: unknown species")
            val observations = v[1]?.takeIf { it > 0 } ?: throw TrailFileException("$id: bad observation count")
            val months = v[2]?.takeIf { it in 0..0xFFF } ?: throw TrailFileException("$id: bad months")
            val name = species[index].scientificName
            if (!seen.add(name)) throw TrailFileException("$id: species listed twice")
            TrailSpeciesEntity(id, name, observations, months)
        }
    }

    /** A POI line: {"poi": id, "category", "name", "lat", "lon", "ele_m", "details": {tag: value}, "alt_names": [name]}. */
    private fun poi(o: JsonObject, region: String, installedAt: Instant): PoiEntity? {
        val id = o.string("poi").ifBlank { throw TrailFileException("no ID") }
        val lat = o.primitive("lat").doubleOrNull?.takeIf { it in -90.0..90.0 } ?: throw TrailFileException("$id: bad lat")
        val lon = o.primitive("lon").doubleOrNull?.takeIf { it in -180.0..180.0 } ?: throw TrailFileException("$id: bad lon")
        // A category from a newer pipeline is skipped, never guessed.
        val category = enumValues<PoiCategory>().firstOrNull { it.name == o.optString("category") } ?: return null
        val details = (o["details"] as? JsonObject)?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { k to it }
        }?.toMap().orEmpty()
        return PoiEntity(
            id = id,
            name = o.optString("name").orEmpty(),
            category = category,
            lat = lat,
            lon = lon,
            elevationMeters = (o["ele_m"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull,
            description = details["description"].orEmpty(),
            seasonalNotes = details["seasonal"],
            updatedAt = installedAt,
            regionCode = region,
            details = encodeDetails(details),
            // Other names (USGS GNIS variants, Session D02); absent from older files.
            altNames = encodeNames((o["alt_names"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { n -> n.isNotEmpty() } }),
        )
    }

    // The debug APK can exercise D07 against pre-transit downloads. Release has no such resource.
    private val previewStops by lazy {
        TrailFileReader::class.java.getResourceAsStream("/d07.tsv")?.bufferedReader()?.useLines { lines ->
            lines.associate { line ->
                val (key, meters, routes) = line.split('\t')
                key to (meters.toInt() to routes)
            }
        }.orEmpty()
    }

    private fun trail(o: JsonObject, installedAt: Instant, legacy: Boolean): TrailEntity {
        val id = o.string("id").also { if (it.isBlank()) throw TrailFileException("no ID") }
        val geometry = o.string("geometry")
        val parts = try {
            PolylineCodec.decodeParts(geometry)
        } catch (e: IllegalArgumentException) {
            throw TrailFileException("$id: bad geometry")
        }
        if (parts.isEmpty() || parts[0].size < 2) throw TrailFileException("$id: no line")
        val start = o.array("start").doubles(2)
        val bounds = o.array("bounds").doubles(4)
        val preview = if (legacy && previewStops.isNotEmpty()) previewStops["$id/${start[0]}/${start[1]}"] else null
        val stop = o["transit"] as? JsonObject
        val meters = (stop?.get("meters") as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..800 }
        val routes = stop?.optString("routes")?.trim()?.takeIf { meters != null && it.isNotEmpty() }
        return TrailEntity(
            transitRoutes = routes ?: preview?.second,
            transitMeters = if (routes != null) meters else preview?.first,
            id = id,
            name = o.string("name").ifBlank { throw TrailFileException("$id: no name") },
            description = o.optString("description").orEmpty(),
            lengthMeters = o.nonNegative("length_m", id),
            ascentMeters = o.nonNegative("ascent_m", id),
            descentMeters = o.nonNegative("descent_m", id),
            // Values a newer pipeline might add fall back to the safest meaning.
            shape = enumOr(o.optString("shape"), TrailShape.POINT_TO_POINT),
            difficulty = enumOr(o.optString("difficulty"), Difficulty.MODERATE),
            landManager = enumOr(o.optString("land_manager"), LandManager.UNKNOWN),
            verificationStatus = enumOr(o.optString("verification"), VerificationStatus.UNVERIFIED),
            startLat = start[0],
            startLon = start[1],
            south = bounds[0],
            west = bounds[1],
            north = bounds[2],
            east = bounds[3],
            geometryPolyline = geometry,
            isLongDistance = o.optBoolean("long_distance") ?: false,
            dogsAllowed = o.optBoolean("dogs"),
            permitRequired = o.optBoolean("permit"),
            updatedAt = o.optString("updated")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: installedAt,
            // Session D06: {"title", "summary"} from Wikipedia; absent from older files.
            wikiTitle = (o["wikipedia"] as? JsonObject)?.optString("title")?.takeIf { it.isNotBlank() },
            wikiSummary = (o["wikipedia"] as? JsonObject)?.optString("summary")?.takeIf { it.isNotBlank() },
        )
    }

    private fun checkFormat(o: JsonObject, what: String) {
        if (o.optString("format") != FORMAT) throw TrailFileException("Not a Ridgeline $what")
        val version = o.int("format_version")
        if (version > FORMAT_VERSION) throw TrailFileException("This $what needs a newer version of the app")
    }

    private fun parse(text: String): JsonObject = try {
        Json.parseToJsonElement(text).jsonObject
    } catch (e: IllegalArgumentException) {
        throw TrailFileException("Not valid JSON")
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback

    private fun JsonObject.field(key: String): JsonElement = get(key) ?: throw TrailFileException("missing $key")
    private fun JsonObject.primitive(key: String): JsonPrimitive =
        field(key) as? JsonPrimitive ?: throw TrailFileException("$key isn't a value")
    private fun JsonObject.string(key: String): String =
        primitive(key).takeIf { it.isString }?.content ?: throw TrailFileException("$key isn't text")
    private fun JsonObject.optString(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.optBoolean(key: String): Boolean? = (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
    private fun JsonObject.int(key: String): Int = primitive(key).intOrNull ?: throw TrailFileException("$key isn't a whole number")
    private fun JsonObject.long(key: String): Long = primitive(key).longOrNull ?: throw TrailFileException("$key isn't a whole number")
    private fun JsonObject.array(key: String): JsonArray = field(key) as? JsonArray ?: throw TrailFileException("$key isn't a list")
    private fun JsonObject.nonNegative(key: String, id: String): Double =
        primitive(key).doubleOrNull?.takeIf { it.isFinite() && it >= 0 } ?: throw TrailFileException("$id: bad $key")

    private fun JsonArray.doubles(size: Int): List<Double> {
        if (this.size != size) throw TrailFileException("expected $size numbers")
        return map { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { d -> d.isFinite() } ?: throw TrailFileException("bad number") }
    }
}
