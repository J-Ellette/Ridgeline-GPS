package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailShape
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStyleTest {
    private fun trail(id: String, name: String, points: List<GeoPoint>) = Trail(
        id = id,
        name = name,
        lengthMeters = 1000.0,
        ascentMeters = 10.0,
        descentMeters = 10.0,
        shape = TrailShape.LOOP,
        difficulty = Difficulty.MODERATE,
        start = points.first(),
        bounds = BoundingBox.of(points)!!,
        geometry = points,
        updatedAt = Instant.EPOCH,
    )

    @Test
    fun geoJsonUsesLonLatOrderAndEscapesNames() {
        val json = trailsGeoJson(
            listOf(trail("t1", "Mesa \"Loop\"", listOf(GeoPoint(40.0, -105.25), GeoPoint(40.01, -105.26)))),
        ) { "#1F5F8B" }
        assertTrue(json, json.contains("[-105.25,40.0],[-105.26,40.01]"))
        assertTrue(json, json.contains("\"name\":\"Mesa \\\"Loop\\\"\""))
        assertTrue(json, json.contains("\"color\":\"#1F5F8B\""))
        assertTrue(json, json.contains("\"difficulty\":\"MODERATE\""))
    }

    @Test
    fun skipsTrailsWithoutALine() {
        val json = trailsGeoJson(listOf(trail("solo", "One point", listOf(GeoPoint(40.0, -105.0))))) { "#000000" }
        assertEquals("""{"type":"FeatureCollection","features":[]}""", json)
    }

    @Test
    fun separatesFeaturesWithCommas() {
        val line = listOf(GeoPoint(40.0, -105.0), GeoPoint(40.1, -105.1))
        val json = trailsGeoJson(listOf(trail("a", "A", line), trail("b", "B", line))) { "#000000" }
        assertTrue(json.contains("}},{\"type\":\"Feature\""))
        assertFalse(json.contains(",,"))
    }

    @Test
    fun styleCapsTopoTilesAtZoom16() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        assertTrue(style.contains("\"maxzoom\": 16"))
        assertTrue(style.contains(MapStyle.TOPO_TILES))
    }
}
