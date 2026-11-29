package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.Trail

/**
 * The Session 5 map: USGS topo raster base with our trail overlay on top.
 * Session 6 replaces the fixed base with a layer registry.
 */
internal object MapStyle {
    const val TOPO_SOURCE = "usgs-topo"
    const val TRAILS_SOURCE = "trails"
    const val TRAILS_CASING_LAYER = "trails-casing"
    const val TRAILS_LAYER = "trails-line"

    /** USGS The National Map topo basemap. Cached tiles stop at zoom 16; MapLibre overzooms beyond. */
    const val TOPO_TILES = "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile/{z}/{y}/{x}"
    const val TOPO_MAX_ZOOM = 16

    const val MAX_ZOOM = 19.0
    const val MIN_ZOOM = 2.0

    /** Contiguous US, shown before we know where the user is. */
    const val DEFAULT_LAT = 39.5
    const val DEFAULT_LON = -98.35
    const val DEFAULT_ZOOM = 3.5
    const val LOCATION_ZOOM = 14.0

    fun json(backgroundColor: String, casingColor: String): String = """
        {
          "version": 8,
          "sources": {
            "$TOPO_SOURCE": {
              "type": "raster",
              "tiles": ["$TOPO_TILES"],
              "tileSize": 256,
              "minzoom": 0,
              "maxzoom": $TOPO_MAX_ZOOM,
              "attribution": "USGS The National Map"
            },
            "$TRAILS_SOURCE": {
              "type": "geojson",
              "data": { "type": "FeatureCollection", "features": [] }
            }
          },
          "layers": [
            { "id": "background", "type": "background", "paint": { "background-color": "$backgroundColor" } },
            { "id": "topo", "type": "raster", "source": "$TOPO_SOURCE" },
            {
              "id": "$TRAILS_CASING_LAYER", "type": "line", "source": "$TRAILS_SOURCE",
              "layout": { "line-join": "round", "line-cap": "round" },
              "paint": {
                "line-color": "$casingColor",
                "line-width": ["interpolate", ["linear"], ["zoom"], 8, 3, 14, 7, 18, 12]
              }
            },
            {
              "id": "$TRAILS_LAYER", "type": "line", "source": "$TRAILS_SOURCE",
              "layout": { "line-join": "round", "line-cap": "round" },
              "paint": {
                "line-color": ["get", "color"],
                "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.5, 14, 4, 18, 8]
              }
            }
          ]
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

private fun jsonString(value: String): String = buildString {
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
