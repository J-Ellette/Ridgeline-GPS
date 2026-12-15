/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.historic.HistoricFileReader
import com.jamesellette.trailmaster.core.model.Confidence
import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourneys
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricFileReaderTest {
    private val small = """
        {"version":1,"categories":["JOHN_MUIR"],"journeys":[{
          "id":"a","title":"A Walk","author":"A. Walker","book":"A Walk","published":1900,"edition":"1900",
          "publicDomain":"Before 1931.","url":"https://example.org","travelled":"June 1899","year":1899,"method":"foot",
          "categories":["JOHN_MUIR","NARNIA"],"summary":"S","context":"","lengthMeters":1112.0,
          "stops":[
            {"id":"town","name":"The town","date":"June 1","placed":"Town","chapter":"I","passage":"We set out","at":[40.0,-75.0]},
            {"id":"hill","name":"The hill","date":"June 1","placed":"Top","chapter":"I","passage":"and by noon","at":[40.01,-75.0]},
            {"id":"lost","name":"A camp","date":"June","placed":"Not placed","chapter":"I","passage":"Somewhere"}],
          "segments":[{"from":"town","to":"hill","tier":"reconstructed","why":"Up","line":[[40.0,-75.0],[40.01,-75.0]]}],
          "sections":[],
          "walkToday":{"name":"Up the hill","note":"A path.","differs":"","points":[{"name":"Start","at":[40.0,-75.0]},{"name":"Top","at":[40.01,-75.0],"stop":"hill"}]}
        }]}
    """.trimIndent()

    @Test
    fun readsAJourney() {
        val j = HistoricFileReader.read(small).single()
        // A category this app doesn't know is skipped, not an error.
        assertEquals(listOf(HistoricCategory.JOHN_MUIR), j.categories)
        assertEquals(3, j.stops.size)
        assertNull(j.stop("lost")!!.point)
        assertEquals(Confidence.RECONSTRUCTED, j.segments.single().confidence)
        assertEquals("hill", j.walkToday.points[1].stopId)
    }

    @Test
    fun refusesANewerFile() {
        assertThrows(IOException::class.java) { HistoricFileReader.read("""{"version":3,"journeys":[]}""") }
    }

    /** Format 2 (Version 2) marks the Pro collection; a format 1 file has no flag, and all of it is free. */
    @Test
    fun readsTheProFlag() {
        assertEquals(false, HistoricFileReader.read(small).single().pro)
        val pro = small.replace("\"version\":1", "\"version\":2").replace("\"sections\":[],", "\"sections\":[],\"pro\":true,")
        assertEquals(true, HistoricFileReader.read(pro).single().pro)
    }

    /** Then lines (Session H07): how places looked then; a line of one point is dropped, and so is a then line left empty. */
    @Test
    fun readsThenLines() {
        assertTrue(HistoricFileReader.read(small).single().thenLines.isEmpty())
        val then = small.replace(
            "\"sections\":[],",
            "\"sections\":[],\"thenLines\":[" +
                "{\"name\":\"The ice in 1879\",\"note\":\"From the USGS.\",\"lines\":[[[58.8,-136.6],[58.9,-136.5]],[[58.7,-136.4]]]}," +
                "{\"name\":\"Nothing\",\"note\":\"\",\"lines\":[[[58.0,-136.0]]]}],",
        )
        val line = HistoricFileReader.read(then).single().thenLines.single()
        assertEquals("The ice in 1879", line.name)
        assertEquals("From the USGS.", line.note)
        assertEquals(1, line.lines.size)
        assertEquals(2, line.lines.single().size)
    }

    /** "How they did it" (Session H13): passages from the camping manuals; one with no passage is dropped. */
    @Test
    fun readsHowTheyDidIt() {
        assertTrue(HistoricFileReader.read(small).single().how.isEmpty())
        val how = small.replace(
            "\"sections\":[],",
            "\"sections\":[],\"how\":[" +
                "{\"about\":\"A light canoe\",\"author\":\"Nessmuk\",\"book\":\"Woodcraft\",\"published\":1884," +
                "\"url\":\"https://example.org/w\",\"chapter\":\"IX\",\"passage\":\"Ten pounds of cedar.\"}," +
                "{\"about\":\"Nothing\",\"passage\":\"\"}],",
        )
        val h = HistoricFileReader.read(how).single().how.single()
        assertEquals("A light canoe", h.about)
        assertEquals("Woodcraft", h.book)
        assertEquals(1884, h.published)
        assertEquals("IX", h.chapter)
        assertEquals("Ten pounds of cedar.", h.passage)
    }

    /** The file the app ships, as tools/historic/build.py wrote it. */
    @Test
    fun readsTheShippedJourneys() {
        val journeys = HistoricFileReader.read(File("src/main/assets/historic/journeys.json").readText())
        assertTrue(journeys.size >= 9)
        for (j in journeys) {
            assertTrue(j.id, j.categories.isNotEmpty())
            assertTrue(j.id, j.segments.isNotEmpty())
            // Every segment joins two of the journey's placed stops, end to end.
            j.segments.zipWithNext { a, b -> assertEquals(j.id, a.toStop, b.fromStop) }
            j.segments.forEach { assertTrue(j.id, j.stop(it.fromStop)?.point != null && j.stop(it.toStop)?.point != null) }
            // Every journey can be walked today (owner, Dec 7).
            assertTrue(j.id, j.walkToday.points.size >= 2)
            j.walkToday.points.mapNotNull { it.stopId }.forEach { assertTrue("${j.id} $it", j.stop(it) != null) }
            j.sections.forEach { assertTrue("${j.id} ${it.name}", HistoricJourneys.segments(j, it).isNotEmpty()) }
            // A journey with passages from the camping manuals is listed under Camping (Session H13).
            if (j.how.isNotEmpty()) assertTrue(j.id, HistoricCategory.CAMPING in j.categories)
        }
    }
}
