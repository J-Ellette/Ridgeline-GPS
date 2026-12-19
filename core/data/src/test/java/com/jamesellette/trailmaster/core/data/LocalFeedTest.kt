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

    @Test fun localOrdersKeepDistinctIdsAndPublisherMeanings() {
        assertEquals(sites.size, LocalFeed.all.map { it.query }.distinct().size)
        for (feed in LocalFeed.all) {
            val point = sites.getValue(feed.key)
            val area = GuardianArea(point, 1000.0)
            assertEquals(listOf(feed), LocalFeed.all.filter { it.nearby(area) })
            val x = point.longitude
            val y = point.latitude
            fun parse(code: String, name: String = "Hill Fire") = GuardianParsing.localWarnings(feed,
                Json.parseToJsonElement("""{"features":[{"properties":{"activeincid":"Yes","publicview":"Yes",
                    "GlobalID":"{ABC}","evactype":"$code","incidentnm":"$name","EditDate":2000,"dateissued":1000,
                    "description":"Exercise caution."},"geometry":{"type":"Polygon","coordinates":[[
                    [$x,$y],[${x+0.1},$y],[$x,${y+0.1}],[$x,$y]]]}}]}""").jsonObject, area, Instant.ofEpochMilli(3000))
            val code = when (feed.key) {
                "levy-fl" -> "Evacuation Order"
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
            when (feed.key) {
                "levy-fl" -> assertTrue(parse("Level 3").incomplete)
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
