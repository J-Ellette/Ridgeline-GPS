/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.ResupplyTown
import com.jamesellette.trailmaster.core.model.RouteAlternate
import com.jamesellette.trailmaster.core.model.TownService
import com.jamesellette.trailmaster.core.model.TrailMiles
import org.json.JSONObject

/**
 * A long-distance route's trail miles, alternates and resupply towns (Session 17C), stored as the routes
 * file's JSON and read here. Anything missing or malformed is left out rather than failing the route.
 */
object LongDistanceExtras {
    private fun root(json: String?): JSONObject? = json?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** The route's Wikipedia summary, {"title", "summary"} (Session D06). */
    fun wikipedia(json: String?): com.jamesellette.trailmaster.core.model.WikiSummary? = runCatching {
        val w = root(json)?.optJSONObject("wikipedia") ?: return null
        com.jamesellette.trailmaster.core.model.WikiSummary.of(w.optString("title"), w.optString("summary"))
    }.getOrNull()

    fun miles(json: String?): TrailMiles? = runCatching {
        val m = root(json)?.optJSONObject("miles") ?: return null
        val a = m.getJSONArray("anchors")
        val anchors = (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getDouble(0) to it.getDouble(1) } }.sortedBy { it.first }
        if (anchors.size < 2) null else TrailMiles(anchors, m.optBoolean("approximate", true), m.optString("credit").takeIf { it.isNotBlank() })
    }.getOrNull()

    fun alternates(json: String?): List<RouteAlternate> = runCatching {
        val a = root(json)?.optJSONArray("alternates") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                RouteAlternate(
                    trailId = o.getString("trail_id"),
                    name = o.getString("name"),
                    lengthMeters = o.getDouble("length_m"),
                    fromMeters = o.getDouble("from_m"),
                    toMeters = o.getDouble("to_m"),
                    geometry = PolylineCodec.decode(o.getString("geometry")),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun towns(json: String?): List<ResupplyTown> = runCatching {
        val a = root(json)?.optJSONArray("towns") ?: return emptyList()
        (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                val s = o.getJSONObject("services")
                val services = s.keys().asSequence().mapNotNull { key ->
                    val category = PoiCategory.entries.firstOrNull { it.name == key } ?: return@mapNotNull null
                    val v = s.getJSONObject(key)
                    service(v, category)
                }.sortedBy { TownService.rank(it.category) }.toList()
                val extra = o.optJSONArray("extras")?.let { a ->
                    (0 until a.length()).mapNotNull { i ->
                        val v = a.optJSONObject(i) ?: return@mapNotNull null
                        val category = PoiCategory.entries.firstOrNull { it.name == v.optString("category") } ?: return@mapNotNull null
                        runCatching { service(v, category) }.getOrNull()
                    }
                }.orEmpty()
                ResupplyTown(
                    id = o.getString("poi"),
                    name = o.getString("name"),
                    point = GeoPoint(o.getDouble("lat"), o.getDouble("lon")),
                    alongMeters = o.getDouble("along_m"),
                    offMeters = o.getDouble("off_m"),
                    services = services,
                    extraServices = extra,
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun service(v: JSONObject, category: PoiCategory): TownService {
        val details = v.optJSONObject("details")?.let { d ->
            d.keys().asSequence().mapNotNull { k -> d.optString(k).takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
        }.orEmpty()
        return TownService(category, v.optString("name"), GeoPoint(v.getDouble("lat"), v.getDouble("lon")), v.getDouble("m"), details)
    }
}
