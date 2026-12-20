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
import com.jamesellette.trailmaster.core.model.GuardianQuake
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.model.GuardianWarning
import com.jamesellette.trailmaster.core.model.GuardianSettings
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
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
        val points: String = "https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WFIGS_Incident_Locations_Current/FeatureServer/0/query",
        val week: String = "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_week.geojson",
        val quakes: String = "https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/all_hour.geojson",
        val levels: String = "https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/API_SIT209_gacc_plevel/FeatureServer/0/query",
        val regions: String = "https://services.arcgis.com/XG15cJAlne2vxtgt/arcgis/rest/services/National_GACC_Boundaries_Preparedness_Levels_view/FeatureServer/0/query",
        val localOverrides: Map<String, String> = emptyMap(),
        val oregon: String = "https://services.arcgis.com/uUvqNMGPm7axC2dD/arcgis/rest/services/Fire_Evacuation_Areas_Public/FeatureServer/0/query",
        val california: String = "https://services.arcgis.com/BLN4oKB0N1YSgvY8/arcgis/rest/services/CA_EVACUATIONS_CalOESHosted_view/FeatureServer/0/query",
    )

    /** The NWS alerts of [events] for zones the area covers; flash flood polygons only where they reach it. */
    suspend fun warnings(area: GuardianArea, events: List<String>, previous: Set<String> = emptySet()): WarningResult = withContext(Dispatchers.IO) {
        if (events.isEmpty()) return@withContext WarningResult(emptyList(), false)
        // A cold zone cache can need 17 calls. Keep concurrency low, tolerate a missing cell
        // and leave failed cells uncached so the next hourly check tries them again.
        val cells = area.samples().chunked(3).flatMap { batch ->
            batch.map { sample ->
                async {
                    try { zonesAt(sample) } catch (e: IOException) { null }
                }
            }.awaitAll()
        }
        val zones = cells.filterNotNull().flatten().toSortedSet()
        if (zones.isEmpty()) throw IOException("No NWS zones for the watch area")
        val url = "${urls.nws}/alerts/active".toHttpUrl().newBuilder()
            .addQueryParameter("zone", zones.joinToString(","))
            .addQueryParameter("event", events.joinToString(","))
            .build()
        val json = collection(url.toString())
        val now = clock.instant()
        val alerts = GuardianParsing.alerts(json, area)
            .filter { (alert, hasGeometry) ->
                val civil = alert.event in GuardianSettings.CIVIL_EVENTS
                val live = alert.ends?.isAfter(now) != false && alert.expires?.isAfter(now) != false
                val local = hasGeometry || !civil || alert.zones.any { it in zones }
                live && local && (!civil || (alert.expires != null && !alert.issuer.isNullOrBlank()))
            }
            .map { it.first }
            .filter { it.event in events }
        // A missing active message may have expired, moved out of range or been withdrawn.
        // Only accept an explicit Actual/Cancel referencing a warning this phone saw.
        val missing = previous - alerts.flatMap { it.references + it.id }.toSet()
        var incomplete = cells.any { it == null }
        val cancellations = if (missing.isEmpty()) emptyList() else try {
            val cancellationsUrl = "${urls.nws}/alerts".toHttpUrl().newBuilder()
                .addQueryParameter("zone", zones.joinToString(","))
                .addQueryParameter("message_type", "cancel")
                .addQueryParameter("start", now.minus(Duration.ofDays(1)).toString())
                .addQueryParameter("limit", "100").build()
            GuardianParsing.alerts(collection(cancellationsUrl.toString()), area, cancellationsOnly = true)
                .map { it.first }.filter { alert -> alert.references.any { it in missing } }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            incomplete = true
            emptyList()
        }
        WarningResult(alerts, incomplete, cancellations, zones)
    }

    /** Tide pages use the public section geometry, independent of the personal watch area. */
    suspend fun coastalAlerts(lines: List<List<GeoPoint>>): WarningResult = withContext(Dispatchers.IO) {
        val samples = lines.filter { it.isNotEmpty() }.flatMap { line ->
            listOf(line.first(), line[line.size / 2], line.last())
        }.distinct()
        val alerts = mutableListOf<GuardianWarning>()
        var incomplete = samples.isEmpty()
        for (point in samples) {
            try {
                val url = "${urls.nws}/alerts/active".toHttpUrl().newBuilder()
                    .addQueryParameter("point", String.format(Locale.ROOT, "%.5f,%.5f", point.latitude, point.longitude))
                    .addQueryParameter("event", GuardianSettings.TSUNAMI_EVENTS.joinToString(","))
                    .build()
                val now = clock.instant()
                GuardianParsing.alerts(collection(url.toString()), GuardianArea(point, 0.0))
                    .map { it.first }.filterTo(alerts) {
                        it.event in GuardianSettings.TSUNAMI_EVENTS && it.expires?.isAfter(now) == true &&
                            it.ends?.isAfter(now) != false
                    }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                incomplete = true
            }
        }
        WarningResult(alerts.distinctBy { it.id }.sortedBy { it.event != "Tsunami Warning" }, incomplete)
    }

    // X7. Fail closed on ArcGIS error bodies, incomplete pages and missing feeds.
    private fun collection(url: String): JsonObject {
        val root = getJson(url) as? JsonObject ?: throw IOException("Missing feed")
        if (root["features"] !is JsonArray || "error" in root || root["exceededTransferLimit"].toString() == "true" ||
            (root["properties"] as? JsonObject)?.get("exceededTransferLimit").toString() == "true" ||
            (root["pagination"] as? JsonObject)?.get("next") is JsonPrimitive
        ) throw IOException("Incomplete feed")
        return root
    }

    private fun nearby(url: String, area: GuardianArea, where: String, fields: String): JsonObject {
        val b = area.bounds
        return collection(url.toHttpUrl().newBuilder()
            .addQueryParameter("where", where)
            .addQueryParameter("geometry", String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f", b.west, b.south, b.east, b.north))
            .addQueryParameter("geometryType", "esriGeometryEnvelope")
            .addQueryParameter("inSR", "4326")
            .addQueryParameter("spatialRel", "esriSpatialRelIntersects")
            .addQueryParameter("outFields", fields)
            .addQueryParameter("returnGeometry", "true")
            .addQueryParameter("geometryPrecision", "5")
            .addQueryParameter("outSR", "4326")
            .addQueryParameter("f", "geojson").build().toString())
    }

    data class Preparedness(val national: Int, val region: String?, val regional: Int?)

    /** FEMA supplies the GACC boundary only. Both levels come from the same NIFC SIT/209 snapshot. */
    suspend fun preparedness(area: GuardianArea): Preparedness = withContext(Dispatchers.IO) {
        fun rows(url: String, fields: String, locate: Boolean): List<JsonObject> {
            val builder = url.toHttpUrl().newBuilder().addQueryParameter("where", "1=1")
                .addQueryParameter("outFields", fields).addQueryParameter("returnGeometry", "false")
                .addQueryParameter("f", "json")
            if (locate) builder
                .addQueryParameter("geometry", String.format(Locale.ROOT, "%.2f,%.2f", area.center.longitude, area.center.latitude))
                .addQueryParameter("geometryType", "esriGeometryPoint").addQueryParameter("inSR", "4326")
                .addQueryParameter("spatialRel", "esriSpatialRelIntersects")
            return (collection(builder.build().toString())["features"] as JsonArray).map {
                (it as JsonObject)["attributes"] as JsonObject
            }
        }
        fun JsonObject.field(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.level() = field("GACC_LEVEL")?.toIntOrNull()?.takeIf { it in 1..5 }
        val levels = rows(urls.levels, "GACC_ABBR,GACC_LEVEL,GACC_NAME_ALT", false)
        val national = levels.singleOrNull { it.field("GACC_ABBR") == "NICC" }?.level()
            ?: throw IOException("No national preparedness level")
        val code = try {
            rows(urls.regions, "GACCAbbrev", true).singleOrNull()?.field("GACCAbbrev")
        } catch (e: IOException) { null }
        val regional = code?.let { id -> levels.singleOrNull { it.field("GACC_ABBR") == id } }
        Preparedness(national, regional?.field("GACC_NAME_ALT") ?: code, regional?.level())
    }

    data class Event(
        val id: String, val point: GeoPoint, val magnitude: Double, val depth: Double?,
        val occurred: Instant, val tsunami: Boolean, val pager: String?, val place: String?,
    ) {
        val url get() = "https://earthquake.usgs.gov/earthquakes/eventpage/$id"
    }

    data class Week(val generated: Instant, val events: List<Event>) {
        // IDs are restricted to USGS identifier characters by the parser. Keep text out of map JSON.
        fun geoJson() = events.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { e ->
            """{"type":"Feature","geometry":{"type":"Point","coordinates":[${e.point.longitude},${e.point.latitude}]},"properties":{"id":"${e.id}","mag":${e.magnitude}}}"""
        }
    }

    private val weekLock = kotlinx.coroutines.sync.Mutex()

    /** Opt-in map layer only. The hourly Guardian worker never downloads the global week. */
    suspend fun earthquakeWeek(refresh: Boolean): Week? = withContext(Dispatchers.IO) {
        weekLock.withLock {
            val file = File(dir, "usgs-week.json")
            val now = clock.instant()
            fun read(root: JsonObject): Week {
                val stamp = ((root["metadata"] as? JsonObject)?.get("generated") as? JsonPrimitive)?.doubleOrNull
                    ?: throw IOException("No USGS generation time")
                val generated = Instant.ofEpochMilli(stamp.toLong())
                if (generated > now.plusSeconds(300)) throw IOException("Future USGS snapshot")
                val events = GuardianParsing.events(root, now, Duration.ofDays(7)).filter { it.magnitude >= 2.5 }
                return Week(generated, events.sortedBy { it.magnitude })
            }
            val old = runCatching { read(Json.parseToJsonElement(file.readText()) as JsonObject) }.getOrNull()
            if (!refresh || (old != null && old.generated > now.minusSeconds(900))) return@withLock old
            try {
                val json = collection(urls.week)
                val fresh = read(json)
                if (old != null && fresh.generated <= old.generated) return@withLock old
                dir.mkdirs()
                val part = File(dir, "usgs-week.part")
                part.writeText(json.toString())
                java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                fresh
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) { old }
        }
    }

    suspend fun earthquakes(area: GuardianArea) = withContext(Dispatchers.IO) {
        GuardianParsing.quakes(collection(urls.quakes), area, clock.instant())
    }

    suspend fun points(area: GuardianArea) = withContext(Dispatchers.IO) {
        // Current Incidents exposes ActiveFireCandidate and IncidentSize, not IsValid or DailyAcres.
        val json = nearby(urls.points, area,
            "IncidentTypeCategory='WF' AND ActiveFireCandidate=1 AND FireOutDateTime IS NULL",
            "IrwinID,IncidentName,IncidentTypeCategory,ActiveFireCandidate,FireOutDateTime,IncidentSize,DiscoveryAcres,PercentContained,FireDiscoveryDateTime")
        GuardianParsing.points(json, area, clock.instant())
    }

    data class WarningResult(
        val alerts: List<GuardianWarning>,
        val incomplete: Boolean,
        val cancellations: List<GuardianWarning> = emptyList(),
        val zones: Set<String> = emptySet(),
        val queried: Boolean = true,
    )

    suspend fun localWarnings(feed: LocalFeed, area: GuardianArea) = withContext(Dispatchers.IO) {
        if (!feed.nearby(area)) return@withContext WarningResult(emptyList(), false, queried = false)
        val json = nearby(urls.localOverrides[feed.key] ?: feed.query, area, feed.fields.where, feed.fields.columns)
        GuardianParsing.localWarnings(feed, json, area, clock.instant())
    }

    // Oregon OEM public operational layer. Request only public incident fields.
    suspend fun oregon(area: GuardianArea) = withContext(Dispatchers.IO) {
        val b = area.bounds
        if (b.east < -124.8 || b.west > -116.4 || b.north < 41.98 || b.south > 46.4)
            return@withContext WarningResult(emptyList(), false, queried = false)
        val json = nearby(urls.oregon, area, "1=1",
            "GlobalID,County,Evac_Area_Name,Fire_Name,Fire_Evacuation_Level,HazardType,last_edited_date")
        GuardianParsing.oregon(json, area, clock.instant())
    }

    suspend fun california(area: GuardianArea) = withContext(Dispatchers.IO) {
        val b = area.bounds
        if (b.east < -124.5 || b.west > -114.1 || b.south > 42.01 || b.north < 32.5) return@withContext WarningResult(emptyList(), false, queried = false)
        val json = nearby(urls.california, area, "1=1",
            "COUNTY,ZONE_ID,ZONE_NAME,STATUS,CRITICAL_INFO,PUBLIC_INFO,NOTES,EDIT_DATE")
        GuardianParsing.evacuations(json, area, clock.instant())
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
        val all = HazardParsing.fires(collection(url.toString()))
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
        if (zones.isEmpty()) return emptyList()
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
    fun alerts(json: JsonElement, area: GuardianArea, cancellationsOnly: Boolean = false): List<Pair<GuardianWarning, Boolean>> =
        ((json as? JsonObject)?.get("features") as? JsonArray).orEmpty().mapNotNull { e ->
            val f = e as? JsonObject ?: return@mapNotNull null
            val p = f.obj("properties") ?: return@mapNotNull null
            if (p.str("status") != "Actual") return@mapNotNull null
            if (cancellationsOnly) {
                if (p.str("messageType") != "Cancel") return@mapNotNull null
            } else if (p.str("messageType") !in setOf("Alert", "Update")) return@mapNotNull null
            val geometry = f["geometry"]?.takeUnless { it is JsonNull || cancellationsOnly }
            val proximity = geometry?.let { boundaryDistance(it, area) }
            if (proximity != null && proximity > area.radiusMeters) return@mapNotNull null
            val id = p.str("id") ?: return@mapNotNull null
            val event = p.str("event") ?: return@mapNotNull null
            fun time(key: String) = p.str(key)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
            GuardianWarning(
                id = id,
                event = event,
                headline = p.str("headline"),
                areaDescription = p.str("areaDesc"),
                ends = time("ends") ?: time("expires"),
                expires = time("expires"),
                issued = time("sent"),
                severity = p.str("severity"),
                proximity = proximity,
                cancelled = cancellationsOnly,
                sourceUrl = f.str("id")?.takeIf { it.startsWith("https://api.weather.gov/alerts/") },
                fullText = listOfNotNull(p.str("description"), p.str("instruction")).distinct().joinToString("\n").ifBlank { null },
                zones = (p["affectedZones"] as? JsonArray).orEmpty().mapNotNull {
                    (it as? JsonPrimitive)?.contentOrNull?.substringAfterLast('/')
                },
                issuer = p.str("senderName") ?: p.str("sender"),
                message = if (event in GuardianSettings.CIVIL_EVENTS || event in GuardianSettings.TSUNAMI_EVENTS)
                    listOfNotNull(p.str("headline"), p.str("description"), p.str("instruction"))
                        .distinct().joinToString("\n").ifBlank { null }
                else null,
                references = (p["references"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("identifier") },
            ) to (geometry != null)
        }.distinctBy { it.first.id }

    // Polygon holes are exclusions. A watch circle wholly inside one must not receive the order.
    private fun boundaryDistance(geometry: JsonElement?, area: GuardianArea): Double {
        val g = geometry as? JsonObject ?: throw IOException("No alert boundary")
        val coords = g["coordinates"] as? JsonArray ?: throw IOException("Missing coordinates")
        val polygons = when (g.str("type")) {
            "Polygon" -> listOf(coords)
            "MultiPolygon" -> coords.map { it as JsonArray }
            else -> throw IOException("Unexpected boundary type")
        }
        if (polygons.isEmpty()) throw IOException("Empty boundary")
        return polygons.minOf { polygon ->
            val rings = polygon.map { r ->
                val ring = (r as JsonArray).map { pair ->
                    val xy = pair as JsonArray
                    GeoPoint((xy[1] as JsonPrimitive).doubleOrNull!!, (xy[0] as JsonPrimitive).doubleOrNull!!)
                }
                if (ring.size < 3) throw IOException("Incomplete boundary")
                if (ring.first() == ring.last()) ring else ring + ring.first()
            }
            if (rings.isEmpty()) throw IOException("Missing shell")
            val hole = rings.drop(1).firstOrNull {
                com.jamesellette.trailmaster.core.model.Hazards.inside(it, area.center)
            }
            if (hole == null) Guardian.distance(area.center, listOf(rings.first()))
            else (1 until hole.size).minOf { i -> Guardian.distance(area.center, listOf(hole.subList(i - 1, i + 1))) }
        }
    }

    fun quakes(root: JsonObject, area: GuardianArea, now: Instant): List<GuardianQuake> {
        return events(root, now, Duration.ofHours(1)).mapNotNull { event ->
            val distance = distanceMeters(area.center, event.point)
            if (!GuardianQuake.relevant(event.magnitude, event.pager, distance, area.radiusMeters)) return@mapNotNull null
            GuardianQuake(event.id, event.magnitude, event.depth, event.occurred, distance,
                LoopPlanning.bearing(area.center, event.point), event.tsunami, event.url)
        }.sortedByDescending { it.magnitude }
    }

    fun events(root: JsonObject, now: Instant, window: Duration): List<GuardianSources.Event> {
        val cutoff = now.minus(window)
        val generated = root.obj("metadata")?.num("generated")?.let { Instant.ofEpochMilli(it.toLong()) }
        if (generated != null && generated < cutoff) throw IOException("Stale USGS feed")
        return (root["features"] as JsonArray).mapNotNull { raw ->
            val f = raw as? JsonObject ?: return@mapNotNull null
            val props = f.obj("properties") ?: return@mapNotNull null
            if (props.str("type") != "earthquake" || props.str("status") == "deleted") return@mapNotNull null
            val id = f.str("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: return@mapNotNull null
            val mag = props.num("mag") ?: return@mapNotNull null
            val time = props.num("time")?.let { Instant.ofEpochMilli(it.toLong()) } ?: return@mapNotNull null
            if (time < cutoff || time > now) return@mapNotNull null
            val geom = f.obj("geometry") ?: return@mapNotNull null
            if (geom.str("type") != "Point") return@mapNotNull null
            val coords = geom["coordinates"] as? JsonArray ?: return@mapNotNull null
            fun coord(i: Int) = (coords.getOrNull(i) as? JsonPrimitive)?.doubleOrNull
            val lat = coord(1)?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val lon = coord(0)?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            val point = GeoPoint(lat, lon)
            GuardianSources.Event(id, point, mag, coord(2), time, props.num("tsunami") == 1.0,
                props.str("alert"), props.str("place"))
        }.distinctBy { it.id }
    }

    fun points(root: JsonObject, area: GuardianArea, now: Instant): List<GuardianFire> =
        (root["features"] as JsonArray).mapNotNull { raw ->
            val f = raw as JsonObject
            val p = f.obj("properties") ?: throw IOException("Missing incident")
            if (p.str("IncidentTypeCategory") == null || p.num("ActiveFireCandidate") == null)
                throw IOException("Missing WFIGS classification")
            if (p.str("IncidentTypeCategory") != "WF" || p.num("ActiveFireCandidate") != 1.0 ||
                p.num("FireOutDateTime") != null || p.num("IsValid") == 0.0) return@mapNotNull null
            val xy = f.obj("geometry")?.get("coordinates") as? JsonArray ?: throw IOException("Missing fire point")
            val point = GeoPoint((xy[1] as JsonPrimitive).doubleOrNull!!, (xy[0] as JsonPrimitive).doubleOrNull!!)
            if (!area.contains(point)) return@mapNotNull null
            val id = p.str("IrwinID")?.takeIf { it.isNotBlank() } ?: throw IOException("Missing IRWIN ID")
            val time = p.num("FireDiscoveryDateTime")?.let { Instant.ofEpochMilli(it.toLong()) }
            if (time != null && time.isAfter(now)) return@mapNotNull null
            GuardianFire(FirePerimeter(id, p.str("IncidentName") ?: "Wildfire",
                (p.num("IncidentSize") ?: p.num("DiscoveryAcres"))?.takeIf { it >= 0 },
                p.num("PercentContained")?.takeIf { it in 0.0..100.0 }, null, emptyList(), "WF"), time, point)
        }.distinctBy { it.key }

    private val practiceText = Regex("""(?i)\b(this is (only )?a (test|drill)|test (message|alert)|exercise only|for training only|not a real emergency)\b""")
    private val exercise = Regex("""(?i)\b(test(?:ing)?|exercise|drill|demo|training|simulation|simulated)\b""")

    fun localWarnings(feed: LocalFeed, root: JsonObject, area: GuardianArea, now: Instant): GuardianSources.WarningResult {
        var partial = false
        val names = feed.fields
        val reports = mutableMapOf<String, GuardianWarning>()
        for (raw in root["features"] as JsonArray) {
            val f = raw as JsonObject
            val p = f.obj("properties") ?: throw IOException("Missing local warning properties")
            fun text(field: String?) = field?.let { p.str(it) }
            if (names.flags && (p.str("activeincid") == "No" || p.str("publicview") == "No")) continue
            if (names.flags && (p.str("activeincid") != "Yes" || p.str("publicview") != "Yes")) {
                partial = true
                continue
            }
            val code = text(names.status)
            if (feed.outsideEvacuationScope(code) || code in setOf("Clear", "Notice", "No Evacuation Order", "publicsafetynotice")) continue
            val action = feed.action(code)
            if (action == null) {
                partial = true
                continue
            }
            val (event, severity) = action
            // Some agencies publish exercises with active and public flags set.
            if (listOf(names.incident, names.zone, names.agency).any {
                    exercise.containsMatchIn(text(it).orEmpty())
                } || practiceText.containsMatchIn(text(names.details).orEmpty())) continue
            val distance = boundaryDistance(f["geometry"], area)
            if (distance > area.radiusMeters) continue
            fun date(field: String?): Instant? {
                val value = field?.let { p[it] } ?: return null
                if (value is JsonNull) return null
                return Instant.ofEpochMilli(value.toString().toLongOrNull() ?: throw IOException("Invalid $field"))
            }
            val start = date(names.start)
            val end = date(names.end)
            if (start?.isAfter(now) == true || end?.isAfter(now) == false) continue
            val edit = date(names.edited)
            val issued = date(names.issued) ?: edit.takeIf { names.editIsIssue }
            val id = text(names.id)?.trim()?.removeSurrounding("{", "}")?.lowercase()
            if (id.isNullOrBlank() || issued == null || issued > now || edit == null ||
                edit < issued || edit > now || edit < now.minus(Duration.ofHours(24))) {
                partial = true
                continue
            }
            val key = "${feed.key}:$id"
            val zone = text(names.zone)?.takeIf { it.isNotBlank() } ?: feed.label
            val issuer = listOfNotNull(feed.label, text(names.agency)?.takeIf { it.isNotBlank() }).joinToString(" · ")
            val warning = GuardianWarning(key, event, null, zone, end, issuer = issuer,
                message = listOfNotNull(event, zone, text(names.incident)).joinToString("\n"),
                expires = end, issued = issued, proximity = distance, severity = severity,
                sourceUrl = feed.source, fullText = text(names.details))
            if (reports.put(key, warning)?.let { it != warning } == true)
                throw IOException("Conflicting local warning records")
        }
        return GuardianSources.WarningResult(reports.values.toList(), partial)
    }

    fun oregon(root: JsonObject, area: GuardianArea, now: Instant): GuardianSources.WarningResult {
        var partial = false
        val reports = (root["features"] as JsonArray).mapNotNull { raw ->
            val f = raw as JsonObject
            val distance = boundaryDistance(f["geometry"], area)
            if (distance > area.radiusMeters) return@mapNotNull null
            val p = f.obj("properties") ?: throw IOException("Missing Oregon evacuation properties")
            val id = p.str("GlobalID")?.trim()?.removeSurrounding("{", "}")?.lowercase()
            val county = p.str("County")
            val updated = p.num("last_edited_date")?.let { Instant.ofEpochMilli(it.toLong()) }
            val level = p.num("Fire_Evacuation_Level")
            if (id.isNullOrBlank() || county.isNullOrBlank() || updated == null || updated > now ||
                updated < now.minus(Duration.ofHours(24)) || level !in listOf(1.0, 2.0, 3.0)) {
                partial = true
                return@mapNotNull null
            }
            val event = when (level) {
                3.0 -> "Level 3: Go (Leave immediately)"
                2.0 -> "Level 2: Be Set (Prepare to leave at a moment's notice)"
                else -> "Level 1: Be Ready (Prepare to Evacuate)"
            }
            GuardianWarning("oregon:$id", event, null, p.str("Evac_Area_Name") ?: county, null,
                issuer = "Oregon OEM · $county", issued = updated, proximity = distance,
                message = listOfNotNull(event,p.str("Evac_Area_Name"),p.str("Fire_Name"),p.str("HazardType")).distinct().joinToString("\n"),
                severity = when (level) { 3.0 -> "Extreme"; 2.0 -> "Severe"; else -> "Moderate" },
                sourceUrl = "https://www.arcgis.com/home/item.html?id=dd2bee51e3004dc4b1004df34fbd9e29")
        }
        return GuardianSources.WarningResult(reports.distinctBy { it.id }, partial)
    }

    // Cal OES can return very old rows in the active layer. EDIT_DATE is the local order edit,
    // unlike EditDate which changes on a statewide reload. Never infer a cancellation or an expiry.
    fun evacuations(root: JsonObject, area: GuardianArea, now: Instant): GuardianSources.WarningResult {
        var incomplete = false
        val alerts = (root["features"] as JsonArray).mapNotNull { raw ->
            val f = raw as JsonObject
            val p = f.obj("properties") ?: throw IOException("Missing evacuation properties")
            val status = p.str("STATUS") ?: throw IOException("Missing evacuation status")
            if (status.uppercase() !in setOf("EVACUATION ORDER", "EVACUATION WARNING", "SHELTER IN PLACE", "SHELTER IN PLACE WARNING")) return@mapNotNull null
            // Counties try out orders in the live layer and say so only in these fields (seen Dec 20, 2026).
            if (listOf("NOTES", "CRITICAL_INFO", "PUBLIC_INFO").any { practiceText.containsMatchIn(p.str(it).orEmpty()) }) return@mapNotNull null
            val proximity = boundaryDistance(f["geometry"], area)
            if (proximity > area.radiusMeters) return@mapNotNull null
            val edited = p.num("EDIT_DATE")?.let { Instant.ofEpochMilli(it.toLong()) }
            if (edited == null || edited > now || edited < now.minus(Duration.ofHours(24))) {
                incomplete = true
                return@mapNotNull null
            }
            val zone = p.str("ZONE_ID") ?: throw IOException("Missing zone")
            val county = p.str("COUNTY") ?: throw IOException("Missing county")
            val text = listOfNotNull(p.str("ZONE_NAME"), zone, p.str("CRITICAL_INFO"), p.str("PUBLIC_INFO"), p.str("NOTES"))
                .distinct().joinToString("\n")
            GuardianWarning("caloes:$county:$zone", status, null, zone, null,
                issuer = "Cal OES · $county", message = text, issued = edited, proximity = proximity)
        }.distinctBy { it.key }

        return GuardianSources.WarningResult(alerts, incomplete)
    }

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
                point = GeoPoint(lat, lon),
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
