package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.Trail

/**
 * The map style: every layer in [MapLayers] is built in, hidden, and the layer switcher only
 * changes visibility. Hidden layers fetch no tiles, and switching never reloads the style.
 */
internal object MapStyle {
    const val TRAILS_SOURCE = "trails"
    const val TRAILS_CASING_LAYER = "trails-casing"
    const val TRAILS_LAYER = "trails-line"

    const val MAX_ZOOM = 19.0
    const val MIN_ZOOM = 2.0

    /** Contiguous US, shown before we know where the user is. */
    const val DEFAULT_LAT = 39.5
    const val DEFAULT_LON = -98.35
    const val DEFAULT_ZOOM = 3.5
    const val LOCATION_ZOOM = 14.0

    /** The style layer ids that draw [layer], bottom to top. */
    fun styleLayerIds(layer: MapLayer): List<String> =
        if (layer.bands.isEmpty()) listOf(TRAILS_CASING_LAYER, TRAILS_LAYER) else layer.bands.indices.map { "${layer.id}-$it" }

    fun json(backgroundColor: String, casingColor: String, layers: List<MapLayer> = MapLayers.all): String {
        val sources = buildList {
            layers.forEach { layer ->
                layer.bands.forEachIndexed { i, band ->
                    add(
                        """
                        "${layer.id}-$i": {
                          "type": "raster",
                          "tiles": [${jsonString(band.url)}],
                          "tileSize": ${band.tileSize},
                          "minzoom": ${band.minZoom},
                          "maxzoom": ${band.maxZoom},
                          "attribution": ${jsonString(layer.attribution)}
                        }
                        """.trimIndent(),
                    )
                }
            }
            add(""""$TRAILS_SOURCE": { "type": "geojson", "data": { "type": "FeatureCollection", "features": [] } }""")
        }
        val styleLayers = buildList {
            add("""{ "id": "background", "type": "background", "paint": { "background-color": "$backgroundColor" } }""")
            layers.forEach { layer ->
                if (layer.bands.isEmpty()) {
                    add(trailLayer(TRAILS_CASING_LAYER, casingColor.let { "\"$it\"" }, "8, 3, 14, 7, 18, 12"))
                    add(trailLayer(TRAILS_LAYER, """["get", "color"]""", "8, 1.5, 14, 4, 18, 8"))
                } else {
                    layer.bands.forEachIndexed { i, band ->
                        val minZoom = if (band.showFromZoom > 0) """, "minzoom": ${band.showFromZoom}""" else ""
                        val maxZoom = band.showUntilZoom?.let { """, "maxzoom": $it""" } ?: ""
                        add(
                            """{ "id": "${layer.id}-$i", "type": "raster", "source": "${layer.id}-$i"$minZoom$maxZoom, """ +
                                """"layout": { "visibility": "none" }, "paint": { "raster-opacity": ${layer.opacity} } }""",
                        )
                    }
                }
            }
        }
        return """{ "version": 8, "sources": { ${sources.joinToString(",")} }, "layers": [ ${styleLayers.joinToString(",")} ] }"""
    }

    private fun trailLayer(id: String, color: String, widthStops: String) = """
        {
          "id": "$id", "type": "line", "source": "$TRAILS_SOURCE",
          "layout": { "visibility": "none", "line-join": "round", "line-cap": "round" },
          "paint": { "line-color": $color, "line-width": ["interpolate", ["linear"], ["zoom"], $widthStops] }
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
        append("""},"geometry":{"type":"LineString","coordinates":[""")
        trail.geometry.forEachIndexed { i, p ->
            if (i > 0) append(',')
            append('[').append(p.longitude).append(',').append(p.latitude).append(']')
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
