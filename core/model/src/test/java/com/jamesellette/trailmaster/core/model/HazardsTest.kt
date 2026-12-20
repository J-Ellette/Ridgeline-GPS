/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HazardsTest {
    // A square fire about 1.1 km across, north-west of Boulder.
    private val square = listOf(
        GeoPoint(40.10, -105.30), GeoPoint(40.10, -105.29), GeoPoint(40.11, -105.29), GeoPoint(40.11, -105.30), GeoPoint(40.10, -105.30),
    )
    private val fire = FirePerimeter("f", "Test", 100.0, 10.0, null, listOf(square))

    @Test
    fun pointInPolygon() {
        assertTrue(Hazards.inside(square, GeoPoint(40.105, -105.295)))
        assertFalse(Hazards.inside(square, GeoPoint(40.12, -105.295)))
    }

    @Test
    fun aLineThroughAFireIsZeroAway() {
        val through = listOf(GeoPoint(40.09, -105.295), GeoPoint(40.12, -105.295))
        assertEquals(0.0, fire.distanceTo(through), 0.0)
    }

    @Test
    fun aLineSouthOfAFireIsItsGapAway() {
        // 0.01° of latitude south of the fire's southern edge: about 1.1 km.
        val south = listOf(GeoPoint(40.09, -105.31), GeoPoint(40.09, -105.28))
        assertEquals(1_112.0, fire.distanceTo(south), 20.0)
    }

    @Test
    fun avalancheDangerScale() {
        assertEquals(AvalancheDanger.CONSIDERABLE, AvalancheDanger.of(3))
        assertEquals(AvalancheDanger.NO_RATING, AvalancheDanger.of(null))
        assertEquals(AvalancheDanger.NO_RATING, AvalancheDanger.of(-1))
        assertEquals(AvalancheDanger.NO_RATING, AvalancheDanger.of(0))
        assertEquals(4f, AvalancheDanger.EXTREME.outlineWidth)
        assertEquals("#ED1C24", AvalancheDanger.EXTREME.outline)
        assertEquals(null, AvalancheDanger.NO_INFORMATION.fill)
    }

    @Test
    fun aForecastIsShownOnlyBetweenItsStartAndEnd() {
        val start = java.time.Instant.parse("2026-12-05T13:00:00Z")
        val end = java.time.Instant.parse("2026-12-06T13:00:00Z")
        val zone = AvalancheZone("1", "Zone", "Center", AvalancheDanger.CONSIDERABLE, "Careful", "https://x", false, start, end, emptyList())
        assertEquals(AvalancheDanger.NO_INFORMATION, zone.dangerAt(start.minusSeconds(1)))
        assertEquals(AvalancheDanger.CONSIDERABLE, zone.dangerAt(start))
        assertEquals(AvalancheDanger.NO_INFORMATION, zone.dangerAt(end))
        assertEquals(AvalancheDanger.NO_INFORMATION, zone.copy(validFrom = null).dangerAt(start))
        assertEquals(AvalancheDanger.NO_INFORMATION, zone.copy(offSeason = true).dangerAt(start))
        assertEquals(AvalancheDanger.NO_RATING, zone.copy(danger = AvalancheDanger.NO_RATING, validFrom = null, validUntil = null).dangerAt(start))
    }
}

class LiveLayersTest {
    @Test
    fun radarFramesAreTenMinutesApartAndBehindNow() {
        val now = java.time.Instant.parse("2026-12-05T14:31:21Z")
        assertEquals(java.time.Instant.parse("2026-12-05T14:20:00Z"), LiveLayers.radarFrameTime(MapLayers.RADAR_FRAMES - 1, now))
        assertEquals(java.time.Instant.parse("2026-12-05T13:30:00Z"), LiveLayers.radarFrameTime(0, now))
    }

    @Test
    fun liveHostPathsBecomeRealSources() {
        val now = java.time.Instant.parse("2026-12-05T14:31:21Z")
        val gibs = LiveLayers.source(listOf("snowcover", "5", "6", "12.png"), now)!!
        assertEquals(
            "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/VIIRS_NOAA21_NDSI_Snow_Cover/default/2026-12-04/GoogleMapsCompatible_Level8/5/12/6.png",
            gibs.url,
        )
        val radar = LiveLayers.source(listOf("radar", "5", "0", "0", "0.png"), now)!!
        assertTrue(radar.url, radar.url.contains("time=${java.time.Instant.parse("2026-12-05T14:20:00Z").toEpochMilli()}"))
        assertTrue(radar.url, radar.url.contains("bbox=-20037508.34,-20037508.34,20037508.34,20037508.34"))
        assertEquals(null, LiveLayers.source(listOf("radar", "9", "0", "0", "0.png"), now))
        assertEquals(null, LiveLayers.source(listOf("snowcover", "1", "2", "0.png"), now))
        // The Satellite layer was removed Dec 20, 2026; a saved selection that had it on just loses it.
        assertEquals(null, LiveLayers.source(listOf("truecolor", "5", "6", "12.jpg"), now))
        val saved = LayerSelection(MapLayers.DEFAULT_SELECTION.baseId, setOf("satellite-true-color", MapLayers.SNOW_COVER.id))
        assertEquals(setOf(MapLayers.SNOW_COVER.id), saved.sanitized().overlayIds)
    }

    @Test
    fun snowCoverDayIsYesterdayOnceProcessed() {
        assertEquals(java.time.LocalDate.of(2026, 12, 4), LiveLayers.imageryDate(java.time.Instant.parse("2026-12-05T06:00:00Z")))
        assertEquals(java.time.LocalDate.of(2026, 12, 3), LiveLayers.imageryDate(java.time.Instant.parse("2026-12-05T05:59:00Z")))
    }

    @Test
    fun liveLayersAreNeverSavedOffline() {
        MapLayers.conditions.forEach { layer ->
            assertFalse(layer.id, layer.offlineAllowed)
            assertTrue(layer.id, layer.feed != null)
        }
    }
}
