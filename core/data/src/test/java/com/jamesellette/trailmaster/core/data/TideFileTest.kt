/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.hazards.TideFile
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TideSections
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tide file tools/mapbuild/tides.py makes, and the hand-picked sections shipped with the app (Session D01). */
class TideFileTest {
    private fun gz(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private val file = """
        {"format":"ridgeline-tides","format_version":1,"date":"2026-12-15","source":"NOAA CO-OPS",
         "constituents":["M2","K1"],
         "stations":[{"id":"9418024","name":"Shelter Cove","state":"CA","lat":40.025,"lon":-124.058,"zone":"America/Los_Angeles","z0":1.007,"a":[600,365],"p":[2009,2256]}],
         "subordinate":[{"id":"1","name":"SOMEWHERE COVE","state":"CA","lat":40.1,"lon":-124.1,"zone":"America/Los_Angeles","ref":"9418024","th":5,"tl":-3,"hh":0.9,"hl":0.95,"adj":"R"},
                        {"id":"2","name":"Broken","state":"CA","lat":40.1,"lon":-124.1,"zone":"America/Los_Angeles","ref":"9418024"}]}
    """.trimIndent()

    @Test
    fun readsStationsAndOffsets() {
        val stations = TideFile.read(gz(file))
        assertEquals(LocalDate.of(2026, 12, 15), stations.date)
        val ref = stations.byId("9418024")!!
        assertEquals(0.6, ref.harmonics!!.amplitudes[0], 1e-9)
        assertEquals(225.6, ref.harmonics!!.phases[1], 1e-9)
        val sub = stations.byId("1")!!
        assertEquals(5, sub.offsets!!.highMinutes)
        assertTrue(sub.offsets!!.ratio)
        assertEquals("Somewhere Cove, CA", sub.label)
        // A broken subordinate entry is skipped, not fatal.
        assertNull(stations.byId("2"))
        assertEquals("9418024", stations.near(GeoPoint(40.03, -124.06), 5_000.0).single().first.id)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesALaterVersion() {
        TideFile.read(gz(file.replace("\"format_version\":1", "\"format_version\":2")))
    }

    @Test
    fun shippedSectionsReadAndSitOnTheCoast() {
        val sections = TideFile.sections(File("src/main/assets/tides/sections.json").readText())
        assertEquals(13, sections.size)
        assertEquals(sections.size, sections.map { it.id }.toSet().size)
        sections.forEach { s ->
            assertTrue(s.id, s.line.size >= 2)
            assertTrue(s.id, s.belowFeet in 1.0..7.0)
            assertTrue(s.id, s.url.startsWith("https://"))
            // The Lost Coast on Shelter Cove, the Olympic coast on La Push, as their land managers say.
            assertEquals(s.id, if (s.id.startsWith("lost-coast")) "9418024" else "9442396", s.stationId)
        }
        val zone2 = sections.single { it.id == "lost-coast-zone-2" }
        assertEquals(2.5, zone2.belowFeet, 0.0)
        // "About 4-5 miles" in the BLM's guide; the line placed between its landmarks is close to that.
        assertTrue(zone2.lengthMeters / 1609.344 in 3.0..5.5)
        assertNotNull(zone2.crossing)
        // A line along the first zone passes through it.
        assertEquals(listOf("lost-coast-zone-2"), TideSections.on(sections, zone2.line).map { it.section.id })
    }
}
