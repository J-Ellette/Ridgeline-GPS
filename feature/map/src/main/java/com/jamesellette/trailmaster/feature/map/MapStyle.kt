/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.CellCarriers
import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.ThenLine
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.feature.map.terrain.ContourIntervals

/**
 * The map style: every layer in [MapLayers] is built in, hidden, and the layer switcher only
 * changes visibility. Hidden layers fetch no tiles, and switching never reloads the style.
 */
internal object MapStyle {
    const val TRAILS_SOURCE = "trails"
    const val TRAILS_CASING_LAYER = "trails-casing"
    const val TRAILS_LAYER = "trails-line"

    /** The trail picked on Explore, drawn over everything but labels whether or not the Trails overlay is on. */
    const val SELECTED_SOURCE = "selected-trail"
    const val SELECTED_HALO_LAYER = "selected-trail-halo"
    const val SELECTED_LAYER = "selected-trail-line"
    const val SELECTED_HALO_COLOR = "#FFD43B"
    /** Points on a trail page's map: the start, and where the finger is on the elevation profile. */
    const val MARKER_SOURCE = "page-markers"
    const val MARKER_LAYER = "page-markers"
    /** Hiker POIs from the trail files, clustered (Explore only). */
    const val POI_SOURCE = "pois"
    const val POI_LAYER = "pois-symbol"
    const val POI_CLUSTER_LAYER = "pois-cluster"
    const val POI_CLUSTER_COUNT_LAYER = "pois-cluster-count"
    /** Clusters break up into single POIs from here. */
    const val POI_CLUSTER_MAX_ZOOM = 13
    /** Hazards hikers reported (Session 23), with the POIs: a warning disc and "!" (Explore only). */
    const val HAZARD_SOURCE = "hazards"
    const val HAZARD_LAYER = "hazards-circle"
    const val HAZARD_MARK_LAYER = "hazards-mark"
    /** The hazard disc's colour: a warning amber that no trail or POI uses. */
    const val HAZARD_COLOR = "#F9A825"
    /** The route editor (Session 15): legs and numbered waypoints. */
    const val EDIT_LEG_SOURCE = "edit-legs"
    const val EDIT_POINT_SOURCE = "edit-points"
    const val EDIT_LEG_CASING_LAYER = "edit-legs-casing"
    const val EDIT_LEG_LAYER = "edit-legs-line"
    const val EDIT_POINT_LAYER = "edit-points-circle"
    const val EDIT_POINT_LABEL_LAYER = "edit-points-label"
    /** Follow mode (Session 20A): the line being followed, under the recorded track, and a dashed line back to it. */
    const val HEAT_SOURCE = "your-heat"
    const val HEAT_LINES_SOURCE = "your-lines"
    const val HEAT_LAYER = "your-heat"
    const val HEAT_LINES_LAYER = "your-lines"
    const val HEAT_LINE_COLOR = "#D84315"

    const val FOLLOW_SOURCE = "follow"
    const val FOLLOW_LAYER = "follow-line"
    const val FOLLOW_COLOR = "#1E88E5"
    /**
     * Historical Hikes (Session 23C): a journey's line, solid where it's sure, dashed where it's worked out
     * from the text and dotted where only the corridor is known. Each feature gives its `tier`.
     */
    const val HISTORIC_SOURCE = "historic"
    const val HISTORIC_HALO_LAYER = "historic-halo"
    const val HISTORIC_SOLID_LAYER = "historic-solid"
    const val HISTORIC_DASHED_LAYER = "historic-dashed"
    const val HISTORIC_DOTTED_LAYER = "historic-dotted"

    /** How a place looked then (Session H07), such as an old ice front: tier `then`, in ice blue. */
    const val HISTORIC_THEN_LAYER = "historic-then"
    const val HISTORIC_THEN_TIER = ThenLine.TIER
    const val HISTORIC_THEN_COLOR = "#2F7FB8"
    /** A sepia brown, like ink on an old map, apart from every trail and route colour. */
    const val HISTORIC_COLOR = "#7B4B2A"
    const val DEM_SOURCE = "terrain-dem"
    const val ROUTE_SOURCE = "route"
    const val CONTOUR_SOURCE = "contours"
    const val TERRAIN_EXAGGERATION = 1.3

    const val MAX_ZOOM = 19.0
    const val MIN_ZOOM = 2.0

    /** Contiguous US, shown before we know where the user is. */
    const val DEFAULT_LAT = 39.5
    const val DEFAULT_LON = -98.35
    const val DEFAULT_ZOOM = 3.5
    const val LOCATION_ZOOM = 14.0

    /** The style layer ids that draw [layer], bottom to top. */
    fun styleLayerIds(layer: MapLayer): List<String> = when {
        layer.geoJson || layer.id == MapLayers.BURNS.id -> listOf("${layer.id}-fill", "${layer.id}-line")
        layer.id == MapLayers.EASEMENTS.id -> listOf("${layer.id}-fill", "${layer.id}-line", "${layer.id}-label")
        layer.id == MapLayers.FS_ROADS.id -> listOf("${layer.id}-road", "${layer.id}-rough", "${layer.id}-trail", "${layer.id}-label")
        layer.id == MapLayers.COVERAGE.id -> CellCarriers.ids.map { coverageId(it) }
        layer.bands.isEmpty() -> listOf(TRAILS_CASING_LAYER, TRAILS_LAYER)
        layer.id == MapLayers.WINTER.id -> OutdoorsStyle.layerIds(layer.id) + WinterStyle.layerIds(layer.id)
        layer.bands.first().vector -> OutdoorsStyle.layerIds(layer.id)
        else -> layer.bands.indices.flatMap { i -> (0 until layer.frames).map { f -> rasterId(layer, i, f) } }
    }

    /** The source and layer id of band [band], frame [frame]: one per band unless the layer has frames (radar). */
    fun rasterId(layer: MapLayer, band: Int, frame: Int = 0): String =
        if (layer.frames > 1) "${layer.id}-$band-f$frame" else "${layer.id}-$band"

    /** The GeoJSON source of a [MapLayer.geoJson] layer. */
    fun geoJsonSource(layer: MapLayer): String = layer.id

    /**
     * The style JSON. With [selection], its layers start visible (the 3D screen); without, every
     * layer starts hidden and [TrailMapController.applyLayers] shows them. [terrain] adds the
     * elevation source, 3D terrain and a route line for the flyover (MapLibre GL JS only).
     */
    fun json(
        backgroundColor: String,
        casingColor: String,
        layers: List<MapLayer> = MapLayers.all,
        selection: LayerSelection? = null,
        terrain: Boolean = false,
        units: UnitSystem = UnitSystem.IMPERIAL,
        palette: OutdoorsPalette = OutdoorsPalette.LIGHT,
        /** Add the POI source and layers; their images come from [PoiIcons] once the style loads. */
        pois: Boolean = false,
        /** Add the route editor's legs and waypoints (Session 15). */
        editor: Boolean = false,
        /** Add follow mode's line (Session 20A). */
        follow: Boolean = false,
        /** Add a historic journey's tiered line (Session 23C). */
        historic: Boolean = false,
        /** Add Your map's heatmap of every hike, turning into the hikes' lines close up (Session 23G). */
        heat: Boolean = false,
    ): String {
        fun visibility(layer: MapLayer) =
            if (selection != null && (layer.id == selection.baseId || layer.id in selection.overlayIds)) "visible" else "none"
        val sources = buildList {
            layers.forEach { layer ->
                if (layer.geoJson) {
                    add("""${jsonString(geoJsonSource(layer))}: { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
                }
                layer.bands.forEachIndexed { i, band ->
                    for (f in 0 until layer.frames) add(
                        """
                        "${rasterId(layer, i, f)}": {
                          "type": "${if (band.vector) "vector" else "raster"}",
                          "tiles": [${jsonString(band.url.replace("{frame}", f.toString()))}],
                          ${if (band.vector) "" else "\"tileSize\": ${band.tileSize},"}
                          "minzoom": ${band.minZoom},
                          "maxzoom": ${band.maxZoom},
                          "attribution": ${jsonString(layer.attribution)}
                        }
                        """.trimIndent(),
                    )
                }
            }
            add(""""$TRAILS_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            add(""""$SELECTED_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            add(""""$MARKER_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            if (pois) {
                add(
                    """"$POI_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] }, """ +
                        """"cluster": true, "clusterRadius": 42, "clusterMaxZoom": $POI_CLUSTER_MAX_ZOOM }""",
                )
                add(""""$HAZARD_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            }
            // Elevation feeds 3D terrain and the Outdoors map's hillshade; contours are traced from it on the phone.
            val outdoors = layers.any { MapLayers.usesOutdoorsTiles(it.id) }
            if (terrain || outdoors) {
                add(
                    """"$DEM_SOURCE": { "type": "raster-dem", "encoding": "terrarium", "tiles": [${jsonString(MapLayers.TERRAIN_DEM_TILES)}], """ +
                        """"tileSize": ${MapLayers.DEM_TILE_SIZE}, "minzoom": 0, "maxzoom": ${MapLayers.DEM_MAX_ZOOM}, "attribution": ${jsonString(MapLayers.TERRAIN_ATTRIBUTION)} }""",
                )
            }
            if (outdoors) {
                add(
                    """"$CONTOUR_SOURCE": { "type": "vector", "tiles": [${jsonString(OutdoorsStyle.contourTiles(units))}], """ +
                        """"minzoom": ${ContourIntervals.MIN_ZOOM}, "maxzoom": ${MapLayers.DEM_MAX_ZOOM} }""",
                )
            }
            if (terrain) {
                add(""""$ROUTE_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            }
            if (follow) add(""""$FOLLOW_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            if (historic) add(""""$HISTORIC_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            if (heat) {
                add(""""$HEAT_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
                add(""""$HEAT_LINES_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            }
            if (editor) {
                add(""""$EDIT_LEG_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
                add(""""$EDIT_POINT_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
            }
        }
        // Vector base maps' labels go on top of everything, so overlays never hide them.
        val labelLayers = mutableListOf<String>()
        val styleLayers = buildList {
            add("""{ "id": "background", "type": "background", "paint": { "background-color": "$backgroundColor" } }""")
            layers.forEach { layer ->
                if (layer.id == MapLayers.BURNS.id) {
                    addAll(burnLayers(layer, visibility(layer)))
                } else if (layer.id == MapLayers.COVERAGE.id) {
                    addAll(coverageLayers(layer, selection))
                } else if (layer.id == MapLayers.EASEMENTS.id) {
                    addAll(easementLayers(layer, visibility(layer)))
                } else if (layer.id == MapLayers.FS_ROADS.id) {
                    addAll(forestRoadLayers(layer, visibility(layer)))
                } else if (layer.bands.firstOrNull()?.vector == true) {
                    val winter = layer.id == MapLayers.WINTER.id
                    val p = if (winter) OutdoorsPalette.winter(palette) else palette
                    addAll(OutdoorsStyle.base(layer.id, "${layer.id}-0", DEM_SOURCE, CONTOUR_SOURCE, visibility(layer), p))
                    if (winter) addAll(WinterStyle.base(layer.id, "${layer.id}-0", visibility(layer), WinterStyle.colorsFor(p)))
                    // Winter labels under the Outdoors ones, so place and peak names win where they collide.
                    labelLayers += OutdoorsStyle.labels(layer.id, "${layer.id}-0", CONTOUR_SOURCE, visibility(layer), units, p)
                    if (winter) labelLayers += WinterStyle.labels(layer.id, "${layer.id}-0", visibility(layer), p, WinterStyle.colorsFor(p))
                } else if (layer.geoJson) {
                    addAll(areaLayers(layer, visibility(layer)))
                } else if (layer.bands.isEmpty()) {
                    add(trailLayer(TRAILS_CASING_LAYER, TRAILS_SOURCE, casingColor.let { "\"$it\"" }, "8, 3, 14, 7, 18, 12", visibility(layer)))
                    add(trailLayer(TRAILS_LAYER, TRAILS_SOURCE, """["get", "color"]""", "8, 1.5, 14, 4, 18, 8", visibility(layer)))
                } else {
                    layer.bands.forEachIndexed { i, band ->
                        val minZoom = if (band.showFromZoom > 0) """, "minzoom": ${band.showFromZoom}""" else ""
                        val maxZoom = band.showUntilZoom?.let { """, "maxzoom": $it""" } ?: ""
                        for (f in 0 until layer.frames) {
                            val id = rasterId(layer, i, f)
                            // Frames are all loaded and played by opacity; the newest shows first.
                            val opacity = if (f == layer.frames - 1) layer.opacity else 0f
                            val fade = if (layer.frames > 1) """, "raster-fade-duration": 0""" else ""
                            add(
                                """{ "id": "$id", "type": "raster", "source": "$id"$minZoom$maxZoom, """ +
                                    """"layout": { "visibility": "${visibility(layer)}" }, "paint": { "raster-opacity": $opacity$fade } }""",
                            )
                        }
                    }
                }
            }
            if (follow) addAll(followLayers())
            if (heat) addAll(heatLayers())
            // A feature may give its own halo (white under steepness colours, so yellow doesn't read as a band).
            add(trailLayer(SELECTED_HALO_LAYER, SELECTED_SOURCE, "[\"coalesce\", [\"get\", \"halo\"], \"$SELECTED_HALO_COLOR\"]", "8, 8, 14, 16, 18, 24", "visible", opacity = 0.8))
            add(trailLayer(SELECTED_LAYER, SELECTED_SOURCE, """["get", "color"]""", "8, 3, 14, 6, 18, 10", "visible"))
            if (historic) addAll(historicLayers())
            add(markerLayer())
            add(markerLabelLayer())
            if (pois) addAll(poiLayers())
            if (pois) addAll(hazardLayers())
            if (editor) addAll(editorLayers())
            addAll(labelLayers)
            if (terrain) {
                add(trailLayer("route-casing", ROUTE_SOURCE, "\"#FFFFFF\"", "8, 4, 14, 9, 18, 14", "visible"))
                add(trailLayer("route-line", ROUTE_SOURCE, "\"$ROUTE_COLOR\"", "8, 2, 14, 5, 18, 9", "visible"))
            }
        }
        val terrainJson = if (terrain) {
            """, "terrain": { "source": "$DEM_SOURCE", "exaggeration": $TERRAIN_EXAGGERATION }""" +
                """, "sky": { "sky-color": "#9CC7EE", "horizon-color": "#E8F1F8", "sky-horizon-blend": 0.6 }"""
        } else {
            ""
        }
        return """{ "version": 8, "glyphs": "${OutdoorsStyle.GLYPHS_URL}", "sources": { ${sources.joinToString(",")} }, "layers": [ ${styleLayers.joinToString(",")} ]$terrainJson }"""
    }

    const val FIRE_FILL = "#E53935"
    const val FIRE_OUTLINE = "#8E0000"
    const val HOTSPOT_RECENT = "#FF1744"
    const val HOTSPOT_OLDER = "#FF9100"

    /**
     * Areas from GeoJSON: wildfire perimeters in red; avalanche zones with each feature's own `fill`
     * (none for no information), `outline` and `outlineWidth`, from the danger scale.
     */
    private fun areaLayers(layer: MapLayer, visibility: String): List<String> {
        val src = jsonString(geoJsonSource(layer))
        if (layer.id == MapLayers.EARTHQUAKES.id) {
            val radius = """["interpolate", ["linear"], ["get", "mag"], 2.5, 4, 4, 7, 6, 13, 8, 20]"""
            return listOf(
                """{ "id": "${layer.id}-fill", "type": "circle", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                    """"paint": { "circle-radius": $radius, "circle-color": "#793BC1", "circle-opacity": ${layer.opacity} } }""",
                """{ "id": "${layer.id}-line", "type": "circle", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                    """"paint": { "circle-radius": $radius, "circle-opacity": 0, "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 1.5 } }""",
            )
        }
        if (layer.id == MapLayers.HOTSPOTS.id) {
            // A dot per detection: bright red in the last 6 hours, orange before; growing with zoom.
            val radius = """["interpolate", ["linear"], ["zoom"], 4, 2.5, 8, 4, 12, 6, 16, 9]"""
            return listOf(
                """{ "id": "${layer.id}-fill", "type": "circle", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                    """"paint": { "circle-radius": $radius, "circle-color": ["case", ["get", "recent"], "$HOTSPOT_RECENT", "$HOTSPOT_OLDER"], """ +
                    """"circle-opacity": ${layer.opacity} } }""",
                """{ "id": "${layer.id}-line", "type": "circle", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                    """"paint": { "circle-radius": $radius, "circle-opacity": 0, "circle-stroke-color": "$FIRE_OUTLINE", "circle-stroke-width": 1 } }""",
            )
        }
        if (layer.id == MapLayers.AIR_QUALITY.id) {
            return listOf(
                """{ "id": "${layer.id}-fill", "type": "fill", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                    """"paint": { "fill-color": ["get", "fill"], "fill-opacity": ${layer.opacity} } }""",
                """{ "id": "${layer.id}-line", "type": "line", "source": $src, "layout": { "visibility": "$visibility", "line-join": "round" }, """ +
                    """"paint": { "line-color": ["get", "fill"], "line-width": 0.8, "line-opacity": 0.7 } }""",
            )
        }
        val fire = layer.id == MapLayers.FIRES.id
        val fillColor = if (fire) "\"$FIRE_FILL\"" else """["coalesce", ["get", "fill"], "#000000"]"""
        val fillOpacity = if (fire) "${layer.opacity}" else """["case", ["has", "fill"], ${layer.opacity}, 0]"""
        val lineColor = if (fire) "\"$FIRE_OUTLINE\"" else """["get", "outline"]"""
        val lineWidth = if (fire) "1.5" else """["coalesce", ["get", "outlineWidth"], 1.5]"""
        return listOf(
            """{ "id": "${layer.id}-fill", "type": "fill", "source": $src, "layout": { "visibility": "$visibility" }, """ +
                """"paint": { "fill-color": $fillColor, "fill-opacity": $fillOpacity } }""",
            """{ "id": "${layer.id}-line", "type": "line", "source": $src, "layout": { "visibility": "$visibility", "line-join": "round" }, """ +
                """"paint": { "line-color": $lineColor, "line-width": $lineWidth } }""",
        )
    }

    /** Fire history by years since the fire (Session M2): darkest for the newest, faded brown past 20 years. */
    val BURN_COLORS = listOf(2 to "#8E1B10", 5 to "#C43E1A", 10 to "#E8772E", 20 to "#E9B44C")
    const val BURN_OLD = "#A1887F"

    /** The year-since stops as a MapLibre step expression, counted from [year]. */
    fun burnColor(year: Int = java.time.Year.now().value): String {
        // Up to 2 years: the first colour; from 3: the second; ... from 21: faded.
        val next = BURN_COLORS.drop(1).map { it.second } + BURN_OLD
        val stops = BURN_COLORS.zip(next).joinToString(", ") { (band, color) -> "${band.first + 1}, \"$color\"" }
        return """["step", ["-", $year, ["to-number", ["get", "year"], 0]], "${BURN_COLORS.first().second}", $stops]"""
    }

    private fun burnLayers(layer: MapLayer, visibility: String): List<String> {
        val src = "\"${rasterId(layer, 0)}\""
        val color = burnColor()
        return listOf(
            """{ "id": "${layer.id}-fill", "type": "fill", "source": $src, "source-layer": "${MapLayers.BURNS_SOURCE_LAYER}", """ +
                """"layout": { "visibility": "$visibility" }, "paint": { "fill-color": $color, "fill-opacity": ${layer.opacity} } }""",
            """{ "id": "${layer.id}-line", "type": "line", "source": $src, "source-layer": "${MapLayers.BURNS_SOURCE_LAYER}", """ +
                """"layout": { "visibility": "$visibility", "line-join": "round" }, """ +
                """"paint": { "line-color": $color, "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.4, 12, 1.2] } }""",
        )
    }

    fun coverageId(carrier: String) = "${MapLayers.COVERAGE.id}-$carrier"

    private fun coverageLayers(layer: MapLayer, selection: LayerSelection?): List<String> =
        CellCarriers.ids.map { carrier ->
            val visible = if (selection != null && layer.id in selection.overlayIds && selection.carrier == carrier) "visible" else "none"
            val filter = """["all", ["==", ["get", "carrier"], "$carrier"], ["==", ["get", "display"], true]]"""
            """{ "id": "${coverageId(carrier)}", "type": "fill", "source": "${rasterId(layer, 0)}", """ +
                """"source-layer": "${MapLayers.COVERAGE_SOURCE_LAYER}", "filter": $filter, """ +
                """"layout": { "visibility": "$visible" }, "paint": { "fill-color": "#00897B", "fill-opacity": ${layer.opacity} } }"""
        }

    /** Public access easements (Session D05): a dashed purple that no base map uses, so it reads as "permission". */
    const val EASEMENT_COLOR = "#8E24AA"

    /** The words along an easement on the map; the sheet says the rest ("Published easement: check local rules"). */
    const val EASEMENT_LABEL = "Public access"

    private fun easementLayers(layer: MapLayer, visibility: String): List<String> {
        val src = "\"${rasterId(layer, 0)}\""
        val sl = "\"${MapLayers.EASEMENTS_SOURCE_LAYER}\""
        val width = """["interpolate", ["linear"], ["zoom"], 8, 1.2, 12, 2.5, 16, 4]"""
        return listOf(
            """{ "id": "${layer.id}-fill", "type": "fill", "source": $src, "source-layer": $sl, """ +
                """"filter": ["==", ["geometry-type"], "Polygon"], "layout": { "visibility": "$visibility" }, """ +
                """"paint": { "fill-color": "$EASEMENT_COLOR", "fill-opacity": 0.25 } }""",
            """{ "id": "${layer.id}-line", "type": "line", "source": $src, "source-layer": $sl, """ +
                """"layout": { "visibility": "$visibility", "line-join": "round", "line-cap": "round" }, """ +
                """"paint": { "line-color": "$EASEMENT_COLOR", "line-width": $width, "line-dasharray": [2, 1.5] } }""",
            """{ "id": "${layer.id}-label", "type": "symbol", "source": $src, "source-layer": $sl, "minzoom": 13, """ +
                """"layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": "$EASEMENT_LABEL", """ +
                """"text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 11, "symbol-spacing": 300 }, """ +
                """"paint": { "text-color": "$EASEMENT_COLOR", "text-halo-color": "#FFFFFF", "text-halo-width": 1.5 } }""",
        )
    }

    /** Forest Service roads (Session X1): the dark brown forest maps use; dashed where only high clearance is kept up. */
    const val FS_ROAD_COLOR = "#6D4C41"

    /** Forest Service trails (Session X1): a dark slate dash, apart from the base map's trails and every overlay. */
    const val FS_TRAIL_COLOR = "#37474F"

    /** The maintenance level drawn dashed: roads kept up only for high-clearance vehicles (fsroads.py's words). */
    const val FS_ROUGH_LEVEL = "High-clearance vehicles"

    /** Forest roads and trails show their numbers from this zoom, the scale of a forest map. */
    const val FS_LABEL_MIN_ZOOM = 12

    private fun forestRoadLayers(layer: MapLayer, visibility: String): List<String> {
        val src = "\"${rasterId(layer, 0)}\""
        val sl = "\"${MapLayers.FS_ROADS_SOURCE_LAYER}\""
        val roadWidth = """["interpolate", ["linear"], ["zoom"], 9, 0.8, 12, 1.8, 16, 3.5]"""
        val trailWidth = """["interpolate", ["linear"], ["zoom"], 10, 0.8, 12, 1.4, 16, 2.5]"""
        val roadColor = """["match", ["get", "kind"], "trail", "$FS_TRAIL_COLOR", "$FS_ROAD_COLOR"]"""
        // Two road layers, not one with a data-driven dash: MapLibre on Android doesn't draw a dash that varies by feature.
        val rough = """["all", ["==", ["get", "kind"], "road"], ["==", ["get", "level"], "$FS_ROUGH_LEVEL"]]"""
        val kept = """["all", ["==", ["get", "kind"], "road"], ["!=", ["get", "level"], "$FS_ROUGH_LEVEL"]]"""
        return listOf(
            """{ "id": "${layer.id}-road", "type": "line", "source": $src, "source-layer": $sl, """ +
                """"filter": $kept, "layout": { "visibility": "$visibility", "line-join": "round", "line-cap": "round" }, """ +
                """"paint": { "line-color": "$FS_ROAD_COLOR", "line-width": $roadWidth } }""",
            """{ "id": "${layer.id}-rough", "type": "line", "source": $src, "source-layer": $sl, """ +
                """"filter": $rough, "layout": { "visibility": "$visibility", "line-join": "round" }, """ +
                """"paint": { "line-color": "$FS_ROAD_COLOR", "line-width": $roadWidth, "line-dasharray": [3, 1.5] } }""",
            """{ "id": "${layer.id}-trail", "type": "line", "source": $src, "source-layer": $sl, """ +
                """"filter": ["==", ["get", "kind"], "trail"], "layout": { "visibility": "$visibility", "line-join": "round" }, """ +
                """"paint": { "line-color": "$FS_TRAIL_COLOR", "line-width": $trailWidth, "line-dasharray": [2, 1.2] } }""",
            """{ "id": "${layer.id}-label", "type": "symbol", "source": $src, "source-layer": $sl, "minzoom": $FS_LABEL_MIN_ZOOM, """ +
                """"filter": ["!=", ["get", "ref"], ""], """ +
                """"layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "ref"], """ +
                """"text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 11, "symbol-spacing": 350, "text-max-angle": 30 }, """ +
                """"paint": { "text-color": $roadColor, "text-halo-color": "#FFFFFF", "text-halo-width": 1.5 } }""",
        )
    }

    /** The flyover route: a strong orange that stands apart from every layer's colours. */
    const val ROUTE_COLOR = "#FF6D00"

    /** Clusters as counted circles; single POIs as their symbol, named from zoom 14. */
    private fun poiLayers() = listOf(
        """
        {
          "id": "$POI_CLUSTER_LAYER", "type": "circle", "source": "$POI_SOURCE", "filter": ["has", "point_count"],
          "paint": {
            "circle-color": "#37474F", "circle-opacity": 0.85,
            "circle-radius": ["step", ["get", "point_count"], 13, 20, 16, 100, 20],
            "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2
          }
        }
        """.trimIndent(),
        """
        {
          "id": "$POI_CLUSTER_COUNT_LAYER", "type": "symbol", "source": "$POI_SOURCE", "filter": ["has", "point_count"],
          "layout": { "text-field": ["get", "point_count_abbreviated"], "text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 12,
                      "text-allow-overlap": true },
          "paint": { "text-color": "#FFFFFF" }
        }
        """.trimIndent(),
        """
        {
          "id": "$POI_LAYER", "type": "symbol", "source": "$POI_SOURCE", "filter": ["!", ["has", "point_count"]],
          "layout": {
            "icon-image": ["get", "icon"], "icon-size": ["interpolate", ["linear"], ["zoom"], 10, 0.75, 15, 1.0],
            "icon-allow-overlap": true,
            "text-field": ["step", ["zoom"], "", 14, ["get", "name"]], "text-font": ["${OutdoorsStyle.FONT}"], "text-size": 11,
            "text-offset": [0, 1.3], "text-anchor": "top", "text-optional": true, "text-max-width": 8
          },
          "paint": { "text-color": "#263238", "text-halo-color": "#FFFFFF", "text-halo-width": 1.4 }
        }
        """.trimIndent(),
    )

    /**
     * Reported hazards (Session 23) above the POIs: an amber disc with a dark "!", outlined in white; a
     * report waiting to be sent (`waiting`) is drawn hollow.
     */
    private fun hazardLayers() = listOf(
        """
        {
          "id": "$HAZARD_LAYER", "type": "circle", "source": "$HAZARD_SOURCE",
          "paint": {
            "circle-color": "$HAZARD_COLOR",
            "circle-opacity": ["case", ["get", "waiting"], 0.35, 1.0],
            "circle-radius": ["interpolate", ["linear"], ["zoom"], 8, 7, 14, 11],
            "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2
          }
        }
        """.trimIndent(),
        """
        {
          "id": "$HAZARD_MARK_LAYER", "type": "symbol", "source": "$HAZARD_SOURCE",
          "layout": { "text-field": "!", "text-font": ["${OutdoorsStyle.FONT_BOLD}"],
                      "text-size": ["interpolate", ["linear"], ["zoom"], 8, 10, 14, 15],
                      "text-allow-overlap": true, "text-ignore-placement": true },
          "paint": { "text-color": "#212121" }
        }
        """.trimIndent(),
    )

    /** Colours of the editor's legs: routed along paths, straight by choice, and straight while waiting for routing. */
    const val EDIT_ROUTED_COLOR = "#FF6D00"
    const val EDIT_STRAIGHT_COLOR = "#7B1FA2"
    /** The line a finger is drawing (Session 15B), before it becomes waypoints. */
    const val EDIT_SKETCH_COLOR = "#1565C0"
    const val EDIT_PLACEHOLDER_COLOR = "#78909C"

    /**
     * The editor's legs (`source`: ROUTED solid; STRAIGHT and PLACEHOLDER dashed) and waypoints
     * (`n`: the number shown; `end`: start or finish, drawn larger; `selected`: the one being dragged).
     */
    private fun editorLayers() = listOf(
        trailLayer(EDIT_LEG_CASING_LAYER, EDIT_LEG_SOURCE, "\"#FFFFFF\"", "8, 4, 14, 9, 18, 14", "visible"),
        """
        {
          "id": "$EDIT_LEG_LAYER", "type": "line", "source": "$EDIT_LEG_SOURCE",
          "layout": { "line-join": "round", "line-cap": "round" },
          "paint": {
            "line-color": ["case", ["has", "color"], ["get", "color"],
              ["match", ["get", "source"], "ROUTED", "$EDIT_ROUTED_COLOR", "STRAIGHT", "$EDIT_STRAIGHT_COLOR", "SKETCH", "$EDIT_SKETCH_COLOR", "$EDIT_PLACEHOLDER_COLOR"]],
            "line-width": ["interpolate", ["linear"], ["zoom"], 8, 2, 14, 5, 18, 9]
          }
        }
        """.trimIndent(),
        """
        {
          "id": "$EDIT_POINT_LAYER", "type": "circle", "source": "$EDIT_POINT_SOURCE",
          "paint": {
            "circle-color": ["case", ["get", "warn"], "$WARNING_COLOR", ["get", "selected"], "#FFD43B", ["get", "end"], "#2E7D32", "#FFFFFF"],
            "circle-radius": ["case", ["get", "warn"], 8, ["get", "end"], 11, 9],
            "circle-stroke-color": ["case", ["get", "warn"], "#FFFFFF", ["get", "end"], "#FFFFFF", "$EDIT_ROUTED_COLOR"],
            "circle-stroke-width": 2.5
          }
        }
        """.trimIndent(),
        """
        {
          "id": "$EDIT_POINT_LABEL_LAYER", "type": "symbol", "source": "$EDIT_POINT_SOURCE",
          "layout": { "text-field": ["get", "n"], "text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 11,
                      "text-allow-overlap": true, "text-ignore-placement": true },
          "paint": { "text-color": ["case", ["get", "warn"], "#FFFFFF", ["get", "end"], "#FFFFFF", "#263238"] }
        }
        """.trimIndent(),
    )

    /** The followed line with a white casing; a feature with `dash` (the way back to the line) is dashed and thin. */
    /**
     * Your map (Session 23G): a heatmap of every hike's points far out, fading into the hikes' own lines close
     * up, where single paths can be told apart.
     */
    private fun heatLayers() = listOf(
        """
        {
          "id": "$HEAT_LAYER", "type": "heatmap", "source": "$HEAT_SOURCE", "maxzoom": 15,
          "paint": {
            "heatmap-weight": 1,
            "heatmap-intensity": ["interpolate", ["linear"], ["zoom"], 0, 0.6, 9, 1.2, 14, 2.5],
            "heatmap-radius": ["interpolate", ["linear"], ["zoom"], 0, 3, 9, 6, 14, 14],
            "heatmap-color": ["interpolate", ["linear"], ["heatmap-density"],
              0, "rgba(0,0,0,0)", 0.15, "rgba(41,98,255,0.55)", 0.4, "#00B8D4", 0.65, "#FFD600", 0.85, "#FF6D00", 1, "#D50000"],
            "heatmap-opacity": ["interpolate", ["linear"], ["zoom"], 12, 0.9, 14.5, 0]
          }
        }
        """.trimIndent(),
        """
        {
          "id": "$HEAT_LINES_LAYER", "type": "line", "source": "$HEAT_LINES_SOURCE", "minzoom": 12,
          "layout": { "line-join": "round", "line-cap": "round" },
          "paint": {
            "line-color": "$HEAT_LINE_COLOR",
            "line-width": ["interpolate", ["linear"], ["zoom"], 12, 2, 16, 4],
            "line-opacity": ["interpolate", ["linear"], ["zoom"], 12, 0, 14, 0.85]
          }
        }
        """.trimIndent(),
    )

    private fun followLayers() = listOf(
        """
        {
          "id": "$FOLLOW_LAYER-casing", "type": "line", "source": "$FOLLOW_SOURCE", "filter": ["all", ["!", ["has", "dash"]], ["!", ["has", "gap"]]],
          "layout": { "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": "#FFFFFF", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 4, 14, 9, 18, 14] }
        }
        """.trimIndent(),
        """
        {
          "id": "$FOLLOW_LAYER", "type": "line", "source": "$FOLLOW_SOURCE", "filter": ["all", ["!", ["has", "dash"]], ["!", ["has", "gap"]]],
          "layout": { "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": "$FOLLOW_COLOR", "line-opacity": 0.85, "line-width": ["interpolate", ["linear"], ["zoom"], 8, 2, 14, 5, 18, 9] }
        }
        """.trimIndent(),
        // Session 23H: a gap in a retraced track, in the line's colour but dashed: nothing was recorded there.
        """
        {
          "id": "$FOLLOW_LAYER-gap", "type": "line", "source": "$FOLLOW_SOURCE", "filter": ["has", "gap"],
          "layout": { "line-cap": "butt" },
          "paint": { "line-color": "$FOLLOW_COLOR", "line-opacity": 0.85, "line-width": ["interpolate", ["linear"], ["zoom"], 8, 2, 14, 4, 18, 7], "line-dasharray": [1.2, 1.2] }
        }
        """.trimIndent(),
        """
        {
          "id": "$FOLLOW_LAYER-dash", "type": "line", "source": "$FOLLOW_SOURCE", "filter": ["has", "dash"],
          "layout": { "line-cap": "butt" },
          "paint": { "line-color": "#C62828", "line-width": 3, "line-dasharray": [2, 1.5] }
        }
        """.trimIndent(),
    )

    /** A white halo under the whole line, then one layer per look: dash patterns can't vary by feature safely. */
    private fun historicLayers(): List<String> {
        val width = """["interpolate", ["linear"], ["zoom"], 6, 2, 12, 4, 18, 7]"""
        fun line(id: String, tiers: String, dash: String?, cap: String) = """
            {
              "id": "$id", "type": "line", "source": "$HISTORIC_SOURCE", "filter": ["in", ["get", "tier"], ["literal", [$tiers]]],
              "layout": { "line-join": "round", "line-cap": "$cap" },
              "paint": { "line-color": "$HISTORIC_COLOR", "line-width": $width${dash?.let { """, "line-dasharray": $it""" }.orEmpty()} }
            }
        """.trimIndent()
        return listOf(
            """
            {
              "id": "$HISTORIC_HALO_LAYER", "type": "line", "source": "$HISTORIC_SOURCE",
              "layout": { "line-join": "round", "line-cap": "round" },
              "paint": { "line-color": "#FFFFFF", "line-opacity": 0.7, "line-width": ["interpolate", ["linear"], ["zoom"], 6, 5, 12, 8, 18, 12] }
            }
            """.trimIndent(),
            line(HISTORIC_SOLID_LAYER, "\"verified\", \"high\"", null, "round"),
            line(HISTORIC_DASHED_LAYER, "\"reconstructed\"", "[2.5, 1.5]", "butt"),
            line(HISTORIC_DOTTED_LAYER, "\"approximate\"", "[0, 2]", "round"),
            """
            {
              "id": "$HISTORIC_THEN_LAYER", "type": "line", "source": "$HISTORIC_SOURCE", "filter": ["==", ["get", "tier"], "$HISTORIC_THEN_TIER"],
              "layout": { "line-join": "round", "line-cap": "butt" },
              "paint": { "line-color": "$HISTORIC_THEN_COLOR", "line-width": $width, "line-dasharray": [3, 1] }
            }
            """.trimIndent(),
        )
    }

    /** Circles for [MARKER_SOURCE]: each feature gives its own `color`. */
    private fun markerLayer() = """
        {
          "id": "$MARKER_LAYER", "type": "circle", "source": "$MARKER_SOURCE",
          "paint": {
            "circle-color": ["get", "color"], "circle-radius": ["interpolate", ["linear"], ["zoom"], 8, 5, 16, 8],
            "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2.5
          }
        }
    """.trimIndent()

    /** A marker's `label`, if it has one (field markers, Session 18B), beside its circle. */
    private fun markerLabelLayer() = """
        {
          "id": "$MARKER_LAYER-label", "type": "symbol", "source": "$MARKER_SOURCE", "filter": ["has", "label"],
          "layout": { "text-field": ["get", "label"], "text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 12,
                      "text-anchor": "left", "text-offset": [0.9, 0], "text-max-width": 10, "text-optional": true },
          "paint": { "text-color": "#4A148C", "text-halo-color": "#FFFFFF", "text-halo-width": 1.8 }
        }
    """.trimIndent()

    private fun trailLayer(id: String, source: String, color: String, widthStops: String, visibility: String, opacity: Double = 1.0) = """
        {
          "id": "$id", "type": "line", "source": "$source",
          "layout": { "visibility": "$visibility", "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": $color, "line-opacity": $opacity, "line-width": ["interpolate", ["linear"], ["zoom"], $widthStops] }
        }
    """.trimIndent()
}

/** Trails as a GeoJSON FeatureCollection; [colorOf] gives each line's colour as `#RRGGBB`. */
internal fun trailsGeoJson(trails: List<Trail>, colorOf: (Trail) -> String): String = buildString {
    append("""{"type":"FeatureCollection","features":[""")
    trails.filter { it.geometry.size >= 2 }.forEachIndexed { index, trail ->
        if (index > 0) append(',')
        append("""{"type":"Feature","id":""").append(jsonString(trail.id))
        append(""","properties":{"id":""").append(jsonString(trail.id))
        append(""","name":""").append(jsonString(trail.name))
        append(""","difficulty":""").append(jsonString(trail.difficulty.name))
        append(""","color":""").append(jsonString(colorOf(trail)))
        // The main line and any branches, as one MultiLineString so the trail highlights as a whole.
        append("""},"geometry":{"type":"MultiLineString","coordinates":[""")
        (listOf(trail.geometry) + trail.branches.filter { it.size >= 2 }).forEachIndexed { j, line ->
            if (j > 0) append(',')
            append('[')
            line.forEachIndexed { i, p ->
                if (i > 0) append(',')
                append('[').append(p.longitude).append(',').append(p.latitude).append(']')
            }
            append(']')
        }
        append("]}}")
    }
    append("]}")
}

internal fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { c ->
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}
