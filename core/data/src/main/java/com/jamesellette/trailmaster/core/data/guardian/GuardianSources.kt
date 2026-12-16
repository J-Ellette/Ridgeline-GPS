/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.guardian

import android.content.Context
import com.jamesellette.trailmaster.core.data.hazards.HazardParsing
import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.FireHotspot
import com.jamesellette.trailmaster.core.model.FirePerimeter
import com.jamesellette.trailmaster.core.model.FloodCategory
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guardian
import com.jamesellette.trailmaster.core.model.GuardianAir
import com.jamesellette.trailmaster.core.model.GuardianArea
import com.jamesellette.trailmaster.core.model.GuardianFire
import com.jamesellette.trailmaster.core.model.GuardianFlood
import com.jamesellette.trailmaster.core.model.GuardianHotspots
import com.jamesellette.trailmaster.core.model.GuardianWarning
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Guardian's feeds (Session D03), each asked only about the area around you, so an hourly check costs
 * kilobytes, not the megabytes of the national files: NWS alerts by the zones the area covers, NIFC perimeters
 * and AirNow by the area's box, and NOAA's flood gauges (NWPS) by the same box. Satellite hotspots come only
 * as national files without a key, so they're the shared FIRMS file, fetched at most every [HOTSPOT_AGE].
 * All public and keyless; nothing about the user is sent but the area asked about.
 */
@Singleton
class GuardianSources(
    // Public for the Guardian module's own tests, which point it at a local server.
    private val client: OkHttpClient,
    private val dir: File,
    private val clock: Clock,
    private val urls: Urls,
    private val hotspotFeed: suspend () -> List<FireHotspot>,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        network: TileNetwork,
        hazards: HazardsRepository,
        clock: Clock,
    ) : this(
        network.downloadClient,
        File(context.filesDir, "guardian"),
        clock,
        Urls(),
        {
            hazards.refreshNational(setOf(HazardsRepository.National.HOTSPOTS), HOTSPOT_AGE)
            hazards.hotspots().second
        },
    )

    /** Where each feed lives; tests point them at a local server. */
    data class Urls(
        val nws: String = "https://api.weather.gov",
        val fires: String = HazardsRepository.FIRES_URL,
        val air: String = HazardsRepository.AIR_NOW_URL,
        val nwps: String = "https://api.water.noaa.gov/nwps/v1",
    )

    /** The NWS alerts of [events] for zones the area covers; flash flood polygons only where they reach it. */
    suspend fun warnings(area: GuardianArea, events: List<String>): List<GuardianWarning> = withContext(Dispatchers.IO) {
        if (events.isEmpty()) return@withContext emptyList()
        val zones = area.samples().flatMap { zonesAt(it) }.toSortedSet()
        if (zones.isEmpty()) return@withContext emptyList()
        val url = "${urls.nws}/alerts/active".toHttpUrl().newBuilder()
            .addQueryParameter("zone", zones.joinToString(","))
            .addQueryParameter("event", events.joinToString(","))
            .build()
        val json = getJson(url.toString()) ?: return@withContext emptyList()
        GuardianParsing.alerts(json)
            .filter { (alert, rings) -> rings.isEmpty() || area.reaches(rings) }
            .map { it.first }
            .filter { it.event in events }
    }

    /** The wildfires reaching the area, and every perimeter near it (prescribed burns too, to place hotspots). */
    suspend fun fires(area: GuardianArea): Pair<List<GuardianFire>, List<FirePerimeter>> = withContext(Dispatchers.IO) {
        val b = area.bounds
        val url = urls.fires.toHttpUrl().newBuilder()
            .addQueryParameter("where", "1=1")
            .addQueryParameter("geometry", String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f", b.west, b.south, b.east, b.north))
            .addQueryParameter("geometryType", "esriGeometryEnvelope")
            .addQueryParameter("inSR", "4326")
            .addQueryParameter("spatialRel", "esriSpatialRelIntersects")
            .addQueryParameter("outFields", "poly_IRWINID,poly_IncidentName,attr_IncidentSize,attr_PercentContained,poly_DateCurrent,attr_IncidentTypeCategory")
            .addQueryParameter("returnGeometry", "true")
            .addQueryParameter("maxAllowableOffset", "0.002")
            .addQueryParameter("geometryPrecision", "5")
            .addQueryParameter("outSR", "4326")
            .addQueryParameter("f", "geojson")
            .build()
        val all = HazardParsing.fires(getJson(url.toString()) ?: throw IOException("No fire perimeters"))
        all.filter { !it.prescribed && area.reaches(it.rings) }.map(::GuardianFire) to all
    }

    /** Confident satellite hotspots in the area that aren't at a mapped fire or burn ([perimeters]). */
    suspend fun hotspots(area: GuardianArea, perimeters: List<FirePerimeter>): GuardianHotspots? {
        val now = clock.instant()
        val spots = hotspotFeed()
            // An old saved file (no signal for a day) holds nothing new.
            .filter { Duration.between(it.detectedAt, now) <= Duration.ofHours(24) }
            .filter { area.contains(it.point) && Guardian.confident(it) }
            .filter { s -> perimeters.none { Guardian.distance(s.point, it.rings) <= Guardian.AT_FIRE_METERS } }
        if (spots.isEmpty()) return null
        return GuardianHotspots(spots.map(Guardian::hotspotKey), spots.maxOf { it.detectedAt })
    }

    /** The air quality category where you are, from AirNow's latest-hour contours (null: no monitors near). */
    suspend fun air(point: GeoPoint): GuardianAir? = withContext(Dispatchers.IO) {
        val url = urls.air.toHttpUrl().newBuilder()
            .addQueryParameter("where", "1=1")
            .addQueryParameter("geometry", String.format(Locale.ROOT, "%.4f,%.4f", point.longitude, point.latitude))
            .addQueryParameter("geometryType", "esriGeometryPoint")
            .addQueryParameter("inSR", "4326")
            .addQueryParameter("spatialRel", "esriSpatialRelIntersects")
            .addQueryParameter("outFields", "gridcode,Unixtime")
            .addQueryParameter("returnGeometry", "false")
            .addQueryParameter("f", "json")
            .build()
        GuardianParsing.air(getJson(url.toString()) ?: throw IOException("No air quality"))
    }

    /** NWS river gauges in the area at or above flood stage. */
    suspend fun floods(area: GuardianArea): List<GuardianFlood> = withContext(Dispatchers.IO) {
        val b = area.bounds
        val url = "${urls.nwps}/gauges".toHttpUrl().newBuilder()
            .addQueryParameter("bbox.xmin", String.format(Locale.ROOT, "%.4f", b.west))
            .addQueryParameter("bbox.ymin", String.format(Locale.ROOT, "%.4f", b.south))
            .addQueryParameter("bbox.xmax", String.format(Locale.ROOT, "%.4f", b.east))
            .addQueryParameter("bbox.ymax", String.format(Locale.ROOT, "%.4f", b.north))
            .addQueryParameter("srid", "EPSG_4326")
            .build()
        GuardianParsing.floods(getJson(url.toString()) ?: throw IOException("No gauges"))
            .filter { (_, point) -> area.contains(point) }
            .map { it.first }
    }

    /**
     * The NWS zones (forecast zone, county and fire weather zone) at [p], saved for a long while: zones change
     * rarely. Places outside the NWS's area (the sea, other countries) have none.
     */
    private fun zonesAt(p: GeoPoint): List<String> {
        // Looked up by a 0.05° cell's centre (about 5 km): the same answer for nearby places, and no exact position sent.
        val lat = Math.round(p.latitude * 20) / 20.0
        val lon = Math.round(p.longitude * 20) / 20.0
        val cell = String.format(Locale.ROOT, "%.2f_%.2f", lat, lon)
        val file = File(dir, "zones/$cell.txt")
        if (file.exists() && Duration.between(Instant.ofEpochMilli(file.lastModified()), clock.instant()) < ZONES_AGE) {
            return file.readText().split(',').filter { it.isNotBlank() }
        }
        val json = getJson(String.format(Locale.ROOT, "%s/points/%.2f,%.2f", urls.nws, lat, lon))
        val zones = json?.let(GuardianParsing::zones).orEmpty()
        file.parentFile?.mkdirs()
        file.writeText(zones.joinToString(","))
        return zones
    }

    /** The answer as JSON; null for 404 (nothing there). Other failures throw, so that feed is marked as missed. */
    private fun getJson(url: String): JsonElement? {
        val request = Request.Builder().url(url).header("Accept", "application/geo+json, application/json").build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("${response.code} from ${url.substringBefore('?')}")
            return Json.parseToJsonElement(response.body?.string() ?: throw IOException("Empty answer"))
        }
    }

    companion object {
        /** FIRMS files change a few times a day; checking more often than this costs data for nothing. */
        val HOTSPOT_AGE: Duration = Duration.ofHours(3)
        private val ZONES_AGE: Duration = Duration.ofDays(90)
    }
}

/** Reading Guardian's answers (Session D03). Pure, so it's unit-tested. */
internal object GuardianParsing {
    /** The zone IDs from an NWS /points answer. */
    fun zones(json: JsonElement): List<String> {
        val p = (json as? JsonObject)?.obj("properties") ?: return emptyList()
        return listOf("forecastZone", "county", "fireWeatherZone")
            .mapNotNull { p.str(it)?.substringAfterLast('/')?.takeIf { id -> id.matches(Regex("[A-Z]{2}[CZ]\\d{3}")) } }
            .distinct()
    }

    /** NWS alerts in force (not cancelled, not tests), each with its polygon's rings if it has one. */
    fun alerts(json: JsonElement): List<Pair<GuardianWarning, List<List<GeoPoint>>>> =
        ((json as? JsonObject)?.get("features") as? JsonArray).orEmpty().mapNotNull { e ->
            val f = e as? JsonObject ?: return@mapNotNull null
            val p = f.obj("properties") ?: return@mapNotNull null
            if (p.str("status") != "Actual" || p.str("messageType") == "Cancel") return@mapNotNull null
            val id = p.str("id") ?: return@mapNotNull null
            val event = p.str("event") ?: return@mapNotNull null
            fun time(key: String) = p.str(key)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            GuardianWarning(
                id = id,
                event = event,
                headline = p.str("headline"),
                areaDescription = p.str("areaDesc"),
                ends = time("ends") ?: time("expires"),
                references = (p["references"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("identifier") },
            ) to HazardParsing.rings(f["geometry"])
        }.distinctBy { it.first.id }

    /** AirNow's contour at a point (ArcGIS JSON): the category and the hour it's for. */
    fun air(json: JsonElement): GuardianAir? {
        val features = ((json as? JsonObject)?.get("features") as? JsonArray).orEmpty()
        return features.mapNotNull { e ->
            val a = (e as? JsonObject)?.obj("attributes") ?: return@mapNotNull null
            val category = AqiCategory.of(a.num("gridcode")?.toInt()) ?: return@mapNotNull null
            GuardianAir(category, a.num("Unixtime")?.let { Instant.ofEpochSecond(it.toLong()) })
        }.maxByOrNull { it.category.code }
    }

    /** NWPS gauges whose latest observation is at or above flood stage, with where they are. */
    fun floods(json: JsonElement): List<Pair<GuardianFlood, GeoPoint>> =
        ((json as? JsonObject)?.get("gauges") as? JsonArray).orEmpty().mapNotNull { e ->
            val g = e as? JsonObject ?: return@mapNotNull null
            val observed = g.obj("status")?.obj("observed") ?: return@mapNotNull null
            val category = FloodCategory.of(observed.str("floodCategory")) ?: return@mapNotNull null
            val lat = g.num("latitude") ?: return@mapNotNull null
            val lon = g.num("longitude") ?: return@mapNotNull null
            val id = g.str("lid") ?: return@mapNotNull null
            val stage = observed.num("primary")?.takeIf { it > -999 && observed.str("primaryUnit") == "ft" }
            GuardianFlood(
                gaugeId = id,
                name = g.str("name")?.trim().orEmpty().ifEmpty { id },
                category = category,
                stageFeet = stage,
                observedAt = observed.str("validTime")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            ) to GeoPoint(lat, lon)
        }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull
}
