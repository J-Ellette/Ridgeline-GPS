/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.hazards.HazardParsing
import com.jamesellette.trailmaster.core.data.pois.StreamGauges
import com.jamesellette.trailmaster.core.model.AvalancheDanger
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real answers from the NIFC, avalanche.org, NRCS and USGS (public), trimmed, from Dec 5, 2026. */
class HazardParsingTest {
    private fun fixture(name: String): JsonElement =
        Json.parseToJsonElement(javaClass.getResource("/hazards/$name")!!.readText())

    private fun text(name: String) = javaClass.getResource("/hazards/$name")!!.readText()

    @Test
    fun firePerimeters() {
        val fires = HazardParsing.fires(fixture("fires.json"))
        assertEquals(2, fires.size)
        val dugger = fires.first()
        assertEquals("Dugger", dugger.name)
        assertEquals(567.0, dugger.acres!!, 0.0)
        assertEquals(87.0, dugger.containedPercent!!, 0.0)
        assertEquals(Instant.ofEpochMilli(1795969753050), dugger.updated)
        assertEquals(1, dugger.rings.size)
        // No containment reported stays unknown, not 0%.
        assertNull(fires[1].containedPercent)
    }

    @Test
    fun avalancheZonesUseTheirOwnTimeZone() {
        val zones = HazardParsing.avalanche(fixture("avalanche.json"))
        assertEquals(2, zones.size)
        val bridgeport = zones.first { it.center == "Bridgeport Avalanche Center" }
        assertEquals(AvalancheDanger.MODERATE, bridgeport.danger)
        assertEquals("https://bridgeportavalanchecenter.org/avalanche-forecast/", bridgeport.forecastUrl)
        // 2:30 pm Pacific (standard time) is 22:30 UTC.
        assertEquals(Instant.parse("2026-12-05T22:30:00Z"), bridgeport.validUntil)
        assertTrue(bridgeport.expired(Instant.parse("2026-12-05T23:00:00Z")))
        assertFalse(bridgeport.expired(Instant.parse("2026-12-05T20:00:00Z")))
        assertEquals(AvalancheDanger.LOW, zones.first { it.center.startsWith("Colorado") }.danger)
    }

    @Test
    fun snotelLatestValues() {
        val stations = HazardParsing.stations(fixture("snotel-stations.json"))
        assertEquals(3, stations.size)
        assertEquals("Adin Mtn", stations.first().name)
        val known = listOf(
            HazardParsing.Station("663:CO:SNTL", "Niwot", GeoPoint(40.036, -105.545), 9910.0),
            HazardParsing.Station("1344:CO:SNTL", "Alta Lakes", GeoPoint(37.889, -107.845), 11290.0),
        ).associateBy { it.triplet }
        val readings = HazardParsing.snotel(fixture("snotel-data.json"), known, GeoPoint(40.0, -105.3), Instant.EPOCH)
        val niwot = readings.first { it.stationId == "663:CO:SNTL" }
        assertEquals(LocalDate.of(2026, 12, 4), niwot.date)
        assertEquals(5.0, niwot.snowDepthInches!!, 0.0)
        assertEquals(1.1, niwot.snowWaterInches!!, 0.0)
        assertEquals(19.9, niwot.temperatureF!!, 0.0)
        assertEquals(33.0, readings.first { it.name == "Alta Lakes" }.snowDepthInches!!, 0.0)
    }

    @Test
    fun flowNormalsSayRunningHigh() {
        val normals = StreamGauges.parseNormals(text("normals.json"))
        val dec5 = normals.getValue("12-05")
        assertEquals(40, dec5.years)
        // Boulder Creek on Dec 5: median 28 cfs, 90th percentile 58.8, 95th 59.95.
        assertEquals(FlowLevel.NORMAL, dec5.level(28.0))
        assertEquals(FlowLevel.ABOVE, dec5.level(50.0))
        assertEquals(FlowLevel.RUNNING_HIGH, dec5.level(59.0))
        assertEquals(FlowLevel.VERY_HIGH, dec5.level(120.0))
        assertEquals(FlowLevel.MUCH_BELOW, dec5.level(2.0))
    }

    // Session 21D: FIRMS and AirNow, real answers from Dec 6, 2026 (UTC).

    @Test
    fun firmsViirsAndModis() {
        val viirs = HazardParsing.hotspots(text("firms-viirs.csv"))
        assertEquals(3, viirs.size)
        val first = viirs.first()
        assertEquals(GeoPoint(28.77515, -81.54501), first.point)
        assertEquals(Instant.parse("2026-12-04T06:48:00Z"), first.detectedAt)
        assertEquals("NOAA-21", first.satellite)
        assertEquals("nominal", first.confidence)
        assertEquals(3.87, first.frpMw!!, 0.001)
        // MODIS has other columns (brightness, a 0-100 confidence); found by name.
        val modis = HazardParsing.hotspots(text("firms-modis.csv"))
        assertEquals(2, modis.size)
        assertEquals("Aqua", modis[1].satellite)
        assertEquals("87", modis[1].confidence)
        assertEquals(Instant.parse("2026-12-04T12:40:00Z"), modis[1].detectedAt)
        // A header alone (no fires in Alaska today), or nothing, is no hotspots.
        assertTrue(HazardParsing.hotspots(text("firms-viirs.csv").lines().first()).isEmpty())
        assertTrue(HazardParsing.hotspots("").isEmpty())
    }

    @Test
    fun airNowContoursAndForecast() {
        val areas = HazardParsing.airAreas(fixture("air-now.json"))
        assertEquals(1, areas.size)
        assertEquals(com.jamesellette.trailmaster.core.model.AqiCategory.GOOD, areas.single().category)
        assertEquals(Instant.ofEpochSecond(1796526000), areas.single().observedAt)
        assertTrue(areas.single().contains(GeoPoint(40.015, -105.27)))

        // Boulder is in the Denver-Boulder reporting area, not Rocky Mountain National Park's.
        val date = LocalDate.of(2026, 12, 5)
        val forecasts = HazardParsing.airForecasts(fixture("air-forecast.json"), date, listOf(GeoPoint(40.015, -105.27)))
        val boulder = forecasts.single()
        assertEquals("Denver-Boulder", boulder.area)
        assertEquals("Colorado Department of Public Health and Environment", boulder.agency)
        assertEquals(com.jamesellette.trailmaster.core.model.AqiCategory.MODERATE, boulder.category)
        assertEquals("PM2.5", boulder.pollutant)
        assertFalse(boulder.actionDay)
        assertEquals(date, boulder.date)
        // With no line, every area in the answer.
        assertEquals(2, HazardParsing.airForecasts(fixture("air-forecast.json"), date, emptyList()).size)

        val edits = HazardParsing.layerEdits(fixture("forecast-layers.json"))
        assertEquals(setOf(0, 1), edits.keys)
        assertEquals(Instant.ofEpochMilli(1796528771573), edits[0])
    }
}
