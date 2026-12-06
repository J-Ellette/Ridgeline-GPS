/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

/**
 * The Winter map's own layers (Session 21C), drawn over the Outdoors cartography in its winter palette
 * from the same tiles (tools/mapbuild/ridgeline-outdoors.yml: `winter_area`, `piste`, `aerialway`,
 * `winter_poi`).
 *
 * Downhill runs use North American trail-sign colours (green easy, blue intermediate, black advanced and
 * expert, orange for extreme and freeride terrain); runs lit for night skiing get a yellow glow. Nordic
 * trails are teal, solid where groomed and dashed where not; skitour, snowshoe, sled and fat-bike routes
 * each have their own colour and dash (MapLibre Native can't vary dashes by feature, so each is a layer).
 */
internal object WinterStyle {
    /** The Trails overlay's lines on the Winter map: an olive no ski run or winter route uses. */
    const val HIKING_TRAIL = "#857200"

    /** Colours for one look of the Winter map. */
    data class Colors(
        val areaFill: String, val areaLine: String, val areaText: String,
        val easy: String, val intermediate: String, val advanced: String, val extreme: String,
        val lit: String,
        val nordic: String, val skitour: String, val snowshoe: String, val sled: String, val fatbike: String, val other: String,
        val lift: String, val halo: String,
        val liftStation: String, val warmingHut: String, val yurt: String, val snoPark: String, val skiRental: String,
    )

    val LIGHT = Colors(
        areaFill = "#9EC5EA", areaLine = "#3F78B5", areaText = "#1D4F86",
        easy = "#2E9E44", intermediate = "#1565C0", advanced = "#111111", extreme = "#E65100",
        lit = "#FFD54F",
        nordic = "#00838F", skitour = "#AD1457", snowshoe = "#6A1B9A", sled = "#EF6C00", fatbike = "#795548", other = "#607D8B",
        lift = "#263238", halo = "#FFFFFF",
        liftStation = "#263238", warmingHut = "#C62828", yurt = "#8D6E63", snoPark = "#1565C0", skiRental = "#00838F",
    )

    /** At night: black runs and lifts turn near-white so they show on the dark ground. */
    val DARK = LIGHT.copy(
        areaFill = "#3F6A94", areaLine = "#8AB8E6", areaText = "#B3D4F5",
        easy = "#5CCB6E", intermediate = "#64A8F0", advanced = "#ECEFF1", extreme = "#FF9E40",
        nordic = "#4DD0E1", skitour = "#F48FB1", snowshoe = "#CE93D8", sled = "#FFB74D", fatbike = "#BCAAA4", other = "#B0BEC5",
        lift = "#ECEFF1", halo = "#101418",
        liftStation = "#ECEFF1", warmingHut = "#FF8A80", yurt = "#D7CCC8", snoPark = "#90CAF9", skiRental = "#80DEEA",
    )

    fun colorsFor(p: OutdoorsPalette): Colors = if (p == OutdoorsPalette.WINTER_DARK) DARK else LIGHT

    private val BASE_IDS = listOf(
        "ski-area-fill", "ski-area-line", "piste-area", "piste-lit",
        "piste-downhill", "piste-extreme", "nordic-groomed", "nordic-ungroomed",
        "skitour", "snowshoe", "sled", "fatbike", "piste-other", "lift", "lift-ticks",
    )
    private val LABEL_IDS = listOf("ski-area-name", "piste-name", "lift-name", "winter-poi")

    fun layerIds(prefix: String): List<String> = BASE_IDS.map { "$prefix-$it" } + LABEL_IDS.map { "$prefix-$it" }

    /** Groomed for classic, skating or both. */
    private const val GROOMED = """["in", ["get", "grooming"], ["literal", ["classic", "skating", "classic+skating", "classic;skating", "skating;classic", "skating+classic"]]]"""

    private fun type(t: String) = """["==", ["get", "type"], "$t"]"""
    /** Lines, not the glades and bowls mapped as areas. */
    private const val LINE = """["!=", ["get", "area"], true]"""

    private fun downhillColor(c: Colors) =
        """["match", ["get", "difficulty"], ["novice", "easy"], "${c.easy}", "intermediate", "${c.intermediate}",
            ["extreme", "freeride"], "${c.extreme}", "${c.advanced}"]"""

    fun base(prefix: String, source: String, visibility: String, c: Colors): List<String> = listOf(
        """
        { "id": "$prefix-ski-area-fill", "type": "fill", "source": "$source", "source-layer": "winter_area",
          "layout": { "visibility": "$visibility" }, "paint": { "fill-color": "${c.areaFill}", "fill-opacity": 0.18 } }
        """.trimIndent(),
        """
        { "id": "$prefix-ski-area-line", "type": "line", "source": "$source", "source-layer": "winter_area",
          "layout": { "visibility": "$visibility" },
          "paint": { "line-color": "${c.areaLine}", "line-opacity": 0.7, "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.8, 14, 2],
                     "line-dasharray": [4, 2] } }
        """.trimIndent(),
        // Glades and bowls mapped as areas, tinted by difficulty.
        """
        { "id": "$prefix-piste-area", "type": "fill", "source": "$source", "source-layer": "piste",
          "filter": ["all", ["==", ["get", "area"], true], ${type("downhill")}],
          "layout": { "visibility": "$visibility" }, "paint": { "fill-color": ${downhillColor(c)}, "fill-opacity": 0.15 } }
        """.trimIndent(),
        // Night skiing: a wide soft glow under lit runs and trails.
        """
        { "id": "$prefix-piste-lit", "type": "line", "source": "$source", "source-layer": "piste",
          "filter": ["all", $LINE, ["==", ["get", "lit"], true]],
          "layout": { "visibility": "$visibility", "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": "${c.lit}", "line-opacity": 0.75, "line-blur": 2,
                     "line-width": ["interpolate", ["linear"], ["zoom"], 11, 5, 16, 14] } }
        """.trimIndent(),
        pisteLine(prefix, "piste-downhill", source, visibility, """["all", $LINE, ${type("downhill")}, ["!", ["in", ["get", "difficulty"], ["literal", ["extreme", "freeride"]]]]]""",
            downhillColor(c), width = 1.0, dashes = null),
        // Extreme and freeride terrain: orange and dashed, so it never reads as an ordinary run.
        pisteLine(prefix, "piste-extreme", source, visibility, """["all", $LINE, ${type("downhill")}, ["in", ["get", "difficulty"], ["literal", ["extreme", "freeride"]]]]""",
            "\"${c.extreme}\"", width = 1.0, dashes = "[3, 1.5]"),
        pisteLine(prefix, "nordic-groomed", source, visibility, """["all", $LINE, ${type("nordic")}, $GROOMED]""", "\"${c.nordic}\"", width = 0.9, dashes = null),
        pisteLine(prefix, "nordic-ungroomed", source, visibility, """["all", $LINE, ${type("nordic")}, ["!", $GROOMED]]""", "\"${c.nordic}\"", width = 0.8, dashes = "[3, 2]"),
        pisteLine(prefix, "skitour", source, visibility, """["all", $LINE, ${type("skitour")}]""", "\"${c.skitour}\"", width = 0.8, dashes = "[4, 2]"),
        pisteLine(prefix, "snowshoe", source, visibility, """["all", $LINE, ${type("snowshoe")}]""", "\"${c.snowshoe}\"", width = 0.8, dashes = "[1, 1.6]"),
        pisteLine(prefix, "sled", source, visibility, """["all", $LINE, ["in", ["get", "type"], ["literal", ["sled", "snow_park"]]]]""", "\"${c.sled}\"", width = 0.9, dashes = "[2.5, 1.5]"),
        pisteLine(prefix, "fatbike", source, visibility, """["all", $LINE, ${type("fatbike")}]""", "\"${c.fatbike}\"", width = 0.7, dashes = "[5, 2]"),
        pisteLine(prefix, "piste-other", source, visibility, """["all", $LINE, ${type("other")}]""", "\"${c.other}\"", width = 0.6, dashes = "[2, 2]"),
        // Lifts: a thin line with cross ticks (a wide line drawn in very short dashes).
        """
        { "id": "$prefix-lift", "type": "line", "source": "$source", "source-layer": "aerialway",
          "layout": { "visibility": "$visibility" },
          "paint": { "line-color": "${c.lift}", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.8, 16, 2] } }
        """.trimIndent(),
        """
        { "id": "$prefix-lift-ticks", "type": "line", "source": "$source", "source-layer": "aerialway", "minzoom": 13,
          "layout": { "visibility": "$visibility" },
          "paint": { "line-color": "${c.lift}", "line-width": ["interpolate", ["linear"], ["zoom"], 13, 5, 16, 8], "line-dasharray": [0.2, 6] } }
        """.trimIndent(),
    )

    fun labels(prefix: String, source: String, visibility: String, p: OutdoorsPalette, c: Colors): List<String> = listOf(
        """
        { "id": "$prefix-ski-area-name", "type": "symbol", "source": "$source", "source-layer": "winter_area_label", "minzoom": 8,
          "layout": { "visibility": "$visibility", "text-field": ["get", "name"], "text-font": ["${OutdoorsStyle.FONT_BOLD}"],
                      "text-size": ["interpolate", ["linear"], ["zoom"], 8, 11, 13, 14], "text-transform": "uppercase",
                      "text-letter-spacing": 0.05, "text-max-width": 8 },
          "paint": { "text-color": "${c.areaText}", "text-halo-color": "${c.halo}", "text-halo-width": 1.6 } }
        """.trimIndent(),
        // Run and trail names in their line's colour; groomed Nordic trails say how.
        """
        { "id": "$prefix-piste-name", "type": "symbol", "source": "$source", "source-layer": "piste", "minzoom": 13,
          "filter": $LINE,
          "layout": { "visibility": "$visibility", "symbol-placement": "line", "symbol-spacing": 300, "text-max-angle": 30,
                      "text-field": ["coalesce", ["get", "name"], ["get", "ref"], ""], "text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 11 },
          "paint": { "text-color": ["match", ["get", "type"], "downhill", ${downhillColor(c)}, "nordic", "${c.nordic}", "skitour", "${c.skitour}",
                                    "snowshoe", "${c.snowshoe}", ["sled", "snow_park"], "${c.sled}", "fatbike", "${c.fatbike}", "${c.other}"],
                     "text-halo-color": "${c.halo}", "text-halo-width": 1.6 } }
        """.trimIndent(),
        """
        { "id": "$prefix-lift-name", "type": "symbol", "source": "$source", "source-layer": "aerialway", "minzoom": 13,
          "layout": { "visibility": "$visibility", "symbol-placement": "line", "symbol-spacing": 400, "text-max-angle": 20,
                      "text-field": ["coalesce", ["get", "name"], ""], "text-font": ["${OutdoorsStyle.FONT_ITALIC}"], "text-size": 10.5,
                      "text-offset": [0, -0.9] },
          "paint": { "text-color": "${c.lift}", "text-halo-color": "${c.halo}", "text-halo-width": 1.5 } }
        """.trimIndent(),
        // Shapes from U+25A0–25FF, the only symbols the bundled glyphs have.
        """
        { "id": "$prefix-winter-poi", "type": "symbol", "source": "$source", "source-layer": "winter_poi", "minzoom": 12,
          "filter": ["any", ["!=", ["get", "class"], "lift_station"], [">=", ["zoom"], 14]],
          "layout": { "visibility": "$visibility",
                      "text-field": ["format",
                        ["match", ["get", "class"], "lift_station", "▪", "warming_hut", "■", "yurt", "◉", "sno_park", "▣", "◆"],
                        { "text-color": ["match", ["get", "class"], "lift_station", "${c.liftStation}", "warming_hut", "${c.warmingHut}",
                                         "yurt", "${c.yurt}", "sno_park", "${c.snoPark}", "${c.skiRental}"] },
                        "\n", {}, ["case", ["==", ["get", "class"], "lift_station"], "", ["coalesce", ["get", "name"], ""]], { "font-scale": 0.85 }],
                      "text-font": ["${OutdoorsStyle.FONT_BOLD}"], "text-size": 13, "text-anchor": "top", "text-offset": [0, -0.55],
                      "text-max-width": 8 },
          "paint": { "text-color": "${p.text}", "text-halo-color": "${p.halo}", "text-halo-width": 1.4 } }
        """.trimIndent(),
    )

    private fun pisteLine(prefix: String, id: String, source: String, visibility: String, filter: String, color: String, width: Double, dashes: String?) = """
        { "id": "$prefix-$id", "type": "line", "source": "$source", "source-layer": "piste", "filter": $filter,
          "layout": { "visibility": "$visibility", "line-join": "round"${if (dashes == null) ", \"line-cap\": \"round\"" else ""} },
          "paint": { "line-color": $color,
                     "line-width": ["interpolate", ["linear"], ["zoom"], 11, ${1.2 * width}, 14, ${2.6 * width}, 17, ${5 * width}]
                     ${dashes?.let { ", \"line-dasharray\": $it" } ?: ""} } }
    """.trimIndent()
}
