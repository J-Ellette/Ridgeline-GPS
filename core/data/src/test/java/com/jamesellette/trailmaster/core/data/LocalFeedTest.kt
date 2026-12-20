/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.guardian

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianArea
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFeedTest {
    private val sites = mapOf(
        "douglas-co" to GeoPoint(39.37, -104.86),
        "king-wa" to GeoPoint(47.6, -122.33),
        "marin-ca" to GeoPoint(38.0, -122.58),
        "ruidoso-nm" to GeoPoint(33.33, -105.67),
        "harvey-ks" to GeoPoint(38.05, -97.35),
        "arvada-co" to GeoPoint(39.8, -105.1),
        "yuma-co" to GeoPoint(40.12, -102.72),
        "eau-claire-wi" to GeoPoint(44.81, -91.49),
        "emmet-ia" to GeoPoint(43.4, -94.83),
        "mckinney-tx" to GeoPoint(33.2, -96.62),
        "broomfield-co" to GeoPoint(39.98, -105.06),
        "crook-wy" to GeoPoint(44.41, -104.37),
        "shelby-ia" to GeoPoint(41.65, -95.33),
        "albany-wy" to GeoPoint(41.31, -105.59),
        "roanoke-tx" to GeoPoint(33.0, -97.23),
        "franklin-ks" to GeoPoint(38.61, -95.27),
        "woodland-ca" to GeoPoint(38.68, -121.77),
        "oxford-ms" to GeoPoint(34.37, -89.52),
        "naperville-il" to GeoPoint(41.75, -88.15),
        "fdem-fl" to GeoPoint(28.54, -81.38),
        "webster-tx" to GeoPoint(29.54, -95.12),
        "butler-ia" to GeoPoint(42.75, -92.79),
        "san-juan-nm" to GeoPoint(36.73, -108.2),
        "tarpon-springs-fl" to GeoPoint(28.15, -82.76),
        "teton-wy" to GeoPoint(43.48, -110.76),
        "fayetteville-nc" to GeoPoint(35.05, -78.88),
        "virginia-beach-va" to GeoPoint(36.85, -75.98),
        "crawford-ia" to GeoPoint(42.02, -95.35),
        "homestead-fl" to GeoPoint(25.47, -80.48),
        "warren-oh" to GeoPoint(39.44, -84.2),
        "oswego-ny" to GeoPoint(43.45, -76.4),
        "oakland-mi" to GeoPoint(42.63, -83.29),
        "coconino-az" to GeoPoint(35.2, -111.65),
        "jefferson-wa" to GeoPoint(47.9, -123.0),
        "levy-fl" to GeoPoint(29.45, -82.64),
        "longmont-co" to GeoPoint(40.17, -105.1),
        "santa-fe-nm" to GeoPoint(35.69, -105.94),
        "oxnard-ca" to GeoPoint(34.2, -119.18),
        "ingham-mi" to GeoPoint(42.58, -84.44),
        "costilla-co" to GeoPoint(37.2, -105.42),
        "spalding-ga" to GeoPoint(33.25, -84.26),
        "marietta-ga" to GeoPoint(33.95, -84.55),
        "burlington-nj" to GeoPoint(39.97, -74.8),
        "miami-oh" to GeoPoint(40.04, -84.2),
    )

    private val ownSchema = mapOf(
        "wasatch-ut" to GeoPoint(40.51, -111.41),
        "missoula-mt" to GeoPoint(46.87, -114.0),
        "blaine-id" to GeoPoint(43.52, -114.31),
        "gem-id" to GeoPoint(43.87, -116.5),
        "colusa-ca" to GeoPoint(39.21, -122.01),
        "yosemite-nps" to GeoPoint(37.74, -119.58),
    )

    /** The columns each agency's layer really has, with an order in force. */
    private val orders = mapOf(
        "wasatch-ut" to """"GlobalID":"A1","evactype":"Level 3","zoneid":"236","dateissued":null,"startdate":null,"enddate":null,"incidentnm":null,"description":null,"EditDate":2000""",
        "missoula-mt" to """"globalid":"A1","zonetype":"Order","zonename":"Deep Creek","incidentname":"Elder 1 Fire","agency":"OEM","last_edited_date":2000""",
        "blaine-id" to """"Name":"SouthCarey","Status":"Go","DateChange":2000""",
        "gem-id" to """"ID":"EMM-1","Name":"EMMETT-1","Status":"Go","EditDate":2000""",
        "colusa-ca" to """"GlobalID":"A1","evactype":"Evacuation Order","zonename":"COL-STO-001","dateissued":null,"startdate":null,"enddate":null,"description":null,"EditDate":2000""",
        "yosemite-nps" to """"GlobalID":"A1","evactype":"Evacuation Order","evaczone":"Wawona","incidentnm":"Hill Fire","startdate":1000,"descrip":null,"EditDate":2000""",
    )

    private fun read(key: String, properties: String, now: Long = 3000L): GuardianSources.WarningResult {
        val p = ownSchema.getValue(key)
        val (x, y) = p.longitude to p.latitude
        return GuardianParsing.localWarnings(LocalFeed.all.single { it.key == key }, Json.parseToJsonElement(
            """{"features":[{"properties":{$properties},"geometry":{"type":"Polygon","coordinates":[[[$x,$y],[${x + 0.1},$y],[$x,${y + 0.1}],[$x,$y]]]}}]}""",
        ).jsonObject, GuardianArea(p, 1000.0), Instant.ofEpochMilli(now))
    }

    @Test fun agenciesWithTheirOwnColumnsKeepTheirMeanings() {
        assertEquals(LocalFeed.all.map { it.key }.toSet(), sites.keys + ownSchema.keys)
        val events = mapOf("wasatch-ut" to "GO NOW (Mandatory Evacuation Order)", "missoula-mt" to "Evacuation Order", "blaine-id" to "Go",
            "gem-id" to "Go", "colusa-ca" to "Evacuation Order", "yosemite-nps" to "Evacuation Order")
        for ((key, row) in orders) {
            val feed = LocalFeed.all.single { it.key == key }
            assertTrue(feed.nearby(GuardianArea(ownSchema.getValue(key), 1000.0)))
            // Every column in the sample row is one the app asks for, so none can be silently missing.
            val asked = feed.fields.columns.split(",").toSet()
            assertEquals(asked, Regex("\"(\\w+)\":").findAll(row).map { it.groupValues[1] }.toSet())
            val result = read(key, row)
            assertTrue(!result.incomplete)
            val warning = result.alerts.single()
            assertEquals(events[key], warning.event)
            assertEquals("Extreme", warning.severity)
            assertEquals(2000L, warning.issued!!.toEpochMilli())
            assertTrue(warning.id.startsWith("$key:"))
            assertEquals(feed.source, warning.sourceUrl)
            // A day-old order, or one without an edit time, is a gap in the check and never an all-clear.
            for (gap in listOf(read(key, row, now = 86_402_001L), read(key, row.replace("2000", "null"))))
                assertTrue(gap.incomplete && gap.alerts.isEmpty())
        }
    }

    @Test fun restingAndLiftedZonesSayNothing() {
        val resting = mapOf(
            "wasatch-ut" to listOf("Level 3" to "No Evacuation Order", "Level 3" to "Clear"),
            "missoula-mt" to listOf("Order" to "No Status"),
            "blaine-id" to listOf("Go" to "Ready"),
            "gem-id" to listOf("Go" to "None"),
            "colusa-ca" to listOf("Evacuation Order" to "Normal", "Evacuation Order" to "Clear to Repopulate"),
            "yosemite-nps" to listOf("Evacuation Order" to "Evacuation Order(s) Lifted", "Evacuation Order" to "Future Possible Evacuation"),
        )
        for ((key, changes) in resting) for ((from, to) in changes) {
            val result = read(key, orders.getValue(key).replace("\"$from\"", "\"$to\""))
            assertTrue("$key $to", result.alerts.isEmpty() && !result.incomplete)
        }
        // Gem County rests at None, so its Ready is a real notice; an active Missoula zone with no type is unknown.
        assertEquals("Moderate", read("gem-id", orders.getValue("gem-id").replace("\"Go\"", "\"Ready\"")).alerts.single().severity)
        assertTrue(read("missoula-mt", orders.getValue("missoula-mt").replace("\"Order\"", "null")).incomplete)
        // Wasatch County keeps a zone whose incident is named Test.
        assertTrue(read("wasatch-ut", orders.getValue("wasatch-ut").replace("\"incidentnm\":null", "\"incidentnm\":\"Test\"")).alerts.isEmpty())
    }

    @Test fun overlappingColoradoEnvelopesSelectBothAgencies() {
        val area = GuardianArea(GeoPoint(39.90, -105.1), 1000.0)
        val agencies = LocalFeed.all.filter { it.nearby(area) }
        assertEquals(setOf("arvada-co", "broomfield-co"), agencies.map { it.key }.toSet())
        assertEquals(2, agencies.map { it.source }.distinct().size)
    }

    @Test fun localOrdersKeepDistinctIdsAndPublisherMeanings() {
        assertEquals(LocalFeed.all.size, LocalFeed.all.map { it.query }.distinct().size)
        for (feed in LocalFeed.all.filter { it.key in sites }) {
            val point = sites.getValue(feed.key)
            val area = GuardianArea(point, 1000.0)
            // Florida state and municipal views are independent, even for an identical GlobalID.
            val expected = if (feed.key.endsWith("-fl")) setOf(feed.key, "fdem-fl") else setOf(feed.key)
            assertEquals(expected, LocalFeed.all.filter { it.nearby(area) }.map { it.key }.toSet())
            val x = point.longitude
            val y = point.latitude
            fun parse(code: String, name: String = "Hill Fire", now: Long = 3000L) = GuardianParsing.localWarnings(feed,
                Json.parseToJsonElement("""{"features":[{"properties":{"activeincid":"Yes","publicview":"Yes",
                    "GlobalID":"{ABC}","evactype":"$code","incidentnm":"$name","EditDate":2000,"dateissued":1000,
                    "description":"Exercise caution."},"geometry":{"type":"Polygon","coordinates":[[
                    [$x,$y],[${x+0.1},$y],[$x,${y+0.1}],[$x,$y]]]}}]}""").jsonObject, area, Instant.ofEpochMilli(now))
            val code = when (feed.key) {
                "franklin-ks" -> "Level 2"
                "douglas-co", "arvada-co", "levy-fl" -> "Evacuation Order"
                "crook-wy" -> "Evacuate Now"
                "coconino-az" -> "Go"
                else -> "Level 3"
            }
            val warning = parse(code).alerts.single()
            assertEquals("${feed.key}:abc", warning.id)
            assertEquals(feed.source, warning.sourceUrl)
            assertEquals("Extreme", warning.severity)
            assertEquals("Shelter In Place", parse("Shelter in Place").alerts.single().event)
            assertTrue(parse(code, "TEST incident").alerts.isEmpty())
            assertTrue(parse("No Evacuation Order").alerts.isEmpty())
            assertTrue(parse("unrecognized").incomplete)
            val stale = parse(code, now = 86_402_001L)
            assertTrue(stale.incomplete && stale.alerts.isEmpty())
            when (feed.key) {
                "douglas-co" -> {
                    assertEquals("Evacuation Order", warning.event)
                    for (status in listOf("Training", "Normal", "Evacuation Order Lifted")) {
                        val result = parse(status)
                        assertTrue(result.alerts.isEmpty() && !result.incomplete)
                    }
                }
                "king-wa" -> {
                    assertEquals("Level 3 - GO NOW", warning.event)
                    assertTrue(parse("Boil").alerts.isEmpty())
                    assertTrue(parse("Emergency Notice").alerts.isEmpty())
                }
                "ruidoso-nm" -> {
                    assertEquals("GO STATUS", warning.event)
                    assertEquals("SET STATUS", parse("Level 2").alerts.single().event)
                }
                "arvada-co" -> {
                    assertEquals("Evacuation Order", warning.event)
                    assertEquals("Severe", parse("Evacuation Warning").alerts.single().severity)
                    assertTrue(parse("Level 3").incomplete)
                }
                "crook-wy" -> {
                    assertEquals("GO!", warning.event)
                    assertEquals("Ready", parse("Be Prepared").alerts.single().event)
                    assertEquals("Set", parse("Be Alert").alerts.single().event)
                    assertTrue(parse("Level 3").incomplete)
                }
                "eau-claire-wi" -> assertEquals("Evacuation Order", warning.event)
                "albany-wy" -> {
                    assertEquals("Mandatory Evacuation Order", warning.event)
                    assertEquals("Pre-Evacuation Warning", parse("Level 2").alerts.single().event)
                }
                "levy-fl" -> assertTrue(parse("Level 3").incomplete)
                "franklin-ks" -> {
                    assertEquals("Mandatory Evacuation Order", warning.event)
                    assertEquals("Evacuation Warning", parse("Level 1").alerts.single().event)
                    assertTrue(parse("Level 3").incomplete)
                    for (other in listOf("Boil Advisory", "Boil Order")) {
                        val water = parse(other)
                        assertTrue(water.alerts.isEmpty() && !water.incomplete)
                    }
                }
                "teton-wy" -> {
                    assertEquals("GO! (Evacuation Order)", warning.event)
                    assertEquals("AVOID! (Avoid Area)", parse("Level 1").alerts.single().event)
                    assertEquals("Set (Prepare Now)", parse("Level 2").alerts.single().event)
                    val info = parse("Voluntary Evacuation")
                    assertTrue(info.alerts.isEmpty() && !info.incomplete)
                    assertTrue(parse("Clear").alerts.isEmpty())
                }
                "oswego-ny" -> assertEquals("Evacuation Order", warning.event)
                "coconino-az" -> {
                    assertEquals("Go", warning.event)
                    assertTrue(parse("Planning").alerts.isEmpty())
                    assertTrue(parse("Level 3").incomplete)
                }
                "santa-fe-nm" -> assertEquals("Level 3: Go", warning.event)
                "jefferson-wa" -> assertEquals("Level 3: GO NOW!", warning.event)
                else -> assertEquals("Mandatory Evacuation Order", warning.event)
            }
        }
    }
}
