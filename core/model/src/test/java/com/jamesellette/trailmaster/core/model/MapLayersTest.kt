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

class MapLayersTest {
    @Test
    fun registryHasUniqueIdsAndCompleteEntries() {
        assertEquals(MapLayers.all.size, MapLayers.all.map { it.id }.toSet().size)
        MapLayers.all.forEach { layer ->
            assertTrue(layer.id, layer.attribution.isNotBlank())
            layer.bands.forEach { band ->
                assertTrue(band.url, band.url.startsWith("https://"))
                assertTrue(band.url, "{z}" in band.url || "{bbox-epsg-3857}" in band.url)
                assertTrue(band.url, band.minZoom <= band.maxZoom)
            }
        }
        assertEquals(listOf(MapLayers.OUTDOORS, MapLayers.WINTER, MapLayers.TOPO, MapLayers.AERIAL), MapLayers.bases)
        assertTrue(MapLayers.OUTDOORS.bands.single().vector)
    }

    @Test
    fun theWinterMapIsTheOutdoorsTilesAndBringsSlopeAndAvalanche() {
        // Same tiles: a downloaded Outdoors area shows the Winter map too.
        assertEquals(MapLayers.OUTDOORS.bands, MapLayers.WINTER.bands)
        assertTrue(MapLayers.usesOutdoorsTiles(MapLayers.WINTER.id))
        assertEquals(MapLayers.OUTDOORS.id, MapLayers.downloadedAs(MapLayers.WINTER.id))
        assertEquals(MapLayers.TOPO.id, MapLayers.downloadedAs(MapLayers.TOPO.id))
        // Choosing Winter turns on slope and avalanche danger, with what was on already.
        val winter = MapLayers.DEFAULT_SELECTION.withBase(MapLayers.WINTER.id)
        assertEquals(setOf(MapLayers.TRAILS.id, MapLayers.SLOPE.id, MapLayers.AVALANCHE.id), winter.overlayIds)
        // Turned off on the Winter map, they stay off when Winter is chosen again.
        val off = winter.toggle(MapLayers.SLOPE.id)
        assertEquals(off, off.withBase(MapLayers.WINTER.id))
        // Leaving the Winter map leaves the overlays as they are.
        assertEquals(winter.overlayIds, winter.withBase(MapLayers.TOPO.id).overlayIds)
    }

    @Test
    fun publicLandsSwitchFromOverviewToDetailAtOneZoom() {
        val layer = MapLayers.PUBLIC_LANDS
        assertTrue(layer.isScaleAware)
        assertFalse(MapLayers.TOPO.isScaleAware)
        val (overview, detail) = layer.bands
        val threshold = MapLayers.PUBLIC_LANDS_DETAIL_ZOOM.toDouble()
        // No gap and no overlap: one band hands over to the other.
        assertEquals(threshold, overview.showUntilZoom!!, 0.0)
        assertEquals(threshold, detail.showFromZoom, 0.0)
        assertTrue(overview.maxZoom < threshold && detail.minZoom >= threshold)
        assertTrue(overview.url != detail.url)
    }

    @Test
    fun selectionTogglesOverlaysAndKeepsDrawingOrder() {
        val selection = MapLayers.DEFAULT_SELECTION
            .withBase(MapLayers.AERIAL.id)
            .toggle(MapLayers.PUBLIC_LANDS.id)
            .toggle(MapLayers.HILLSHADE.id)
        assertEquals(listOf(MapLayers.AERIAL, MapLayers.HILLSHADE, MapLayers.PUBLIC_LANDS, MapLayers.TRAILS), selection.layers)
        assertEquals(setOf(MapLayers.HILLSHADE.id, MapLayers.TRAILS.id), selection.toggle(MapLayers.PUBLIC_LANDS.id).overlayIds)
    }

    @Test
    fun entitlementHidesAndShowsALockedLayer() {
        // A test layer that needs Pro, alongside the real ones.
        val premium = MapLayer(
            id = "premium-test", kind = LayerKind.OVERLAY, bands = MapLayers.HILLSHADE.bands, attribution = "Test",
            license = LayerLicense.PUBLIC_DOMAIN, offlineAllowed = false, requiredTier = AccessTier.PRO,
        )
        val layers = MapLayers.all + premium
        val chosen = LayerSelection(MapLayers.TOPO.id, setOf(premium.id, MapLayers.TRAILS.id))
        assertFalse(premium.availableTo(AccessTier.FREE))
        assertTrue(premium.availableTo(AccessTier.PRO))
        assertEquals(setOf(MapLayers.TRAILS.id), chosen.allowedFor(AccessTier.FREE, layers).overlayIds)
        assertEquals(setOf(premium.id, MapLayers.TRAILS.id), chosen.allowedFor(AccessTier.PRO, layers).overlayIds)
        // Every shipped layer is free today.
        assertTrue(MapLayers.all.all { it.availableTo(AccessTier.FREE) })
    }

    @Test
    fun sanitizeDropsUnknownAndMisplacedIds() {
        val messy = LayerSelection(baseId = MapLayers.HILLSHADE.id, overlayIds = setOf("gone", MapLayers.AERIAL.id, MapLayers.TRAILS.id))
        assertEquals(LayerSelection(MapLayers.TOPO.id, setOf(MapLayers.TRAILS.id)), messy.sanitized())
    }

    private fun userMap(id: String, kind: LayerKind) = MapLayer(
        id = id, kind = kind, bands = listOf(TileBand("https://${MapLayers.USER_MAPS_HOST}/$id/{z}/{x}/{y}", maxZoom = 15)),
        attribution = "Mine", license = LayerLicense.USER_PROVIDED, offlineAllowed = false, userName = "My $id",
    )

    @Test
    fun userMapsJoinTheRegistryInDrawingOrder() {
        try {
            val base = userMap("user-base", LayerKind.BASE)
            val overlay = userMap("user-over", LayerKind.OVERLAY)
            MapLayers.setUserMaps(listOf(overlay, base))
            assertEquals(listOf(MapLayers.OUTDOORS, MapLayers.WINTER, MapLayers.TOPO, MapLayers.AERIAL, base), MapLayers.bases)
            // Over our overlays, under the trail lines (and the grid, on top of everything; Session 20B).
            assertEquals(listOf(overlay, MapLayers.TRAILS, MapLayers.GRID), MapLayers.overlays.takeLast(3))
            assertEquals(base, MapLayers.byId("user-base"))
            assertTrue(base.isUserMap)
            // A saved choice of a user map survives; once the map is removed it falls back.
            val chosen = LayerSelection("user-base", setOf("user-over"))
            assertEquals(chosen, chosen.sanitized())
            MapLayers.setUserMaps(emptyList())
            assertEquals(LayerSelection(MapLayers.TOPO.id, emptySet()), chosen.sanitized())
        } finally {
            MapLayers.setUserMaps(emptyList())
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun onlyUserMapsCanBeAdded() {
        MapLayers.setUserMaps(listOf(MapLayers.TOPO))
    }
}
