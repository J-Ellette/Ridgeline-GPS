/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.UnitSystem

/**
 * Colours and weights for one look of the Outdoors map. [LIGHT] is the everyday map, [DARK] keeps
 * the screen dim at night, and [SUNLIGHT] (the app's high-contrast setting) is for reading in glare:
 * black text, stronger colours, wider trails, firmer contours.
 */
internal data class OutdoorsPalette(
    val land: String,
    val wood: String, val scrub: String, val grass: String, val rock: String, val ice: String, val wetland: String, val sand: String,
    val residential: String, val commercial: String, val industrial: String, val farmland: String, val greenUse: String,
    val landuseOpacity: Double,
    val hillshadeShadow: String, val hillshadeHighlight: String, val hillshadeAccent: String, val hillshadeStrength: Double,
    val contour: String, val contourOpacity: Double, val contourIndex: String, val contourIndexOpacity: Double, val contourText: String,
    val protected: String, val protectedFillOpacity: Double,
    val water: String, val waterLine: String, val waterText: String,
    val building: String,
    val roadCasing: String, val motorway: String, val trunk: String, val primary: String, val secondary: String, val minorRoad: String,
    val track: String,
    val trailHalo: String, val trailHaloOpacity: Double,
    val trailEasy: String, val trailMountain: String, val trailDemanding: String, val trailAlpine: String, val cycleway: String,
    val trailWidth: Double,
    val routeNational: String, val routeRegional: String, val routeLocal: String, val routeOpacity: Double,
    val text: String, val roadText: String, val trailText: String, val parkText: String, val peakText: String, val halo: String,
    val waterPoi: String, val campPoi: String, val trailheadPoi: String, val otherPoi: String, val peakMark: String,
) {
    companion object {
        val LIGHT = OutdoorsPalette(
            land = "#F2EFE7",
            wood = "#C7DDB5", scrub = "#D5E3BF", grass = "#E1EBC8", rock = "#E2DED7", ice = "#F3F8FB", wetland = "#D2E6DF", sand = "#EFE6C6",
            residential = "#ECE5DF", commercial = "#EFE1E0", industrial = "#E8E1EA", farmland = "#EDF0D6", greenUse = "#D5EBC4",
            landuseOpacity = 0.8,
            hillshadeShadow = "#5B4B3A", hillshadeHighlight = "#FFFDF5", hillshadeAccent = "#6E5E4C", hillshadeStrength = 1.0,
            contour = "#A27E5A", contourOpacity = 0.45, contourIndex = "#93704D", contourIndexOpacity = 0.7, contourText = "#7D5C3C",
            protected = "#3C8D40", protectedFillOpacity = 0.07,
            water = "#A9D0EC", waterLine = "#6FAEDB", waterText = "#2F6EA3",
            building = "#D9D1C7",
            roadCasing = "#B9B1A6", motorway = "#E9A66C", trunk = "#F0BE77", primary = "#F6D689", secondary = "#FBE7A9", minorRoad = "#FFFFFF",
            track = "#8A6A45",
            trailHalo = "#FFFFFF", trailHaloOpacity = 0.7,
            trailEasy = "#A0522D", trailMountain = "#C0392B", trailDemanding = "#7B1FA2", trailAlpine = "#1E1E1E", cycleway = "#2C7BB6",
            trailWidth = 1.0,
            routeNational = "#E8590C", routeRegional = "#D6336C", routeLocal = "#E0A100", routeOpacity = 0.35,
            text = "#2B2A28", roadText = "#4A4640", trailText = "#7A2E1C", parkText = "#2E6B31", peakText = "#3E2F22", halo = "#FFFFFF",
            waterPoi = "#1E74C6", campPoi = "#2E7D32", trailheadPoi = "#B23C17", otherPoi = "#555049", peakMark = "#6B4A2E",
        )

        val DARK = OutdoorsPalette(
            land = "#1F2421",
            wood = "#243A2A", scrub = "#2A3A2C", grass = "#2C3A2B", rock = "#3A3834", ice = "#3C4650", wetland = "#24383A", sand = "#3D3A2C",
            residential = "#2A2A2A", commercial = "#302A2A", industrial = "#2C2A30", farmland = "#2C3226", greenUse = "#253A29",
            landuseOpacity = 0.8,
            hillshadeShadow = "#000000", hillshadeHighlight = "#5A6658", hillshadeAccent = "#0C0F0C", hillshadeStrength = 0.9,
            contour = "#8C7A62", contourOpacity = 0.4, contourIndex = "#A38E72", contourIndexOpacity = 0.6, contourText = "#B8A386",
            protected = "#6FBF73", protectedFillOpacity = 0.06,
            water = "#1F3A52", waterLine = "#3D74A0", waterText = "#8EC1EA",
            building = "#34312D",
            roadCasing = "#141414", motorway = "#9A6A3E", trunk = "#8F7040", primary = "#7E7048", secondary = "#5E5A48", minorRoad = "#4A4844",
            track = "#A88A62",
            trailHalo = "#000000", trailHaloOpacity = 0.5,
            trailEasy = "#E0915A", trailMountain = "#F06A55", trailDemanding = "#CE93D8", trailAlpine = "#ECECEC", cycleway = "#6CB4EE",
            trailWidth = 1.0,
            routeNational = "#FF922B", routeRegional = "#F783AC", routeLocal = "#FCC419", routeOpacity = 0.3,
            text = "#E6E2DA", roadText = "#C9C3B8", trailText = "#F2B394", parkText = "#9FD8A2", peakText = "#EDE0CC", halo = "#101410",
            waterPoi = "#6CB4EE", campPoi = "#81C784", trailheadPoi = "#FF8A65", otherPoi = "#BDB6AA", peakMark = "#D7B98F",
        )

        val SUNLIGHT = LIGHT.copy(
            land = "#FFFFFF",
            wood = "#B4D69C", scrub = "#C5DCA8", grass = "#D3E6B0",
            hillshadeStrength = 1.2,
            contour = "#7A5530", contourOpacity = 0.7, contourIndex = "#5E3F1E", contourIndexOpacity = 0.95, contourText = "#4A2F14",
            protected = "#1B6B1F", protectedFillOpacity = 0.09,
            water = "#7FB8E6", waterLine = "#2F7FC1", waterText = "#0B4A85",
            roadCasing = "#6E665C",
            trailEasy = "#8B3A10", trailMountain = "#B00000", trailDemanding = "#6A00A8", trailAlpine = "#000000", cycleway = "#0B5CA8",
            trailWidth = 1.5,
            routeNational = "#D9480F", routeRegional = "#A61E4D", routeLocal = "#C78A00", routeOpacity = 0.45,
            text = "#000000", roadText = "#1A1A1A", trailText = "#5A1800", parkText = "#0E4A12", peakText = "#000000",
            waterPoi = "#0B5CA8", campPoi = "#1B5E20", trailheadPoi = "#9A2A00", otherPoi = "#222222", peakMark = "#3E2410",
        )

        /**
         * The Winter map (Session 21C): snow-white ground, cool blue relief, and summer trails muted so ski
         * runs and winter trails stand out.
         */
        val WINTER_LIGHT = LIGHT.copy(
            land = "#F8FAFC",
            wood = "#D2DDD6", scrub = "#E3EAE6", grass = "#F4F7F9", rock = "#E6E9EE", ice = "#FFFFFF", wetland = "#E4EEF2", sand = "#F1F0EA",
            residential = "#ECECEE", commercial = "#EEE9EA", industrial = "#EAE8EE", farmland = "#F4F6F7", greenUse = "#E6EEE8",
            hillshadeShadow = "#2E3F5C", hillshadeHighlight = "#FFFFFF", hillshadeAccent = "#40537A", hillshadeStrength = 1.15,
            contour = "#7F95AE", contourOpacity = 0.45, contourIndex = "#6A819C", contourIndexOpacity = 0.7, contourText = "#4F6582",
            water = "#BFD9EE", waterLine = "#8DB8DD",
            trailEasy = "#9A8F86", trailMountain = "#9A8F86", trailDemanding = "#9A8F86", trailAlpine = "#7D746D",
            trailHaloOpacity = 0.4, trailWidth = 0.8, routeOpacity = 0.2,
            trailText = "#6F655E",
        )

        val WINTER_DARK = DARK.copy(
            land = "#1C2129",
            wood = "#25302D", scrub = "#262E31", grass = "#222830", rock = "#2C3038", ice = "#3A4452", wetland = "#22303A", sand = "#2E2E2C",
            hillshadeShadow = "#000000", hillshadeHighlight = "#6F7F99", hillshadeAccent = "#0A0E16",
            contour = "#7F93AD", contourIndex = "#98ABC4", contourText = "#AFC2DA",
            trailEasy = "#8E857D", trailMountain = "#8E857D", trailDemanding = "#8E857D", trailAlpine = "#A59C94",
            trailHaloOpacity = 0.3, trailWidth = 0.8, routeOpacity = 0.2,
            trailText = "#B5ABA2",
        )

        val WINTER_SUNLIGHT = WINTER_LIGHT.copy(
            land = "#FFFFFF",
            hillshadeStrength = 1.3,
            contour = "#4F6A8A", contourOpacity = 0.7, contourIndex = "#344E6E", contourIndexOpacity = 0.95, contourText = "#1F3550",
            trailEasy = "#6E645C", trailMountain = "#6E645C", trailDemanding = "#6E645C", trailAlpine = "#4A423C", trailWidth = 1.1,
            text = "#000000", roadText = "#1A1A1A", trailText = "#3E3630", parkText = "#0E4A12", peakText = "#000000",
        )

        fun of(dark: Boolean, highContrast: Boolean): OutdoorsPalette = when {
            highContrast && !dark -> SUNLIGHT
            dark -> DARK
            else -> LIGHT
        }

        /** The Winter map's look to go with [p], one of [LIGHT], [DARK] or [SUNLIGHT]. */
        fun winter(p: OutdoorsPalette): OutdoorsPalette = when (p) {
            DARK -> WINTER_DARK
            SUNLIGHT -> WINTER_SUNLIGHT
            else -> WINTER_LIGHT
        }
    }
}

/**
 * The Ridgeline Outdoors cartography: MapLibre style layers for our own vector tiles
 * (tools/mapbuild/ridgeline-outdoors.yml), relief and contours from elevation.
 *
 * [base] draws below the overlays; [labels] draw on top of everything so they stay readable.
 */
internal object OutdoorsStyle {
    const val FONT = "Noto Sans Regular"
    const val FONT_BOLD = "Noto Sans Bold"
    const val FONT_ITALIC = "Noto Sans Italic"

    /**
     * Glyphs come from the app's assets through MapHttp, so labels work offline. Only the Latin and
     * symbol ranges are bundled (assets/glyphs), so every marker below is a shape from U+25A0–25FF.
     */
    const val GLYPHS_URL = "https://glyphs.ridgeline.invalid/{fontstack}/{range}.pbf"

    /** Contour tiles traced on the phone from elevation (see ContourTileInterceptor), in the user's units. */
    fun contourTiles(units: UnitSystem) =
        "https://contours.ridgeline.invalid/${if (units == UnitSystem.IMPERIAL) "ft" else "m"}/{z}/{x}/{y}.mvt"

    fun layerIds(prefix: String): List<String> = BASE_IDS.map { "$prefix-$it" } + LABEL_IDS.map { "$prefix-$it" }

    private val BASE_IDS = listOf(
        "land", "landcover", "landuse", "hillshade", "contour", "contour-index", "protected-fill", "protected-line",
        "water", "waterway", "waterway-intermittent", "building",
        "road-casing", "road", "track", "route", "trail-casing", "trail", "trail-faint",
    )
    private val LABEL_IDS = listOf(
        "contour-label", "water-name", "waterway-name", "road-name", "route-name", "trail-name", "protected-name", "poi", "peak", "place",
    )

    fun base(
        prefix: String,
        source: String,
        demSource: String,
        contourSource: String,
        visibility: String,
        p: OutdoorsPalette = OutdoorsPalette.LIGHT,
    ): List<String> = listOf(
        """{ "id": "$prefix-land", "type": "background", "layout": { "visibility": "$visibility" }, "paint": { "background-color": "${p.land}" } }""",
        fill(
            prefix, "landcover", source, "landcover", visibility,
            color = """["match", ["get", "class"], "wood", "${p.wood}", "scrub", "${p.scrub}", "grass", "${p.grass}", "rock", "${p.rock}",
                "ice", "${p.ice}", "wetland", "${p.wetland}", "sand", "${p.sand}", "${p.grass}"]""",
        ),
        fill(
            prefix, "landuse", source, "landuse", visibility,
            color = """["match", ["get", "class"], "residential", "${p.residential}", ["commercial", "retail"], "${p.commercial}",
                "industrial", "${p.industrial}", "farmland", "${p.farmland}",
                ["orchard", "vineyard", "cemetery", "golf_course", "park", "pitch"], "${p.greenUse}", "${p.residential}"]""",
            opacity = p.landuseOpacity.toString(),
        ),
        // Relief from elevation, drawn by the map itself: sharper than raster hillshade and works offline.
        """
        { "id": "$prefix-hillshade", "type": "hillshade", "source": "$demSource",
          "layout": { "visibility": "$visibility" },
          "paint": { "hillshade-exaggeration": ["interpolate", ["linear"], ["zoom"], 8, ${0.55 * p.hillshadeStrength}, 14, ${0.4 * p.hillshadeStrength}],
                     "hillshade-shadow-color": "${p.hillshadeShadow}", "hillshade-highlight-color": "${p.hillshadeHighlight}",
                     "hillshade-accent-color": "${p.hillshadeAccent}", "hillshade-illumination-direction": 315 } }
        """.trimIndent(),
        contour(prefix, "contour", contourSource, visibility, """["!=", ["get", "idx"], true]""", p.contour, p.contourOpacity, 0.4, 0.9),
        contour(prefix, "contour-index", contourSource, visibility, """["==", ["get", "idx"], true]""", p.contourIndex, p.contourIndexOpacity, 0.8, 1.6),
        fill(prefix, "protected-fill", source, "protected", visibility, color = "\"${p.protected}\"", opacity = p.protectedFillOpacity.toString()),
        """
        { "id": "$prefix-protected-line", "type": "line", "source": "$source", "source-layer": "protected", "minzoom": 6,
          "layout": { "visibility": "$visibility" },
          "paint": { "line-color": "${p.protected}", "line-opacity": 0.6, "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.8, 14, 2.2],
                     "line-dasharray": [3, 2] } }
        """.trimIndent(),
        fill(prefix, "water", source, "water", visibility, color = "\"${p.water}\""),
        // Dash patterns can't vary per feature in MapLibre Native, so intermittent streams get their own layer.
        waterway(prefix, "waterway", source, visibility, """["!=", ["get", "intermittent"], true]""", dashes = null, p),
        waterway(prefix, "waterway-intermittent", source, visibility, """["==", ["get", "intermittent"], true]""", dashes = "[3, 2]", p),
        fill(prefix, "building", source, "building", visibility, color = "\"${p.building}\""),
        """
        { "id": "$prefix-road-casing", "type": "line", "source": "$source", "source-layer": "road",
          "filter": ["!=", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "${p.roadCasing}", "line-width": ${roadWidth(extra = 1.5)} } }
        """.trimIndent(),
        """
        { "id": "$prefix-road", "type": "line", "source": "$source", "source-layer": "road",
          "filter": ["!=", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": ["match", ["get", "class"], "motorway", "${p.motorway}", "trunk", "${p.trunk}", "primary", "${p.primary}",
                                    "secondary", "${p.secondary}", "${p.minorRoad}"],
                     "line-width": ${roadWidth(extra = 0.0)} } }
        """.trimIndent(),
        """
        { "id": "$prefix-track", "type": "line", "source": "$source", "source-layer": "road", "minzoom": 11,
          "filter": ["==", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": { "line-color": "${p.track}", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.8, 16, 2.5],
                     "line-dasharray": [4, 1.5] } }
        """.trimIndent(),
        // Waymarked hiking routes (OSM route relations): a wide translucent band under the trail line,
        // coloured by network, so a long route reads as one line from far out.
        """
        { "id": "$prefix-route", "type": "line", "source": "$source", "source-layer": "route", "minzoom": 5,
          "layout": { "visibility": "$visibility", "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": ${routeColor(p)}, "line-opacity": ${p.routeOpacity},
                     "line-width": ["interpolate", ["linear"], ["zoom"], 5, 1.5, 10, 3.5, 16, 9] } }
        """.trimIndent(),
        // A soft halo so trails read over any land cover.
        """
        { "id": "$prefix-trail-casing", "type": "line", "source": "$source", "source-layer": "trail",
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": { "line-color": "${p.trailHalo}", "line-opacity": ${p.trailHaloOpacity},
                     "line-width": ["interpolate", ["linear"], ["zoom"], 11, ${2 * p.trailWidth}, 16, ${5.5 * p.trailWidth}] } }
        """.trimIndent(),
        // Clear trails dashed; faint ones (poor visibility on the ground) dotted and lighter.
        trail(prefix, "trail", source, visibility, """["!", ["in", ["get", "visibility"], ["literal", ["bad", "horrible", "no"]]]]""", "[3, 1.5]", 1.0, p),
        trail(prefix, "trail-faint", source, visibility, """["in", ["get", "visibility"], ["literal", ["bad", "horrible", "no"]]]""", "[1, 2.5]", 0.65, p),
    )

    fun labels(
        prefix: String,
        source: String,
        contourSource: String,
        visibility: String,
        units: UnitSystem,
        p: OutdoorsPalette = OutdoorsPalette.LIGHT,
    ): List<String> {
        val elevation = if (units == UnitSystem.IMPERIAL) {
            """["concat", ["to-string", ["round", ["*", ["get", "ele"], 3.28084]]], " ft"]"""
        } else {
            """["concat", ["to-string", ["get", "ele"]], " m"]"""
        }
        return listOf(
            // Elevations on index lines, written along the contour.
            """
            { "id": "$prefix-contour-label", "type": "symbol", "source": "$contourSource", "source-layer": "contour", "minzoom": 12,
              "filter": ["==", ["get", "idx"], true],
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["to-string", ["get", "ele"]],
                          "text-font": ["$FONT"], "text-size": 10, "symbol-spacing": 350, "text-max-angle": 25 },
              "paint": { "text-color": "${p.contourText}", "text-halo-color": "${p.land}", "text-halo-width": 1.4 } }
            """.trimIndent(),
            text(prefix, "water-name", source, "water_name", visibility, FONT_ITALIC, p.waterText, p.halo, size = "12", minZoom = 10),
            """
            { "id": "$prefix-waterway-name", "type": "symbol", "source": "$source", "source-layer": "waterway", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT_ITALIC"], "text-size": 11, "text-max-angle": 30 },
              "paint": { "text-color": "${p.waterText}", "text-halo-color": "${p.halo}", "text-halo-width": 1.2 } }
            """.trimIndent(),
            """
            { "id": "$prefix-road-name", "type": "symbol", "source": "$source", "source-layer": "road", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT"], "text-size": 11 },
              "paint": { "text-color": "${p.roadText}", "text-halo-color": "${p.halo}", "text-halo-width": 1.4 } }
            """.trimIndent(),
            // Route names while zoomed out; trail names take over from zoom 13.
            """
            { "id": "$prefix-route-name", "type": "symbol", "source": "$source", "source-layer": "route", "minzoom": 8, "maxzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["coalesce", ["get", "name"], ["get", "ref"], ""],
                          "text-font": ["$FONT_BOLD"], "text-size": 11, "symbol-spacing": 500, "text-max-angle": 30 },
              "paint": { "text-color": ${routeColor(p)}, "text-halo-color": "${p.halo}", "text-halo-width": 1.6 } }
            """.trimIndent(),
            """
            { "id": "$prefix-trail-name", "type": "symbol", "source": "$source", "source-layer": "trail", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT"], "text-size": 11.5, "symbol-spacing": 300 },
              "paint": { "text-color": "${p.trailText}", "text-halo-color": "${p.halo}", "text-halo-width": 1.5 } }
            """.trimIndent(),
            text(prefix, "protected-name", source, "protected_label", visibility, FONT_ITALIC, p.parkText, p.halo, size = "12.5", minZoom = 5),
            """
            { "id": "$prefix-poi", "type": "symbol", "source": "$source", "source-layer": "poi", "minzoom": 12,
              "filter": ["!", ["in", ["get", "class"], ["literal", ["peak", "volcano", "saddle"]]]],
              "layout": { "visibility": "$visibility",
                          "text-field": ["format",
                            ["match", ["get", "class"], ["spring", "drinking_water"], "●", "waterfall", "◊", "camp_site", "▲",
                              ["shelter", "wilderness_hut", "alpine_hut"], "■", "trailhead", "◆", "viewpoint", "◎", "•"],
                            { "text-color": ["match", ["get", "class"], ["spring", "drinking_water", "waterfall"], "${p.waterPoi}",
                                             ["camp_site", "shelter", "wilderness_hut", "alpine_hut"], "${p.campPoi}", "trailhead", "${p.trailheadPoi}",
                                             "${p.otherPoi}"] },
                            "\n", {}, ["coalesce", ["get", "name"], ""], { "font-scale": 0.85 }],
                          "text-font": ["$FONT_BOLD"], "text-size": 13, "text-anchor": "top", "text-offset": [0, -0.55] },
              "paint": { "text-color": "${p.text}", "text-halo-color": "${p.halo}", "text-halo-width": 1.4 } }
            """.trimIndent(),
            """
            { "id": "$prefix-peak", "type": "symbol", "source": "$source", "source-layer": "poi", "minzoom": 9,
              "filter": ["in", ["get", "class"], ["literal", ["peak", "volcano", "saddle"]]],
              "layout": { "visibility": "$visibility",
                          "text-field": ["format",
                            ["match", ["get", "class"], "saddle", "▽", "▲"], { "text-color": "${p.peakMark}" },
                            "\n", {},
                            ["coalesce", ["get", "name"], ""], { "font-scale": 0.9 },
                            ["case", ["has", "ele"], ["concat", "\n", $elevation], ""], { "font-scale": 0.8, "text-font": ["literal", ["$FONT"]] }],
                          "text-font": ["$FONT_BOLD"], "text-size": 13, "text-anchor": "top", "text-offset": [0, -0.55] },
              "paint": { "text-color": "${p.peakText}", "text-halo-color": "${p.halo}", "text-halo-width": 1.5 } }
            """.trimIndent(),
            """
            { "id": "$prefix-place", "type": "symbol", "source": "$source", "source-layer": "place",
              "layout": { "visibility": "$visibility", "text-field": ["get", "name"], "text-font": ["$FONT_BOLD"],
                          "text-size": ["match", ["get", "class"], "city", 16, "town", 14, "village", 12.5, 11],
                          "text-transform": ["match", ["get", "class"], ["city", "town"], "uppercase", "none"],
                          "text-letter-spacing": ["match", ["get", "class"], ["city", "town"], 0.06, 0] },
              "paint": { "text-color": "${p.text}", "text-halo-color": "${p.halo}", "text-halo-width": 1.6 } }
            """.trimIndent(),
        )
    }

    private fun contour(prefix: String, id: String, source: String, visibility: String, filter: String, color: String, opacity: Double, w11: Double, w16: Double) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "contour", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": { "line-color": "$color", "line-opacity": $opacity, "line-width": ["interpolate", ["linear"], ["zoom"], 11, $w11, 16, $w16] } }
    """.trimIndent()

    private fun waterway(prefix: String, id: String, source: String, visibility: String, filter: String, dashes: String?, p: OutdoorsPalette) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "waterway", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-cap": "round" },
          "paint": { "line-color": "${p.waterLine}",
                     "line-width": ["interpolate", ["linear"], ["zoom"], 8, ["match", ["get", "class"], "river", 1.2, 0.4],
                                    14, ["match", ["get", "class"], "river", 3.5, 1.2], 17, ["match", ["get", "class"], "river", 7, 2.5]]
                     ${dashes?.let { ", \"line-dasharray\": $it" } ?: ""} } }
    """.trimIndent()

    private fun trail(prefix: String, id: String, source: String, visibility: String, filter: String, dashes: String, opacity: Double, p: OutdoorsPalette) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "trail", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"], "cycleway", "${p.cycleway}",
                           ["match", ["get", "sac_scale"],
                             "mountain_hiking", "${p.trailMountain}",
                             "demanding_mountain_hiking", "${p.trailDemanding}",
                             ["alpine_hiking", "demanding_alpine_hiking", "difficult_alpine_hiking"], "${p.trailAlpine}",
                             "${p.trailEasy}"]],
            "line-width": ["interpolate", ["linear"], ["zoom"], 11, ${0.9 * p.trailWidth}, 16, ${2.6 * p.trailWidth}],
            "line-opacity": $opacity,
            "line-dasharray": $dashes } }
    """.trimIndent()

    private fun routeColor(p: OutdoorsPalette) =
        """["match", ["get", "network"], "national", "${p.routeNational}", "regional", "${p.routeRegional}", "${p.routeLocal}"]"""

    private fun roadWidth(extra: Double) = """["interpolate", ["exponential", 1.5], ["zoom"],
        6, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 1.2, "primary", 0.8, 0.3], ${extra / 3}],
        12, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 3, ["primary", "secondary"], 2.4, "tertiary", 1.8, 1.0], ${extra / 1.5}],
        16, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 10, ["primary", "secondary"], 8, "tertiary", 6, ["service", "living_street"], 3, 4.5], $extra]]"""

    private fun fill(prefix: String, id: String, source: String, layer: String, visibility: String, color: String, opacity: String = "1") = """
        { "id": "$prefix-$id", "type": "fill", "source": "$source", "source-layer": "$layer",
          "layout": { "visibility": "$visibility" }, "paint": { "fill-color": $color, "fill-opacity": $opacity } }
    """.trimIndent()

    private fun text(
        prefix: String, id: String, source: String, layer: String, visibility: String,
        font: String, color: String, halo: String, size: String, minZoom: Int,
    ) = """
        { "id": "$prefix-$id", "type": "symbol", "source": "$source", "source-layer": "$layer", "minzoom": $minZoom,
          "layout": { "visibility": "$visibility", "text-field": ["get", "name"], "text-font": ["$font"], "text-size": $size,
                      "text-max-width": 8 },
          "paint": { "text-color": "$color", "text-halo-color": "$halo", "text-halo-width": 1.4 } }
    """.trimIndent()
}
