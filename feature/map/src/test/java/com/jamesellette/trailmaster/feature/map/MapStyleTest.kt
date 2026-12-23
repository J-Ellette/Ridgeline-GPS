/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.MapLayers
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
    fun layerIdsAreUnique() {
        // MapLibre Native only warns about a repeated id; MapLibre GL JS (the 3D view) rejects the whole style.
        listOf(
            MapStyle.json("#EEEEEE", "#FFFFFF"),
            MapStyle.json("#EEEEEE", "#FFFFFF", terrain = true),
            MapStyle.json("#EEEEEE", "#FFFFFF", pois = true, editor = true),
        ).forEach { style ->
            val ids = Regex("\"id\":\\s*\"([^\"]+)\"").findAll(style).map { it.groupValues[1] }.toList()
            assertEquals(ids.groupBy { it }.filterValues { it.size > 1 }.keys.toString(), ids.size, ids.toSet().size)
        }
        assertTrue(MapStyle.json("#EEEEEE", "#FFFFFF").contains("\"id\": \"${MapStyle.MARKER_LAYER}\""))
    }

    @Test
    fun styleBuildsEveryLayerHiddenUntilSelected() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val styleLayerIds = MapLayers.all.flatMap { MapStyle.styleLayerIds(it) }
        styleLayerIds.forEach { assertTrue(it, style.contains("\"id\": \"$it\"")) }
        assertEquals(styleLayerIds.size, Regex("\"visibility\": \"none\"").findAll(style).count())
        MapLayers.all.flatMap { it.bands }.forEach { assertTrue(it.url, style.contains(it.url.replace("{frame}", "0"))) }
    }

    @Test
    fun easementsAreDashedAndLabelledFromTheirOwnTiles() {
        // Session D05: polygons filled, every easement outlined in dashes, "Public access" along it close up.
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val id = MapLayers.EASEMENTS.id
        assertEquals(listOf("$id-fill", "$id-line", "$id-label"), MapStyle.styleLayerIds(MapLayers.EASEMENTS))
        assertTrue(style, style.contains("\"source-layer\": \"${MapLayers.EASEMENTS_SOURCE_LAYER}\""))
        assertTrue(style.contains("\"line-dasharray\": [2, 1.5]"))
        assertTrue(style.contains("\"text-field\": \"${MapStyle.EASEMENT_LABEL}\""))
        assertTrue(style.contains(MapLayers.EASEMENTS.bands.single().url))
    }

    @Test
    fun forestRoadsAndTrailsAreDrawnApartAndNumbered() {
        // Session X1: roads solid, or dashed where only high clearance is kept up; trails dashed; numbers close up.
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val id = MapLayers.FS_ROADS.id
        assertEquals(listOf("$id-road", "$id-rough", "$id-trail", "$id-label"), MapStyle.styleLayerIds(MapLayers.FS_ROADS))
        // No dash that varies by feature: MapLibre on Android doesn't draw one (the roads vanished when it was tried).
        assertTrue(!style.contains("\"line-dasharray\": [\"match\""))
        assertTrue(style.contains("[\"==\", [\"get\", \"level\"], \"${MapStyle.FS_ROUGH_LEVEL}\"]"))
        assertTrue(style, style.contains("\"source-layer\": \"${MapLayers.FS_ROADS_SOURCE_LAYER}\""))
        assertTrue(style.contains("\"line-color\": \"${MapStyle.FS_ROAD_COLOR}\""))
        assertTrue(style.contains("\"line-color\": \"${MapStyle.FS_TRAIL_COLOR}\""))
        assertTrue(style.contains("\"text-field\": [\"get\", \"ref\"]"))
        assertTrue(style.contains("\"minzoom\": ${MapStyle.FS_LABEL_MIN_ZOOM}"))
        assertTrue(style.contains(MapLayers.FS_ROADS.bands.single().url))
    }

    @Test
    fun onlySelectedCarrierShowsItsClaim() {
        val selection = com.jamesellette.trailmaster.core.model.LayerSelection(
            MapLayers.TOPO.id, setOf(MapLayers.COVERAGE.id), "att",
        )
        val style = MapStyle.json("#EEEEEE", "#FFFFFF", selection = selection)
        assertTrue(style.contains("\"id\": \"${MapStyle.coverageId("att")}\""))
        for (carrier in listOf("att", "tmobile", "verizon")) {
            val layer = style.substringAfter("\"id\": \"${MapStyle.coverageId(carrier)}\"").substringBefore("\"id\":")
            assertTrue(layer.contains("\"visibility\": \"${if (carrier == "att") "visible" else "none"}\""))
            assertTrue(layer.contains("\"display\"], true"))
        }
    }

    @Test
    fun scaleAwareBandStartsAtItsZoom() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val id = MapLayers.PUBLIC_LANDS.id
        assertTrue(style, style.contains("\"source\": \"$id-0\", \"maxzoom\": 8.0,"))
        assertTrue(style, style.contains("\"source\": \"$id-1\", \"minzoom\": 8.0,"))
        assertTrue(style.contains("\"maxzoom\": 16"))
    }

    @Test
    fun recentEarthquakesUseMagnitudeForTheMarkerAndOutline() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val id = MapLayers.EARTHQUAKES.id
        for (suffix in listOf("fill", "line")) {
            val layer = style.substringAfter(""""id": "$id-$suffix"""", "").substringBefore(""""id":""")
            assertTrue(layer.contains(""""type": "circle""""))
            assertTrue(layer.contains("""["get", "mag"]"""))
        }
    }

    @Test
    fun overlaysDrawAboveBasesAndTrailsOnTop() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val positions = listOf("usgs-topo-0", "naip-aerial-0", "3dep-hillshade-0", "padus-public-lands-0", "padus-public-lands-1", MapStyle.TRAILS_LAYER)
            .map { style.indexOf("\"id\": \"$it\"") }
        assertEquals(positions.sorted(), positions)
    }

    @Test
    fun everyPaletteBuildsTheSameLayersInItsOwnColours() {
        val styles = listOf(OutdoorsPalette.LIGHT, OutdoorsPalette.DARK, OutdoorsPalette.SUNLIGHT).map { palette ->
            palette to MapStyle.json("#EEEEEE", "#FFFFFF", palette = palette)
        }
        val ids = styles.map { (_, json) -> Regex("\"id\": \"([^\"]+)\"").findAll(json).map { it.groupValues[1] }.toList() }
        assertEquals(ids[0], ids[1])
        assertEquals(ids[0], ids[2])
        styles.forEach { (palette, json) -> assertTrue(json.contains(palette.land) && json.contains(palette.trailMountain)) }
        assertTrue(OutdoorsPalette.of(dark = false, highContrast = true) == OutdoorsPalette.SUNLIGHT)
        assertTrue(OutdoorsPalette.of(dark = true, highContrast = false) == OutdoorsPalette.DARK)
    }

    @Test
    fun outdoorsStyleHasReliefContoursAndGlyphs() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF", units = com.jamesellette.trailmaster.core.model.UnitSystem.METRIC)
        assertTrue(style.contains("\"type\": \"hillshade\""))
        assertTrue(style.contains("https://contours.ridgeline.invalid/m/{z}/{x}/{y}.mvt"))
        assertTrue(style.contains(OutdoorsStyle.GLYPHS_URL))
        assertTrue(style.contains("\"type\": \"raster-dem\""))
    }

    @Test
    fun hikingRoutesDrawUnderTrailsAndAreNamedWhileZoomedOut() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF")
        val ids = Regex("\"id\": \"([^\"]+)\"").findAll(style).map { it.groupValues[1] }.toList()
        val route = ids.indexOfFirst { it.endsWith("-route") }
        assertTrue(route >= 0 && route < ids.indexOfFirst { it.endsWith("-trail-casing") })
        assertTrue(ids.any { it.endsWith("-route-name") })
        assertTrue(style.contains("\"source-layer\": \"route\""))
        assertTrue(style.contains(OutdoorsPalette.LIGHT.routeNational))
    }

    @Test
    fun editorStyleHasLegsAndWaypointsAboveTheMap() {
        val style = MapStyle.json("#EEEEEE", "#FFFFFF", editor = true)
        listOf(MapStyle.EDIT_LEG_SOURCE, MapStyle.EDIT_POINT_SOURCE).forEach { assertTrue(style.contains("\"$it\": { \"type\": \"geojson\"")) }
        val legs = style.indexOf("\"id\": \"${MapStyle.EDIT_LEG_LAYER}\"")
        val points = style.indexOf("\"id\": \"${MapStyle.EDIT_POINT_LABEL_LAYER}\"")
        assertTrue(legs > style.indexOf("\"id\": \"${MapStyle.TRAILS_LAYER}\"") && points > legs)
        assertTrue(!MapStyle.json("#EEEEEE", "#FFFFFF").contains(MapStyle.EDIT_LEG_SOURCE))
    }

    @Test
    fun editorGeoJsonLabelsStartAndFinish() {
        val draft = com.jamesellette.trailmaster.core.model.RouteDraft()
            .append(com.jamesellette.trailmaster.core.model.GeoPoint(40.0, -105.3), com.jamesellette.trailmaster.core.model.RoutingMode.SNAP_TO_TRAILS)
            .append(com.jamesellette.trailmaster.core.model.GeoPoint(40.01, -105.3), com.jamesellette.trailmaster.core.model.RoutingMode.SNAP_TO_TRAILS)
            .append(com.jamesellette.trailmaster.core.model.GeoPoint(40.02, -105.3), com.jamesellette.trailmaster.core.model.RoutingMode.STRAIGHT_LINE)
        val points = pointsGeoJson(draft, selected = 1)
        assertTrue(points.contains("\"n\":\"S\",\"end\":true"))
        assertTrue(points.contains("\"n\":\"1\",\"end\":false,\"selected\":true"))
        assertTrue(points.contains("\"n\":\"F\",\"end\":true"))
        val legs = legsGeoJson(draft)
        assertTrue(legs.contains("\"source\":\"PLACEHOLDER\""))
        assertTrue(legs.contains("\"source\":\"STRAIGHT\""))
        // Difficult sections (Session 16B) are marked "!", before the waypoints so those draw on top.
        val warned = pointsGeoJson(draft, selected = null, warnings = listOf(com.jamesellette.trailmaster.core.model.GeoPoint(40.005, -105.3)))
        assertTrue(warned.contains("\"n\":\"!\",\"end\":false,\"selected\":false,\"warn\":true"))
        assertTrue(warned.indexOf("\"warn\":true") < warned.indexOf("\"n\":\"S\""))
        // No trailing comma when there are no waypoints.
        assertTrue(pointsGeoJson(com.jamesellette.trailmaster.core.model.RouteDraft(), null).endsWith("[]}"))
    }
}
