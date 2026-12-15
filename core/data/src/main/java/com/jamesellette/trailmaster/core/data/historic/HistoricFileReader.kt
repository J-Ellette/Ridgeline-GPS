/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.historic

import com.jamesellette.trailmaster.core.model.Confidence
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.HistoricSection
import com.jamesellette.trailmaster.core.model.HistoricSegment
import com.jamesellette.trailmaster.core.model.HowTheyDidIt
import com.jamesellette.trailmaster.core.model.StoryStop
import com.jamesellette.trailmaster.core.model.ThenLine
import com.jamesellette.trailmaster.core.model.WalkPoint
import com.jamesellette.trailmaster.core.model.WalkToday
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Reads the journeys file that `tools/historic/build.py` writes (Session 23C), and the manifest for the
 * copy on our map host (Session W6).
 */
object HistoricFileReader {
    /** 2 since the Pro collection (Version 2): journeys carry a `pro` flag; a format 1 file has none. */
    const val VERSION = 2
    private const val MANIFEST_FORMAT = "ridgeline-journeys"

    /** No file comes near this; more is refused before it fills the phone. */
    private const val MAX_FILE_BYTES = 20L * 1024 * 1024
    private const val MAX_TEXT_BYTES = 100L * 1024 * 1024

    /** The journeys in [text]; unknown categories are skipped, so a newer file still reads. */
    fun read(text: String): List<HistoricJourney> = collection(text).journeys

    fun collection(text: String): JourneyCollection {
        val root = Json.parseToJsonElement(text).jsonObject
        val version = root["version"]?.jsonPrimitive?.int ?: 0
        if (version > VERSION) throw IOException("Historic journeys file version $version is newer than this app reads ($VERSION)")
        return JourneyCollection(
            revision = root["revision"]?.jsonPrimitive?.int ?: 0,
            journeys = root["journeys"]?.jsonArray.orEmpty().map { journey(it.jsonObject) },
        )
    }

    fun manifest(text: String): JourneyManifest {
        val root = Json.parseToJsonElement(text).jsonObject
        if (root.str("format") != MANIFEST_FORMAT || root.getValue("format_version").jsonPrimitive.int != VERSION) {
            throw IOException("Not a journeys manifest this app reads")
        }
        val manifest = JourneyManifest(
            revision = root.getValue("revision").jsonPrimitive.int,
            path = root.str("path"),
            bytes = root.getValue("bytes").jsonPrimitive.long,
            sha256 = root.str("sha256"),
        )
        if (!manifest.path.startsWith("journeys/") || manifest.bytes !in 1..MAX_FILE_BYTES) throw IOException("Bad journeys manifest")
        return manifest
    }

    /** A downloaded file's journeys, once it's the one [expected] describes and all of it reads. */
    fun fetched(file: ByteArray, expected: JourneyManifest): JourneyCollection {
        if (file.size.toLong() != expected.bytes) throw IOException("Download incomplete (${file.size} of ${expected.bytes} bytes)")
        val sha256 = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }
        if (!sha256.equals(expected.sha256, ignoreCase = true)) throw IOException("Download corrupted (checksum mismatch)")
        val read = collection(unzip(file))
        if (read.revision != expected.revision || read.journeys.isEmpty()) throw IOException("Not the journeys the manifest lists")
        return read
    }

    fun unzip(file: ByteArray): String =
        GZIPInputStream(ByteArrayInputStream(file)).use { readAtMost(it, MAX_TEXT_BYTES).toString(Charsets.UTF_8) }

    /** All of [input], refusing more than [limit] bytes. */
    fun readAtMost(input: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > limit) throw IOException("More than $limit bytes")
            out.write(buffer, 0, n)
        }
    }

    private fun journey(o: JsonObject): HistoricJourney = HistoricJourney(
        id = o.str("id"),
        title = o.str("title"),
        author = o.str("author"),
        book = o.str("book"),
        published = o.getValue("published").jsonPrimitive.int,
        edition = o.str("edition"),
        publicDomain = o.str("publicDomain"),
        url = o.str("url"),
        travelled = o.str("travelled"),
        year = o.getValue("year").jsonPrimitive.int,
        method = o.str("method"),
        categories = o["categories"]?.jsonArray.orEmpty().mapNotNull { c ->
            HistoricCategory.entries.firstOrNull { it.name == c.jsonPrimitive.content }
        },
        summary = o.str("summary"),
        context = o.str("context"),
        lengthMeters = o.getValue("lengthMeters").jsonPrimitive.double,
        stops = o["stops"]?.jsonArray.orEmpty().map { s ->
            val stop = s.jsonObject
            StoryStop(
                id = stop.str("id"),
                name = stop.str("name"),
                date = stop.str("date"),
                point = stop["at"]?.jsonArray?.let(::point),
                placed = stop.str("placed"),
                chapter = stop.str("chapter"),
                passage = stop.str("passage"),
            )
        },
        segments = o["segments"]?.jsonArray.orEmpty().map { s ->
            val seg = s.jsonObject
            HistoricSegment(
                fromStop = seg.str("from"),
                toStop = seg.str("to"),
                confidence = Confidence.of(seg.str("tier")),
                why = seg.str("why"),
                line = seg.getValue("line").jsonArray.map { point(it.jsonArray) },
            )
        },
        sections = o["sections"]?.jsonArray.orEmpty().map { s ->
            val sec = s.jsonObject
            HistoricSection(sec.str("name"), sec.str("from"), sec.str("to"))
        },
        walkToday = walk(o.getValue("walkToday").jsonObject),
        pro = o["pro"]?.jsonPrimitive?.booleanOrNull ?: false,
        // Added in Session H07 within format 2: older apps skip the key.
        thenLines = o["thenLines"]?.jsonArray.orEmpty().map { t ->
            val then = t.jsonObject
            ThenLine(
                name = then.str("name"),
                note = then.str("note"),
                lines = then["lines"]?.jsonArray.orEmpty().map { l -> l.jsonArray.map { point(it.jsonArray) } }.filter { it.size >= 2 },
            )
        }.filter { it.lines.isNotEmpty() },
        // Added in Session H13 within format 2: older apps skip the key.
        how = o["how"]?.jsonArray.orEmpty().map { h ->
            val how = h.jsonObject
            HowTheyDidIt(
                about = how.str("about"),
                author = how.str("author"),
                book = how.str("book"),
                published = how["published"]?.jsonPrimitive?.intOrNull ?: 0,
                url = how.str("url"),
                chapter = how.str("chapter"),
                passage = how.str("passage"),
            )
        }.filter { it.passage.isNotBlank() },
    )

    private fun walk(o: JsonObject) = WalkToday(
        o.str("name"),
        o.str("note"),
        o.str("differs"),
        o["points"]?.jsonArray.orEmpty().map { p ->
            val wp = p.jsonObject
            WalkPoint(wp.str("name"), point(wp.getValue("at").jsonArray), wp["stop"]?.jsonPrimitive?.contentOrNull)
        },
    )

    private fun point(a: JsonArray) = GeoPoint(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double)

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
