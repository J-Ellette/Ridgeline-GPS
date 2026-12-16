/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.trails.LongDistanceFileReader
import com.jamesellette.trailmaster.core.data.trails.TrailFileException
import com.jamesellette.trailmaster.core.data.trails.TrailFileReader
import com.jamesellette.trailmaster.core.model.LongDistanceFile
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import com.jamesellette.trailmaster.core.model.isLongDistance
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LongDistanceFileReaderTest {
    private val file = TrailRegionFile(
        LongDistanceFile.CODE, LongDistanceFile.NAME, "2026-12-02", "trails/2026-12-02/long-distance.ndjson.gz", 0, "", 1, LongDistanceFile.BOUNDS,
    )
    private val header = """{"format":"ridgeline-long-distance","format_version":1,"version":"2026-12-02","count":1}"""

    // As tools/mapbuild/longdistance.py writes it, cut down to two short sections.
    private val route =
        """{"id":"jmt","name":"John Muir Trail","official_name":null,"length_m":2000.0,"ascent_m":120.0,"descent_m":20.0,""" +
            """"start":[37.7317,-119.5585],"bounds":[37.7,-119.6,37.8,-119.5],"profile_spacing_m":100.0,"agency_match":null,"sources":["osm"],""" +
            """"sections":[""" +
            """{"trail_id":"r1244828","name":"North","length_m":1000.0,"ascent_m":100.0,"descent_m":0.0,"gap_before_m":0.0,"geometry":"__lhkA~buggE_ibE_ibE","profile":[1200,1250,1300]},""" +
            """{"trail_id":"r1244828","name":"South","length_m":1000.0,"ascent_m":20.0,"descent_m":20.0,"gap_before_m":12.5,"geometry":"__lhkA~buggE_ibE_ibE","profile":[1300,1320,1300]}""" +
            """]}"""

    private fun gz(vararg lines: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).bufferedWriter().use { w -> lines.forEach { w.write(it); w.write("\n") } }
        return bytes.toByteArray()
    }

    private fun read(vararg lines: String) = LongDistanceFileReader.read(ByteArrayInputStream(gz(*lines)), file)

    @Test
    fun readsRoutesAndSectionsInOrder() {
        val contents = read(header, route)
        assertEquals("John Muir Trail", contents.routes.single().name)
        assertEquals(listOf(0, 1), contents.sections.map { it.idx })
        assertEquals(12.5, contents.sections[1].gapBeforeMeters, 1e-9)
        assertEquals("1300,1320,1300", contents.sections[1].profile)
    }

    @Test
    fun keepsTheRoutesWikipediaSummaryWithItsExtras() {
        // Session D06: {"title", "summary"} rides with the miles, alternates and towns.
        val withWiki = route.replace(""""sections":[""", """"wikipedia":{"title":"John Muir Trail","summary":"The John Muir Trail is a long-distance trail."},"sections":[""")
        // (LongDistanceExtras reads it with org.json, which is a stub in these JVM tests; check the stored JSON.)
        val extras = kotlinx.serialization.json.Json.parseToJsonElement(read(header, withWiki).routes.single().extras!!) as kotlinx.serialization.json.JsonObject
        val wiki = extras["wikipedia"] as kotlinx.serialization.json.JsonObject
        assertEquals("\"John Muir Trail\"", wiki["title"].toString())
        assertEquals(null, read(header, route).routes.single().extras)
    }

    @Test
    fun rejectsBadFiles() {
        assertThrows(TrailFileException::class.java) { read(header) }
        assertThrows(TrailFileException::class.java) { read(header.replace("\"format_version\":1", "\"format_version\":2"), route) }
        assertThrows(TrailFileException::class.java) { read(header.replace("2026-12-02", "2026-11-01"), route) }
        assertThrows(TrailFileException::class.java) { read(header, route.replace("\"profile\":[1200,1250,1300]", "\"profile\":[]")) }
        assertThrows(TrailFileException::class.java) { read(header.replace("\"count\":1", "\"count\":2"), route, route) }
    }

    @Test
    fun manifestListsTheRoutesFileWithTheStates() {
        val manifest = TrailFileReader.manifest(
            """{"format":"ridgeline-trails","format_version":1,"version":"2026-12-02","regions":[],""" +
                """"long_distance":{"version":"2026-12-02","path":"trails/2026-12-02/long-distance.ndjson.gz","bytes":1234,"sha256":"ab","count":5}}""",
        )
        val entry = manifest.regions.single()
        assertTrue(entry.isLongDistance)
        assertEquals(5, entry.trailCount)
        assertEquals("trails/2026-12-02/long-distance.ndjson.gz", entry.path)
    }
}
