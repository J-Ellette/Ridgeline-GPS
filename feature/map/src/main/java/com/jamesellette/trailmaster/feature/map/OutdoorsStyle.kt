package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.UnitSystem

/**
 * The Ridgeline Outdoors cartography: MapLibre style layers for our own vector tiles
 * (tools/mapbuild/ridgeline-outdoors.yml). Session 9A's first version: clear and legible, with
 * hikers' things first. Session 9B refines it (dark and sunlight variants, icons).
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

    private const val LAND = "#F2EFE7"
    private const val WATER = "#A9D0EC"
    private const val WATER_LINE = "#6FAEDB"
    private const val WATER_TEXT = "#2F6EA3"
    private const val TEXT = "#2B2A28"
    private const val HALO = "#FFFFFF"

    /** Trail colours by SAC difficulty: the more demanding, the darker. */
    private const val TRAIL_EASY = "#A0522D"
    private const val TRAIL_MOUNTAIN = "#C0392B"
    private const val TRAIL_DEMANDING = "#7B1FA2"
    private const val TRAIL_ALPINE = "#1E1E1E"

    fun layerIds(prefix: String): List<String> = BASE_IDS.map { "$prefix-$it" } + LABEL_IDS.map { "$prefix-$it" }

    private val BASE_IDS = listOf(
        "land", "landcover", "landuse", "protected-fill", "protected-line", "water", "waterway", "waterway-intermittent", "building",
        "road-casing", "road", "track", "trail-casing", "trail", "trail-faint",
    )
    private val LABEL_IDS = listOf("water-name", "waterway-name", "road-name", "trail-name", "protected-name", "poi", "peak", "place")

    fun base(prefix: String, source: String, visibility: String): List<String> = listOf(
        """{ "id": "$prefix-land", "type": "background", "layout": { "visibility": "$visibility" }, "paint": { "background-color": "$LAND" } }""",
        fill(
            prefix, "landcover", source, "landcover", visibility,
            color = """["match", ["get", "class"], "wood", "#C7DDB5", "scrub", "#D5E3BF", "grass", "#E1EBC8", "rock", "#E2DED7",
                "ice", "#F3F8FB", "wetland", "#D2E6DF", "sand", "#EFE6C6", "#E1EBC8"]""",
        ),
        fill(
            prefix, "landuse", source, "landuse", visibility,
            color = """["match", ["get", "class"], "residential", "#ECE5DF", "commercial", "#EFE1E0", "retail", "#EFE1E0",
                "industrial", "#E8E1EA", "farmland", "#EDF0D6", "orchard", "#DDEBC8", "vineyard", "#DDEBC8",
                "cemetery", "#D9E3CF", "golf_course", "#D5EBC4", "park", "#D5EBC4", "pitch", "#D5EBC4", "#ECE5DF"]""",
            opacity = "0.8",
        ),
        fill(prefix, "protected-fill", source, "protected", visibility, color = "\"#3C8D40\"", opacity = "0.07"),
        """
        { "id": "$prefix-protected-line", "type": "line", "source": "$source", "source-layer": "protected", "minzoom": 6,
          "layout": { "visibility": "$visibility" },
          "paint": { "line-color": "#3C8D40", "line-opacity": 0.6, "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.8, 14, 2.2],
                     "line-dasharray": [3, 2] } }
        """.trimIndent(),
        fill(prefix, "water", source, "water", visibility, color = "\"$WATER\""),
        // Dash patterns can't vary per feature in MapLibre Native, so intermittent streams get their own layer.
        waterway(prefix, "waterway", source, visibility, """["!=", ["get", "intermittent"], true]""", dashes = null),
        waterway(prefix, "waterway-intermittent", source, visibility, """["==", ["get", "intermittent"], true]""", dashes = "[3, 2]"),
        fill(prefix, "building", source, "building", visibility, color = "\"#D9D1C7\""),
        """
        { "id": "$prefix-road-casing", "type": "line", "source": "$source", "source-layer": "road",
          "filter": ["!=", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "#B9B1A6", "line-width": ${roadWidth(extra = 1.5)} } }
        """.trimIndent(),
        """
        { "id": "$prefix-road", "type": "line", "source": "$source", "source-layer": "road",
          "filter": ["!=", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": ["match", ["get", "class"], "motorway", "#E9A66C", "trunk", "#F0BE77", "primary", "#F6D689",
                                    "secondary", "#FBE7A9", "#FFFFFF"],
                     "line-width": ${roadWidth(extra = 0.0)} } }
        """.trimIndent(),
        """
        { "id": "$prefix-track", "type": "line", "source": "$source", "source-layer": "road", "minzoom": 11,
          "filter": ["==", ["get", "class"], "track"],
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": { "line-color": "#8A6A45", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.8, 16, 2.5],
                     "line-dasharray": [4, 1.5] } }
        """.trimIndent(),
        // A soft halo so trails read over any land cover.
        """
        { "id": "$prefix-trail-casing", "type": "line", "source": "$source", "source-layer": "trail",
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": { "line-color": "#FFFFFF", "line-opacity": 0.7,
                     "line-width": ["interpolate", ["linear"], ["zoom"], 11, 2, 16, 5.5] } }
        """.trimIndent(),
        // Clear trails dashed; faint ones (poor visibility on the ground) dotted and lighter.
        trail(prefix, "trail", source, visibility, """["!", ["in", ["get", "visibility"], ["literal", ["bad", "horrible", "no"]]]]""", "[3, 1.5]", 1.0),
        trail(prefix, "trail-faint", source, visibility, """["in", ["get", "visibility"], ["literal", ["bad", "horrible", "no"]]]""", "[1, 2.5]", 0.65),
    )

    fun labels(prefix: String, source: String, visibility: String, units: UnitSystem): List<String> {
        val elevation = if (units == UnitSystem.IMPERIAL) {
            """["concat", ["to-string", ["round", ["*", ["get", "ele"], 3.28084]]], " ft"]"""
        } else {
            """["concat", ["to-string", ["get", "ele"]], " m"]"""
        }
        return listOf(
            text(prefix, "water-name", source, "water_name", visibility, FONT_ITALIC, WATER_TEXT, size = "12", minZoom = 10),
            """
            { "id": "$prefix-waterway-name", "type": "symbol", "source": "$source", "source-layer": "waterway", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT_ITALIC"], "text-size": 11, "text-max-angle": 30 },
              "paint": { "text-color": "$WATER_TEXT", "text-halo-color": "$HALO", "text-halo-width": 1.2 } }
            """.trimIndent(),
            """
            { "id": "$prefix-road-name", "type": "symbol", "source": "$source", "source-layer": "road", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT"], "text-size": 11 },
              "paint": { "text-color": "#4A4640", "text-halo-color": "$HALO", "text-halo-width": 1.4 } }
            """.trimIndent(),
            """
            { "id": "$prefix-trail-name", "type": "symbol", "source": "$source", "source-layer": "trail", "minzoom": 13,
              "layout": { "visibility": "$visibility", "symbol-placement": "line", "text-field": ["get", "name"],
                          "text-font": ["$FONT"], "text-size": 11.5, "symbol-spacing": 300 },
              "paint": { "text-color": "#7A2E1C", "text-halo-color": "$HALO", "text-halo-width": 1.5 } }
            """.trimIndent(),
            text(prefix, "protected-name", source, "protected_label", visibility, FONT_ITALIC, "#2E6B31", size = "12.5", minZoom = 5),
            """
            { "id": "$prefix-poi", "type": "symbol", "source": "$source", "source-layer": "poi", "minzoom": 12,
              "filter": ["!", ["in", ["get", "class"], ["literal", ["peak", "volcano", "saddle"]]]],
              "layout": { "visibility": "$visibility",
                          "text-field": ["format",
                            ["match", ["get", "class"], ["spring", "drinking_water"], "●", "waterfall", "◊", "camp_site", "▲",
                              ["shelter", "wilderness_hut", "alpine_hut"], "■", "trailhead", "◆", "viewpoint", "◎", "•"],
                            { "text-color": ["match", ["get", "class"], ["spring", "drinking_water", "waterfall"], "#1E74C6",
                                             ["camp_site", "shelter", "wilderness_hut", "alpine_hut"], "#2E7D32", "trailhead", "#B23C17",
                                             "#555049"] },
                            "\n", {}, ["coalesce", ["get", "name"], ""], { "font-scale": 0.85 }],
                          "text-font": ["$FONT_BOLD"], "text-size": 13, "text-anchor": "top", "text-offset": [0, -0.55] },
              "paint": { "text-color": "$TEXT", "text-halo-color": "$HALO", "text-halo-width": 1.4 } }
            """.trimIndent(),
            """
            { "id": "$prefix-peak", "type": "symbol", "source": "$source", "source-layer": "poi", "minzoom": 9,
              "filter": ["in", ["get", "class"], ["literal", ["peak", "volcano", "saddle"]]],
              "layout": { "visibility": "$visibility",
                          "text-field": ["format",
                            ["match", ["get", "class"], "saddle", "▽", "▲"], { "text-color": "#6B4A2E" },
                            "\n", {},
                            ["coalesce", ["get", "name"], ""], { "font-scale": 0.9 },
                            ["case", ["has", "ele"], ["concat", "\n", $elevation], ""], { "font-scale": 0.8, "text-font": ["literal", ["$FONT"]] }],
                          "text-font": ["$FONT_BOLD"], "text-size": 13, "text-anchor": "top", "text-offset": [0, -0.55] },
              "paint": { "text-color": "#3E2F22", "text-halo-color": "$HALO", "text-halo-width": 1.5 } }
            """.trimIndent(),
            """
            { "id": "$prefix-place", "type": "symbol", "source": "$source", "source-layer": "place",
              "layout": { "visibility": "$visibility", "text-field": ["get", "name"], "text-font": ["$FONT_BOLD"],
                          "text-size": ["match", ["get", "class"], "city", 16, "town", 14, "village", 12.5, 11],
                          "text-transform": ["match", ["get", "class"], ["city", "town"], "uppercase", "none"],
                          "text-letter-spacing": ["match", ["get", "class"], ["city", "town"], 0.06, 0] },
              "paint": { "text-color": "#33302B", "text-halo-color": "$HALO", "text-halo-width": 1.6 } }
            """.trimIndent(),
        )
    }

    private fun waterway(prefix: String, id: String, source: String, visibility: String, filter: String, dashes: String?) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "waterway", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-cap": "round" },
          "paint": { "line-color": "$WATER_LINE",
                     "line-width": ["interpolate", ["linear"], ["zoom"], 8, ["match", ["get", "class"], "river", 1.2, 0.4],
                                    14, ["match", ["get", "class"], "river", 3.5, 1.2], 17, ["match", ["get", "class"], "river", 7, 2.5]]
                     ${dashes?.let { ", \"line-dasharray\": $it" } ?: ""} } }
    """.trimIndent()

    private fun trail(prefix: String, id: String, source: String, visibility: String, filter: String, dashes: String, opacity: Double) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "trail", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"], "cycleway", "#2C7BB6",
                           ["match", ["get", "sac_scale"],
                             "mountain_hiking", "$TRAIL_MOUNTAIN",
                             "demanding_mountain_hiking", "$TRAIL_DEMANDING",
                             ["alpine_hiking", "demanding_alpine_hiking", "difficult_alpine_hiking"], "$TRAIL_ALPINE",
                             "$TRAIL_EASY"]],
            "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.9, 16, 2.6],
            "line-opacity": $opacity,
            "line-dasharray": $dashes } }
    """.trimIndent()

    private fun roadWidth(extra: Double) = """["interpolate", ["exponential", 1.5], ["zoom"],
        6, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 1.2, "primary", 0.8, 0.3], ${extra / 3}],
        12, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 3, ["primary", "secondary"], 2.4, "tertiary", 1.8, 1.0], ${extra / 1.5}],
        16, ["+", ["match", ["get", "class"], ["motorway", "trunk"], 10, ["primary", "secondary"], 8, "tertiary", 6, ["service", "living_street"], 3, 4.5], $extra]]"""

    private fun fill(prefix: String, id: String, source: String, layer: String, visibility: String, color: String, opacity: String = "1") = """
        { "id": "$prefix-$id", "type": "fill", "source": "$source", "source-layer": "$layer",
          "layout": { "visibility": "$visibility" }, "paint": { "fill-color": $color, "fill-opacity": $opacity } }
    """.trimIndent()

    private fun text(prefix: String, id: String, source: String, layer: String, visibility: String, font: String, color: String, size: String, minZoom: Int) = """
        { "id": "$prefix-$id", "type": "symbol", "source": "$source", "source-layer": "$layer", "minzoom": $minZoom,
          "layout": { "visibility": "$visibility", "text-field": ["get", "name"], "text-font": ["$font"], "text-size": $size,
                      "text-max-width": 8 },
          "paint": { "text-color": "$color", "text-halo-color": "$HALO", "text-halo-width": 1.4 } }
    """.trimIndent()
}
