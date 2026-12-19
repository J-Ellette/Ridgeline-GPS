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

    @Test fun overlappingColoradoEnvelopesSelectBothAgencies() {
        val area = GuardianArea(GeoPoint(39.90, -105.1), 1000.0)
        val agencies = LocalFeed.all.filter { it.nearby(area) }
        assertEquals(setOf("arvada-co", "broomfield-co"), agencies.map { it.key }.toSet())
        assertEquals(2, agencies.map { it.source }.distinct().size)
    }

    @Test fun localOrdersKeepDistinctIdsAndPublisherMeanings() {
        assertEquals(sites.size, LocalFeed.all.map { it.query }.distinct().size)
        for (feed in LocalFeed.all) {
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
