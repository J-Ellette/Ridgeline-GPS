/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import com.jamesellette.trailmaster.core.model.AvalancheDanger
import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.FirePerimeter
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.SnotelReading
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Reading the NIFC, avalanche.org and NRCS answers (Session 21B). Pure, so it's unit-tested. */
internal object HazardParsing {
    /** WFIGS current interagency perimeters, as GeoJSON. */
    fun fires(json: JsonElement): List<FirePerimeter> =
        features(json).mapNotNull { f ->
            val p = f.obj("properties") ?: return@mapNotNull null
            val name = p.str("poly_IncidentName")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rings = rings(f["geometry"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            FirePerimeter(
                id = p.str("poly_IRWINID") ?: p.str("poly_IrwinID") ?: name,
                name = name,
                acres = p.num("attr_IncidentSize"),
                containedPercent = p.num("attr_PercentContained"),
                updated = p.num("poly_DateCurrent")?.let { Instant.ofEpochMilli(it.toLong()) },
                rings = rings,
            )
        }

    /** avalanche.org's public map layer: forecast zones with today's danger. Times are local to the zone. */
    fun avalanche(json: JsonElement): List<AvalancheZone> =
        features(json).mapNotNull { f ->
            val p = f.obj("properties") ?: return@mapNotNull null
            val rings = rings(f["geometry"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val zone = p.str("timezone")?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.of("UTC")
            fun time(key: String) = p.str(key)?.let { runCatching { LocalDateTime.parse(it).atZone(zone).toInstant() }.getOrNull() }
            AvalancheZone(
                id = (f["id"] as? JsonPrimitive)?.contentOrNull ?: p.str("name") ?: return@mapNotNull null,
                name = p.str("name") ?: return@mapNotNull null,
                center = p.str("center").orEmpty(),
                danger = AvalancheDanger.of(p.num("danger_level")?.toInt()),
                travelAdvice = p.str("travel_advice")?.trim()?.takeIf { it.isNotEmpty() },
                forecastUrl = p.str("link") ?: p.str("center_link"),
                offSeason = (p["off_season"] as? JsonPrimitive)?.contentOrNull == "true",
                validFrom = time("start_date"),
                validUntil = time("end_date"),
                rings = rings,
            )
        }

    /** An active SNOTEL station from the AWDB station list. */
    data class Station(val triplet: String, val name: String, val point: GeoPoint, val elevationFeet: Double?)

    fun stations(json: JsonElement): List<Station> =
        (json as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val lat = o.num("latitude") ?: return@mapNotNull null
            val lon = o.num("longitude") ?: return@mapNotNull null
            Station(o.str("stationTriplet") ?: return@mapNotNull null, o.str("name").orEmpty(), GeoPoint(lat, lon), o.num("elevation"))
        }

    /** The latest daily snow depth, snow water and temperature for each station in an AWDB data answer. */
    fun snotel(json: JsonElement, stations: Map<String, Station>, from: GeoPoint, fetchedAt: Instant): List<SnotelReading> =
        (json as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val station = stations[o.str("stationTriplet")] ?: return@mapNotNull null
            val latest = HashMap<String, Pair<LocalDate, Double>>()
            for (series in o["data"] as? JsonArray ?: return@mapNotNull null) {
                val s = series as? JsonObject ?: continue
                val code = s.obj("stationElement")?.str("elementCode") ?: continue
                val last = (s["values"] as? JsonArray)?.mapNotNull { v ->
                    val vo = v as? JsonObject ?: return@mapNotNull null
                    val date = vo.str("date")?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
                    vo.num("value")?.let { date to it }
                }?.maxByOrNull { it.first } ?: continue
                latest[code] = last
            }
            val date = latest.values.maxOfOrNull { it.first } ?: return@mapNotNull null
            fun on(code: String) = latest[code]?.takeIf { it.first == date }?.second
            SnotelReading(
                stationId = station.triplet,
                name = station.name,
                point = station.point,
                elevationFeet = station.elevationFeet,
                distanceMeters = com.jamesellette.trailmaster.core.model.distanceMeters(from, station.point),
                date = date,
                snowDepthInches = on("SNWD"),
                snowWaterInches = on("WTEQ"),
                temperatureF = on("TOBS"),
                fetchedAt = fetchedAt,
            )
        }

    /** Outer rings of a Polygon or MultiPolygon, as points. Holes don't matter at this scale. */
    fun rings(geometry: JsonElement?): List<List<GeoPoint>> {
        val g = geometry as? JsonObject ?: return emptyList()
        val coords = g["coordinates"] as? JsonArray ?: return emptyList()
        fun ring(e: JsonElement?): List<GeoPoint>? = (e as? JsonArray)?.mapNotNull { pt ->
            val a = pt as? JsonArray ?: return@mapNotNull null
            val lon = (a.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val lat = (a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            GeoPoint(lat, lon)
        }?.takeIf { it.size >= 3 }
        return when (g.str("type")) {
            "Polygon" -> listOfNotNull(ring(coords.firstOrNull()))
            "MultiPolygon" -> coords.mapNotNull { poly -> ring((poly as? JsonArray)?.firstOrNull()) }
            else -> emptyList()
        }
    }

    private fun features(json: JsonElement): List<JsonObject> =
        ((json as? JsonObject)?.get("features") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull
}
