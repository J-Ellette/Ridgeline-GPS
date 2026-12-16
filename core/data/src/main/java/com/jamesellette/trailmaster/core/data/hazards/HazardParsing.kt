/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import com.jamesellette.trailmaster.core.model.AirForecast
import com.jamesellette.trailmaster.core.model.AqiArea
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.AvalancheDanger
import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.FireHotspot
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

/** Reading the NIFC, avalanche.org and NRCS answers (Session 21B), and FIRMS and AirNow (21D). Pure, so it's unit-tested. */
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
                category = p.str("attr_IncidentTypeCategory")?.trim()?.takeIf { it.isNotEmpty() },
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

    /**
     * NASA FIRMS active fire text files (Session 21D), VIIRS or MODIS: columns found by name, since the two
     * differ. Times are UTC (`acq_date`, `acq_time` as HHMM).
     */
    fun hotspots(csv: String): List<FireHotspot> {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        val header = lines.firstOrNull()?.split(',')?.map { it.trim() } ?: return emptyList()
        fun col(name: String) = header.indexOf(name)
        val lat = col("latitude"); val lon = col("longitude"); val date = col("acq_date"); val time = col("acq_time")
        val sat = col("satellite"); val conf = col("confidence"); val frp = col("frp")
        if (lat < 0 || lon < 0 || date < 0 || time < 0) return emptyList()
        return lines.drop(1).mapNotNull { line ->
            val c = line.split(',')
            val at = runCatching {
                val hhmm = c[time].trim().padStart(4, '0')
                LocalDateTime.of(LocalDate.parse(c[date].trim()), java.time.LocalTime.of(hhmm.take(2).toInt(), hhmm.drop(2).toInt()))
                    .atZone(java.time.ZoneOffset.UTC).toInstant()
            }.getOrNull() ?: return@mapNotNull null
            FireHotspot(
                point = GeoPoint(c.getOrNull(lat)?.toDoubleOrNull() ?: return@mapNotNull null, c.getOrNull(lon)?.toDoubleOrNull() ?: return@mapNotNull null),
                detectedAt = at,
                satellite = satelliteName(c.getOrNull(sat)?.trim()),
                confidence = c.getOrNull(conf)?.trim()?.takeIf { it.isNotEmpty() },
                frpMw = c.getOrNull(frp)?.toDoubleOrNull(),
            )
        }
    }

    private fun satelliteName(code: String?): String = when (code) {
        "N", "1" -> "Suomi NPP"
        "N20" -> "NOAA-20"
        "N21" -> "NOAA-21"
        "T", "Terra" -> "Terra"
        "A", "Aqua" -> "Aqua"
        else -> code.orEmpty()
    }

    /** AirNow's latest-hour AQI contours (EPA's public layer), as GeoJSON: `gridcode` is the category. */
    fun airAreas(json: JsonElement): List<AqiArea> =
        features(json).mapNotNull { f ->
            val p = f.obj("properties") ?: return@mapNotNull null
            val category = AqiCategory.of(p.num("gridcode")?.toInt()) ?: return@mapNotNull null
            val rings = rings(f["geometry"]).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AqiArea(category, p.num("Unixtime")?.let { Instant.ofEpochSecond(it.toLong()) }, rings)
        }

    /**
     * AirNow's forecast layer (EPA's public layer), as GeoJSON for one day: each reporting area's worst
     * category and the pollutant behind it. Only the areas whose polygon holds a point of [line].
     */
    fun airForecasts(json: JsonElement, date: LocalDate, line: List<GeoPoint>): List<AirForecast> =
        features(json).mapNotNull { f ->
            val p = f.obj("properties") ?: return@mapNotNull null
            val rings = rings(f["geometry"])
            if (line.isNotEmpty() && line.none { pt -> rings.any { com.jamesellette.trailmaster.core.model.Hazards.inside(it, pt) } }) return@mapNotNull null
            val category = AqiCategory.named(p.str("MaxAQICat"))
            val pollutant = POLLUTANTS.firstOrNull { (key, _) -> category != null && AqiCategory.named(p.str(key)) == category }?.second
            AirForecast(
                area = p.str("RAName")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                agency = p.str("RAAgency")?.trim().orEmpty(),
                date = date,
                category = category,
                pollutant = pollutant,
                actionDay = p.str("ActionDay")?.trim().let { it == "1" || it.equals("true", ignoreCase = true) || it.equals("yes", ignoreCase = true) },
            )
        }.distinctBy { it.area }

    private val POLLUTANTS = listOf("PM25AQICat" to "PM2.5", "O3AQICat" to "Ozone", "PM10AQICat" to "PM10", "NO2AQICat" to "NO2", "COAQICat" to "CO")

    /** When each layer of an ArcGIS feature service last changed (`layers?f=json`), by layer id. */
    fun layerEdits(json: JsonElement): Map<Int, Instant> =
        ((json as? JsonObject)?.get("layers") as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = o.num("id")?.toInt() ?: return@mapNotNull null
            val at = o.obj("editingInfo")?.let { it.num("dataLastEditDate") ?: it.num("lastEditDate") } ?: return@mapNotNull null
            id to Instant.ofEpochMilli(at.toLong())
        }.toMap()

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
