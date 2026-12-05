/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.FirePerimeter
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.time.Instant

/** GeoJSON for the fire and avalanche layers (Session 21B), from what's saved on the phone. */
internal object ConditionsGeoJson {
    fun fires(fires: List<FirePerimeter>): String = collection(fires.map { f -> feature(f.id, f.rings, emptyMap()) })

    /**
     * Avalanche zones styled for [now], following avalanche.org's display rules: a rating only between the
     * forecast's start and end; otherwise no information (no fill, black outline).
     */
    fun avalanche(zones: List<AvalancheZone>, now: Instant): String = collection(
        zones.map { z ->
            val danger = z.dangerAt(now)
            feature(
                z.id,
                z.rings,
                buildMap {
                    danger.fill?.let { put("fill", jsonString(it)) }
                    put("outline", jsonString(danger.outline))
                    put("outlineWidth", danger.outlineWidth.toString())
                },
            )
        },
    )

    private fun collection(features: List<String>) = """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""

    private fun feature(id: String, rings: List<List<GeoPoint>>, props: Map<String, String>): String = buildString {
        append("""{"type":"Feature","properties":{"id":""").append(jsonString(id))
        props.forEach { (k, v) -> append(',').append(jsonString(k)).append(':').append(v) }
        append("""},"geometry":{"type":"MultiPolygon","coordinates":[""")
        rings.forEachIndexed { i, ring ->
            if (i > 0) append(',')
            append("[[")
            ring.forEachIndexed { j, p ->
                if (j > 0) append(',')
                append('[').append(p.longitude).append(',').append(p.latitude).append(']')
            }
            append("]]")
        }
        append("]}}")
    }
}
