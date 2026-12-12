/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePlannerTest {
    private val boulder = BoundingBox(south = 40.00, west = -105.31, north = 40.04, east = -105.27)
    private val sanitas = listOf(GeoPoint(40.0206, -105.2963), GeoPoint(40.0344, -105.3052))

    private fun spec(
        area: OfflineArea = OfflineArea.Rectangle(boulder),
        layers: Set<String> = setOf(MapLayers.TOPO.id),
        elevation: Boolean = false,
        zooms: IntRange = 10..14,
    ) = OfflineRegionSpec("test", area, layers, elevation, zooms.first, zooms.last)

    @Test
    fun tileIndexesMatchKnownTiles() {
        // Boulder (39.9991, -105.2925) at zoom 12 is column 850, row 1550.
        assertEquals(850, OfflinePlanner.tileX(-105.2925, 12))
        assertEquals(1550, OfflinePlanner.tileY(39.9991, 12))
        assertEquals("a/12/1550/850", TileId(12, 850, 1550).fill("a/{z}/{y}/{x}"))
        // The edges of the world clamp to the first and last tiles.
        assertEquals(0, OfflinePlanner.tileX(-180.0, 3))
        assertEquals(7, OfflinePlanner.tileX(180.0, 3))
    }

    @Test
    fun rectangleCountsAreTheProductOfColumnsAndRows() {
        val area = OfflineArea.Rectangle(boulder)
        val (xs, ys) = OfflinePlanner.rectangleTiles(boulder, 14)
        assertEquals(xs.count().toLong() * ys.count(), OfflinePlanner.tileCount(area, 14))
        assertEquals(OfflinePlanner.tileCount(area, 14), OfflinePlanner.tiles(area, 14).count().toLong())
        // Each zoom level roughly quadruples the tiles (less for a small box, where edge tiles count).
        assertTrue(OfflinePlanner.tileCount(area, 16) >= 2 * OfflinePlanner.tileCount(area, 15))
        assertTrue(OfflinePlanner.tileCount(area, 14) > OfflinePlanner.tileCount(area, 13))
    }

    @Test
    fun corridorCoversTheLineAndItsBufferButNotTheWholeBox() {
        val corridor = OfflineArea.Corridor(sanitas, bufferMeters = 1000.0)
        val tiles = OfflinePlanner.tiles(corridor, 15).toSet()
        // Both ends and the midpoint are covered, and so is a point 900 m east of the start.
        for (p in listOf(sanitas[0], sanitas[1], GeoPoint(40.0275, -105.30075), GeoPoint(40.0206, -105.2858))) {
            assertTrue(p.toString(), TileId(15, OfflinePlanner.tileX(p.longitude, 15), OfflinePlanner.tileY(p.latitude, 15)) in tiles)
        }
        // A point 3 km away is not.
        val far = GeoPoint(40.0206, -105.261)
        assertFalse(TileId(15, OfflinePlanner.tileX(far.longitude, 15), OfflinePlanner.tileY(far.latitude, 15)) in tiles)
    }

    @Test
    fun publicLandsDownloadsOnlyTheBandsShownAtTheRegionsZooms() {
        val plan = OfflinePlanner.plan(spec(layers = setOf(MapLayers.PUBLIC_LANDS.id), zooms = 10..16))
        val (overview, detail) = plan.sources
        assertNull(overview.zooms) // the national overview stops at zoom 7
        assertEquals(10..16, detail.zooms)
        assertEquals(0L, overview.tileCount)

        val wide = OfflinePlanner.plan(spec(layers = setOf(MapLayers.PUBLIC_LANDS.id), zooms = 5..9))
        assertEquals(5..7, wide.sources[0].zooms)
        assertEquals(8..9, wide.sources[1].zooms)
    }

    @Test
    fun slopeBringsElevationAndElevationStopsAtItsLastZoom() {
        val plan = OfflinePlanner.plan(spec(layers = setOf(MapLayers.SLOPE.id), zooms = 12..16))
        assertEquals(listOf(ELEVATION_SOURCE_ID, HORIZON_ELEVATION_SOURCE_ID), plan.sources.map { it.layerId })
        assertEquals(12..15, plan.sources[0].zooms)
        assertEquals(plan.tileCount * MapLayers.DEM_TYPICAL_TILE_BYTES, plan.estimatedBytes)
    }

    @Test
    fun outdoorsBringsElevationForReliefAndContours() {
        val plan = OfflinePlanner.plan(spec(layers = setOf(MapLayers.OUTDOORS.id), zooms = 10..16))
        assertEquals(listOf(MapLayers.OUTDOORS.id, ELEVATION_SOURCE_ID, HORIZON_ELEVATION_SOURCE_ID), plan.sources.map { it.layerId })
        assertEquals(10..14, plan.sources[0].zooms) // vector tiles stop at 14 and stay sharp beyond
    }

    @Test
    fun outdoorsAndWinterShareOneDownload() {
        val both = OfflinePlanner.plan(spec(layers = setOf(MapLayers.OUTDOORS.id, MapLayers.WINTER.id), zooms = 10..16))
        assertEquals(listOf(MapLayers.OUTDOORS.id, ELEVATION_SOURCE_ID, HORIZON_ELEVATION_SOURCE_ID), both.sources.map { it.layerId })
        val winter = OfflinePlanner.plan(spec(layers = setOf(MapLayers.WINTER.id), zooms = 10..16))
        assertEquals(listOf(MapLayers.WINTER.id, ELEVATION_SOURCE_ID, HORIZON_ELEVATION_SOURCE_ID), winter.sources.map { it.layerId })
        assertEquals(both.tileCount, winter.tileCount)
    }

    @Test
    fun urlsMatchTheCount() {
        val s = spec(layers = setOf(MapLayers.TOPO.id, MapLayers.HILLSHADE.id), elevation = true, zooms = 11..13)
        val urls = OfflinePlanner.urls(s).toList()
        assertEquals(OfflinePlanner.plan(s).tileCount, urls.size.toLong())
        assertEquals(urls.size, urls.toSet().size)
        assertTrue(urls.any { it.startsWith("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/13/") })
    }

    @Test
    fun elevationComesWithARingForHorizons() {
        // A hike-sized area: zoom 10 elevation 60 km round it, a couple of dozen tiles, none twice.
        val s = spec(layers = setOf(MapLayers.TOPO.id), elevation = true, zooms = 8..14)
        val plan = OfflinePlanner.plan(s)
        val ring = plan.sources.single { it.layerId == HORIZON_ELEVATION_SOURCE_ID }
        assertEquals(10..10, ring.zooms)
        assertTrue(ring.tileCount in 10L..40L)
        val urls = OfflinePlanner.urls(s).toList()
        assertEquals(plan.tileCount, urls.size.toLong())
        assertEquals(urls.size, urls.toSet().size)
        // The ring reaches a point 50 km north that the region itself doesn't.
        val north = LoopPlanning.destination(GeoPoint(40.0150, -105.2705), 50_000.0, 0.0)
        val tile = "terrarium/10/${OfflinePlanner.tileX(north.longitude, 10)}/${OfflinePlanner.tileY(north.latitude, 10)}.png"
        assertTrue(urls.any { it.endsWith(tile) })
        // Without elevation, no ring.
        assertTrue(OfflinePlanner.plan(spec(layers = setOf(MapLayers.TOPO.id), elevation = false)).sources.none { it.layerId == HORIZON_ELEVATION_SOURCE_ID })
    }

    @Test
    fun hugeAreasAreRefused() {
        val colorado = BoundingBox(37.0, -109.05, 41.0, -102.05)
        assertTrue(OfflinePlanner.plan(spec(area = OfflineArea.Rectangle(colorado), zooms = 8..16)).isTooLarge)
        assertFalse(OfflinePlanner.plan(spec()).isTooLarge)
    }
}
