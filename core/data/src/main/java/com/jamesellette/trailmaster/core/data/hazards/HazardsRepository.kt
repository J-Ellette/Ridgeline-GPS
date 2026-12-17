/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.hazards

import android.content.Context
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.pois.StreamGauges
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.model.AirAndHotspots
import com.jamesellette.trailmaster.core.model.AirForecast
import com.jamesellette.trailmaster.core.model.AqiArea
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.FireHotspot
import com.jamesellette.trailmaster.core.model.FireNear
import com.jamesellette.trailmaster.core.model.FirePerimeter
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.GaugeCondition
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.RouteConditions
import com.jamesellette.trailmaster.core.model.SnotelReading
import com.jamesellette.trailmaster.core.model.SnowAlong
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Fire, snow and water (Session 21B): active wildfire perimeters (NIFC, US-wide), avalanche forecast
 * zones (avalanche.org), SNOTEL stations (NRCS) and stream gauges against their normal flow (USGS), saved
 * on the phone with when each was fetched. Session 21D adds satellite fire hotspots (NASA FIRMS, US-wide),
 * the latest hour's air quality (AirNow, US-wide) and the air quality forecast along the line. All free
 * and keyless. Nothing about the user is sent: only the areas asked about.
 */
@Singleton
class HazardsRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val network: TileNetwork,
    private val gauges: StreamGauges,
    private val weather: WeatherRepository,
    private val snow: SnowRepository,
    private val burns: BurnRepository,
    private val fireRules: FireRulesRepository,
    private val clock: Clock,
) {
    private val dir = File(context.filesDir, "hazards")
    private val lock = Mutex()
    private val _changes = MutableStateFlow(0)

    /** Bumped whenever saved hazards change. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Volatile private var firesMemo: Pair<Long, List<FirePerimeter>>? = null
    @Volatile private var avalancheMemo: Pair<Long, List<AvalancheZone>>? = null
    @Volatile private var hotspotsMemo: Pair<Long, List<FireHotspot>>? = null
    @Volatile private var airMemo: Pair<Long, List<AqiArea>>? = null

    /** The saved fire hotspots (the last 24 hours when fetched) and when they were fetched. */
    suspend fun hotspots(): Pair<Instant?, List<FireHotspot>> = withContext(Dispatchers.IO) {
        val f = File(dir, HOTSPOTS)
        if (!f.exists()) return@withContext null to emptyList()
        val memo = hotspotsMemo?.takeIf { it.first == f.lastModified() }
        val list = memo?.second ?: runCatching { HazardParsing.hotspots(f.readText()) }.getOrDefault(emptyList())
            .also { hotspotsMemo = f.lastModified() to it }
        Instant.ofEpochMilli(f.lastModified()) to list
    }

    /** The saved air quality contours (the latest hour when fetched) and when they were fetched. */
    suspend fun airAreas(): Pair<Instant?, List<AqiArea>> = withContext(Dispatchers.IO) {
        val f = File(dir, AIR)
        if (!f.exists()) return@withContext null to emptyList()
        val memo = airMemo?.takeIf { it.first == f.lastModified() }
        val list = memo?.second ?: runCatching { HazardParsing.airAreas(Json.parseToJsonElement(f.readText())) }.getOrDefault(emptyList())
            .also { airMemo = f.lastModified() to it }
        Instant.ofEpochMilli(f.lastModified()) to list
    }

    /** The saved fire perimeters and when they were fetched (null: never). */
    suspend fun fires(): Pair<Instant?, List<FirePerimeter>> = withContext(Dispatchers.IO) {
        val f = File(dir, FIRES)
        if (!f.exists()) return@withContext null to emptyList()
        val memo = firesMemo?.takeIf { it.first == f.lastModified() }
        val list = memo?.second ?: runCatching { HazardParsing.fires(Json.parseToJsonElement(f.readText())) }.getOrDefault(emptyList())
            .also { firesMemo = f.lastModified() to it }
        Instant.ofEpochMilli(f.lastModified()) to list
    }

    /** The saved avalanche forecast zones and when they were fetched. */
    suspend fun avalancheZones(): Pair<Instant?, List<AvalancheZone>> = withContext(Dispatchers.IO) {
        val f = File(dir, AVALANCHE)
        if (!f.exists()) return@withContext null to emptyList()
        val memo = avalancheMemo?.takeIf { it.first == f.lastModified() }
        val list = memo?.second ?: runCatching { HazardParsing.avalanche(Json.parseToJsonElement(f.readText())) }.getOrDefault(emptyList())
            .also { avalancheMemo = f.lastModified() to it }
        Instant.ofEpochMilli(f.lastModified()) to list
    }

    /** The saved raw GeoJSON of the fire perimeters or avalanche zones, for the map layers. */
    fun firesGeoJson(): String? = File(dir, FIRES).takeIf { it.exists() }?.readText()
    fun avalancheGeoJson(): String? = File(dir, AVALANCHE).takeIf { it.exists() }?.readText()

    /** What's saved about [line]: fires near it, avalanche zones it crosses, SNOTEL stations and gauges. */
    suspend fun conditions(line: List<GeoPoint>): RouteConditions = withContext(Dispatchers.Default) {
        if (line.isEmpty()) return@withContext RouteConditions()
        val (firesAt, fires) = fires()
        val (avyAt, zones) = avalancheZones()
        val (spotsAt, spots) = hotspots()
        val (airAt, air) = airAreas()
        val near = readNear(line.first())
        val today = LocalDate.now(clock.withZone(zoneFor(line.first())))
        RouteConditions(
            firesFetchedAt = firesAt,
            fires = fires.map { FireNear(it, it.distanceTo(line)) }
                .filter { it.distanceMeters <= RouteConditions.FIRE_NEAR_METERS }
                .sortedBy { it.distanceMeters },
            avalancheFetchedAt = avyAt,
            avalanche = zones.filter { z -> !z.offSeason && sample(line).any(z::contains) }.distinctBy { it.id },
            snotelFetchedAt = near?.snotelAt,
            snotel = near?.snotel.orEmpty(),
            gaugesFetchedAt = near?.gaugesAt,
            gauges = near?.gauges.orEmpty(),
            hotspotsFetchedAt = spotsAt,
            hotspots = AirAndHotspots.hotspotsNear(spots, line),
            airFetchedAt = airAt,
            air = AirAndHotspots.airAlong(air, line),
            airForecastFetchedAt = near?.forecastAt,
            airForecasts = AirAndHotspots.forecastsFor(near?.forecasts.orEmpty(), today),
            snowOnLine = snow.grid()?.let { SnowAlong.of(line, it) },
            // May fetch a few tiles from our host; downloaded areas and the map's cache answer offline.
            burns = withContext(Dispatchers.IO) { runCatching { burns.along(line) }.getOrNull() },
            // Session X6: from the file on the phone; null until one has been fetched.
            fireRules = withContext(Dispatchers.IO) { runCatching { fireRules.along(line) }.getOrNull() },
        )
    }

    /** The place's own time zone, as the weather saved for it gives it; else the phone's. */
    private suspend fun zoneFor(p: GeoPoint): ZoneId =
        runCatching { weather.cached(p)?.timeZone?.let(ZoneId::of) }.getOrNull() ?: clock.zone

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * [refresh] in the repository's own scope, so leaving the page (or scrolling the card away) doesn't
     * cancel it halfway; one at a time per line start.
     */
    fun refreshInBackground(line: List<GeoPoint>, maxAge: Duration = REFRESH_AGE) {
        val key = line.firstOrNull()?.let { nearFile(it).name } ?: return
        if (!inFlight.add(key)) return
        scope.launch {
            try {
                refresh(line, maxAge)
            } finally {
                inFlight.remove(key)
            }
        }
    }

    /**
     * Fetches what's older than [maxAge] for [line]: the US fire perimeters, the avalanche zones, and the
     * SNOTEL stations and gauges near the line. A part that fails keeps what was saved. False when nothing
     * could be fetched (no signal).
     */
    suspend fun refresh(line: List<GeoPoint>, maxAge: Duration = REFRESH_AGE): Boolean = withContext(Dispatchers.IO) {
        if (line.isEmpty()) return@withContext false
        var any = false
        var offline = false
        fun older(file: File) = !file.exists() || Duration.between(Instant.ofEpochMilli(file.lastModified()), clock.instant()) >= maxAge
        suspend fun attempt(block: suspend () -> Unit) {
            try {
                block()
                any = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: IOException) {
                // Only a failed connection means no signal. One slow or failing server (NRCS often times out
                // or answers 504) isn't: the other sources still get their turn.
                if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException) offline = true
                android.util.Log.w(TAG, "Hazard fetch failed", e)
            } catch (e: Exception) {
                // A changed answer from one source shouldn't stop the others.
                android.util.Log.w(TAG, "Hazard fetch failed", e)
            }
        }
        // The day's snow grid (Session M1): its own check, at most every few hours.
        if (snow.refresh()) any = true
        // Fire restrictions (Session X6): a tiny manifest at most every 2 hours; the file only when it changed.
        if (fireRules.refresh()) any = true
        if (older(File(dir, FIRES))) attempt { save(FIRES, firesText()) }
        if (!offline && older(File(dir, AVALANCHE))) attempt { save(AVALANCHE, get(AVALANCHE_URL)) }
        if (!offline && older(File(dir, HOTSPOTS))) attempt { save(HOTSPOTS, hotspotsText()) }
        if (!offline && older(File(dir, AIR))) attempt { save(AIR, get(airUrl())) }
        val nearFile = nearFile(line.first())
        if (!offline && older(nearFile)) {
            val old = readNear(line.first())
            var snotel: List<SnotelReading>? = null
            var gaugeList: List<GaugeCondition>? = null
            var forecasts: List<AirForecast>? = null
            attempt { snotel = fetchSnotel(line) }
            if (!offline) attempt { gaugeList = gauges.along(line).map { r -> GaugeCondition(r, gauges.level(r)?.first) } }
            if (!offline) attempt { forecasts = fetchForecasts(line) }
            val now = clock.instant()
            writeNear(
                line.first(),
                Near(
                    snotelAt = if (snotel != null) now else old?.snotelAt,
                    snotel = snotel ?: old?.snotel.orEmpty(),
                    gaugesAt = if (gaugeList != null) now else old?.gaugesAt,
                    gauges = gaugeList ?: old?.gauges.orEmpty(),
                    forecastAt = if (forecasts != null) now else old?.forecastAt,
                    forecasts = forecasts ?: old?.forecasts.orEmpty(),
                ),
            )
            // A part that failed is tried again next time, not half an hour later.
            if (snotel == null || gaugeList == null || forecasts == null) nearFile.setLastModified(0)
        }
        if (any) _changes.value++
        any
    }

    /** The US-wide layers, each its own file. */
    enum class National { FIRES, AVALANCHE, HOTSPOTS, AIR }

    /**
     * Fetches the US-wide layers in [which] if older than [maxAge], for the map layers. False when nothing
     * could be fetched.
     */
    suspend fun refreshNational(which: Set<National> = National.entries.toSet(), maxAge: Duration = REFRESH_AGE): Boolean = withContext(Dispatchers.IO) {
        fun older(file: File) = !file.exists() || Duration.between(Instant.ofEpochMilli(file.lastModified()), clock.instant()) >= maxAge
        var any = false
        try {
            if (National.FIRES in which && older(File(dir, FIRES))) {
                save(FIRES, firesText())
                any = true
            }
            if (National.AVALANCHE in which && older(File(dir, AVALANCHE))) {
                save(AVALANCHE, get(AVALANCHE_URL))
                any = true
            }
            if (National.HOTSPOTS in which && older(File(dir, HOTSPOTS))) {
                save(HOTSPOTS, hotspotsText())
                any = true
            }
            if (National.AIR in which && older(File(dir, AIR))) {
                save(AIR, get(airUrl()))
                any = true
            }
        } catch (e: IOException) {
            // Offline: the saved layers stay, with their age.
        }
        if (any) _changes.value++
        any
    }

    /**
     * The FIRMS 24-hour files for the US (contiguous and Hawaii, and Alaska) from each satellite, merged into
     * one file of our own columns. All or nothing: a missing satellite would read as fewer fires.
     */
    private fun hotspotsText(): String {
        val spots = HOTSPOT_FILES.flatMap { HazardParsing.hotspots(get("$FIRMS/$it")) }
        return buildString {
            append("latitude,longitude,acq_date,acq_time,satellite,confidence,frp\n")
            spots.forEach { s ->
                val t = s.detectedAt.atOffset(ZoneOffset.UTC)
                append(String.format(Locale.ROOT, "%.5f,%.5f,%s,%02d%02d,", s.point.latitude, s.point.longitude, t.toLocalDate(), t.hour, t.minute))
                append(s.satellite.replace(",", " ")).append(',').append(s.confidence?.replace(",", " ").orEmpty()).append(',')
                append(s.frpMw?.let { String.format(Locale.ROOT, "%.1f", it) }.orEmpty()).append('\n')
            }
        }
    }

    /** AirNow's latest-hour contours, US-wide, simplified to about 1 km (about 120 KB). */
    private fun airUrl(): String = AIR_NOW_URL.toHttpUrl().newBuilder()
        .addQueryParameter("where", "1=1")
        .addQueryParameter("outFields", "gridcode,Unixtime")
        .addQueryParameter("returnGeometry", "true")
        .addQueryParameter("maxAllowableOffset", "0.01")
        .addQueryParameter("geometryPrecision", "3")
        .addQueryParameter("outSR", "4326")
        .addQueryParameter("f", "geojson")
        .build().toString()

    /**
     * Today's and tomorrow's forecasts for the reporting areas [line] passes through. The layer gives no
     * date: "today" is the area's own date when the layer was last updated, so a forecast from yesterday
     * is never shown as today's. Layers not updated for over a day are left out.
     */
    private suspend fun fetchForecasts(line: List<GeoPoint>): List<AirForecast> {
        val edits = HazardParsing.layerEdits(Json.parseToJsonElement(get("$AIR_FORECAST_URL/layers?f=json")))
        val zone = zoneFor(line.first())
        val points = sample(line)
        val pad = 0.02
        val envelope = String.format(
            Locale.ROOT, "%.4f,%.4f,%.4f,%.4f",
            points.minOf { it.longitude } - pad, points.minOf { it.latitude } - pad, points.maxOf { it.longitude } + pad, points.maxOf { it.latitude } + pad,
        )
        return (0..1).flatMap { layer ->
            val edited = edits[layer] ?: return@flatMap emptyList()
            if (Duration.between(edited, clock.instant()) > FORECAST_MAX_AGE) return@flatMap emptyList()
            val date = edited.atZone(zone).toLocalDate().plusDays(layer.toLong())
            val url = "$AIR_FORECAST_URL/$layer/query".toHttpUrl().newBuilder()
                .addQueryParameter("where", "1=1")
                .addQueryParameter("geometry", envelope)
                .addQueryParameter("geometryType", "esriGeometryEnvelope")
                .addQueryParameter("inSR", "4326")
                .addQueryParameter("spatialRel", "esriSpatialRelIntersects")
                .addQueryParameter("outFields", "MaxAQICat,PM25AQICat,O3AQICat,PM10AQICat,NO2AQICat,COAQICat,ActionDay,RAName,RAAgency")
                .addQueryParameter("returnGeometry", "true")
                .addQueryParameter("maxAllowableOffset", "0.005")
                .addQueryParameter("outSR", "4326")
                .addQueryParameter("f", "geojson")
                .build()
            HazardParsing.airForecasts(Json.parseToJsonElement(get(url.toString())), date, points)
        }
    }

    /** When each US-wide layer was fetched (null: never). */
    fun nationalFetchedAt(layer: National): Instant? {
        val name = when (layer) {
            National.FIRES -> FIRES
            National.AVALANCHE -> AVALANCHE
            National.HOTSPOTS -> HOTSPOTS
            National.AIR -> AIR
        }
        return File(dir, name).takeIf { it.exists() }?.let { Instant.ofEpochMilli(it.lastModified()) }
    }

    private fun firesText(): String {
        val url = FIRES_URL.toHttpUrl().newBuilder()
            .addQueryParameter("where", "1=1")
            .addQueryParameter("outFields", "poly_IRWINID,poly_IncidentName,attr_IncidentSize,attr_PercentContained,poly_DateCurrent")
            .addQueryParameter("returnGeometry", "true")
            // About 200 m: plenty to tell how near a trail a fire is, and small enough to keep.
            .addQueryParameter("maxAllowableOffset", "0.002")
            .addQueryParameter("geometryPrecision", "5")
            .addQueryParameter("outSR", "4326")
            .addQueryParameter("f", "geojson")
            .build()
        return get(url.toString())
    }

    private suspend fun fetchSnotel(line: List<GeoPoint>): List<SnotelReading> {
        val stations = stations()
        val near = stations.map { s -> s to (alongLine(line, s.point)?.offMeters ?: distanceMeters(line.first(), s.point)) }
            .filter { it.second <= RouteConditions.SNOTEL_NEAR_METERS }
            .sortedBy { it.second }
            .take(MAX_SNOTEL)
        if (near.isEmpty()) return emptyList()
        val today = LocalDate.now(clock)
        val url = SNOTEL_DATA.toHttpUrl().newBuilder()
            .addQueryParameter("stationTriplets", near.joinToString(",") { it.first.triplet })
            .addQueryParameter("elements", "SNWD,WTEQ,TOBS")
            .addQueryParameter("duration", "DAILY")
            .addQueryParameter("beginDate", today.minusDays(6).toString())
            .addQueryParameter("endDate", today.toString())
            .build()
        val byTriplet = near.associate { it.first.triplet to it.first }
        val distance = near.associate { it.first.triplet to it.second }
        return HazardParsing.snotel(Json.parseToJsonElement(get(url.toString())), byTriplet, line.first(), clock.instant())
            .map { it.copy(distanceMeters = distance[it.stationId] ?: it.distanceMeters) }
            .sortedBy { it.distanceMeters }
    }

    /** The active SNOTEL stations (about 900), fetched once a month. */
    private suspend fun stations(): List<HazardParsing.Station> = lock.withLock {
        val f = File(dir, SNOTEL_STATIONS)
        val fresh = f.exists() && Duration.between(Instant.ofEpochMilli(f.lastModified()), clock.instant()) < STATIONS_AGE
        val text = if (fresh) f.readText() else runCatching { get(SNOTEL_STATIONS_URL).also { saveRaw(SNOTEL_STATIONS, it) } }
            .getOrElse { e -> if (f.exists()) f.readText() else throw e }
        HazardParsing.stations(Json.parseToJsonElement(text))
    }

    // --- Saved results near a line's start ---

    private data class Near(
        val snotelAt: Instant?,
        val snotel: List<SnotelReading>,
        val gaugesAt: Instant?,
        val gauges: List<GaugeCondition>,
        val forecastAt: Instant? = null,
        val forecasts: List<AirForecast> = emptyList(),
    )

    private fun nearFile(p: GeoPoint) = File(dir, String.format(Locale.ROOT, "near/%.2f_%.2f.json", p.latitude, p.longitude))

    private fun writeNear(p: GeoPoint, near: Near) {
        val json = buildJsonObject {
            near.snotelAt?.let { put("snotelAt", it.toString()) }
            put("snotel", buildJsonArray {
                near.snotel.forEach { s ->
                    add(buildJsonObject {
                        put("id", s.stationId); put("name", s.name); put("lat", s.point.latitude); put("lon", s.point.longitude)
                        s.elevationFeet?.let { put("elevFt", it) }; put("dist", s.distanceMeters); put("date", s.date.toString())
                        s.snowDepthInches?.let { put("depth", it) }; s.snowWaterInches?.let { put("swe", it) }; s.temperatureF?.let { put("tempF", it) }
                        put("fetchedAt", s.fetchedAt.toString())
                    })
                }
            })
            near.gaugesAt?.let { put("gaugesAt", it.toString()) }
            put("gauges", buildJsonArray {
                near.gauges.forEach { g ->
                    val r = g.reading
                    add(buildJsonObject {
                        put("id", r.siteId); put("name", r.siteName); put("dist", r.distanceMeters)
                        r.dischargeCfs?.let { put("cfs", it) }; r.gaugeHeightFeet?.let { put("ft", it) }
                        put("observedAt", r.observedAt.toString()); put("fetchedAt", r.fetchedAt.toString())
                        g.level?.let { put("level", it.name) }
                    })
                }
            })
            near.forecastAt?.let { put("forecastAt", it.toString()) }
            put("forecasts", buildJsonArray {
                near.forecasts.forEach { f ->
                    add(buildJsonObject {
                        put("area", f.area); put("agency", f.agency); put("date", f.date.toString())
                        f.category?.let { put("category", it.name) }; f.pollutant?.let { put("pollutant", it) }
                        put("actionDay", f.actionDay)
                    })
                }
            })
        }
        val f = nearFile(p)
        f.parentFile?.mkdirs()
        f.writeText(json.toString())
    }

    private fun readNear(p: GeoPoint): Near? {
        // The saved file for this start, or one within a few kilometres.
        val f = nearFile(p).takeIf { it.exists() } ?: return null
        val o = runCatching { Json.parseToJsonElement(f.readText()) as? JsonObject }.getOrNull() ?: return null
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
        val snotel = (o["snotel"] as? JsonArray).orEmpty().mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            SnotelReading(
                stationId = x.s("id") ?: return@mapNotNull null, name = x.s("name").orEmpty(),
                point = GeoPoint(x.d("lat") ?: return@mapNotNull null, x.d("lon") ?: return@mapNotNull null),
                elevationFeet = x.d("elevFt"), distanceMeters = x.d("dist") ?: 0.0,
                date = x.s("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null,
                snowDepthInches = x.d("depth"), snowWaterInches = x.d("swe"), temperatureF = x.d("tempF"),
                fetchedAt = x.s("fetchedAt")?.let(Instant::parse) ?: return@mapNotNull null,
            )
        }
        val gaugeList = (o["gauges"] as? JsonArray).orEmpty().mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            GaugeCondition(
                GaugeReading(
                    siteId = x.s("id") ?: return@mapNotNull null, siteName = x.s("name").orEmpty(), distanceMeters = x.d("dist") ?: 0.0,
                    dischargeCfs = x.d("cfs"), gaugeHeightFeet = x.d("ft"),
                    observedAt = x.s("observedAt")?.let(Instant::parse) ?: return@mapNotNull null,
                    fetchedAt = x.s("fetchedAt")?.let(Instant::parse) ?: return@mapNotNull null,
                ),
                x.s("level")?.let { runCatching { FlowLevel.valueOf(it) }.getOrNull() },
            )
        }
        val forecasts = (o["forecasts"] as? JsonArray).orEmpty().mapNotNull { e ->
            val x = e as? JsonObject ?: return@mapNotNull null
            AirForecast(
                area = x.s("area") ?: return@mapNotNull null,
                agency = x.s("agency").orEmpty(),
                date = x.s("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null,
                category = x.s("category")?.let { runCatching { AqiCategory.valueOf(it) }.getOrNull() },
                pollutant = x.s("pollutant"),
                actionDay = x.s("actionDay") == "true",
            )
        }
        return Near(o.s("snotelAt")?.let(Instant::parse), snotel, o.s("gaugesAt")?.let(Instant::parse), gaugeList, o.s("forecastAt")?.let(Instant::parse), forecasts)
    }

    private suspend fun save(name: String, text: String) = lock.withLock { saveRaw(name, text) }

    private fun saveRaw(name: String, text: String) {
        dir.mkdirs()
        val part = File(dir, "$name.part")
        part.writeText(text)
        if (!part.renameTo(File(dir, name))) {
            File(dir, name).delete()
            part.renameTo(File(dir, name))
        }
    }

    private fun get(url: String): String =
        network.downloadClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("${response.code} from ${url.substringBefore('?')}")
            response.body?.string() ?: throw IOException("Empty response")
        }

    /** Up to [MAX_SAMPLES] points along a line, for zone checks. */
    private fun sample(line: List<GeoPoint>): List<GeoPoint> =
        if (line.size <= MAX_SAMPLES) line else line.filterIndexed { i, _ -> i % (line.size / MAX_SAMPLES + 1) == 0 } + line.last()

    companion object {
        val REFRESH_AGE: Duration = Duration.ofMinutes(30)
        private const val TAG = "Hazards"
        private val STATIONS_AGE: Duration = Duration.ofDays(30)
        private const val FIRES = "fires.geojson"
        private const val AVALANCHE = "avalanche.geojson"
        private const val HOTSPOTS = "hotspots.csv"
        private const val AIR = "air-now.geojson"
        private val FORECAST_MAX_AGE: Duration = Duration.ofHours(30)
        private const val SNOTEL_STATIONS = "snotel-stations.json"
        private const val MAX_SNOTEL = 3
        private const val MAX_SAMPLES = 300
        const val FIRES_URL =
            "https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WFIGS_Interagency_Perimeters_Current/FeatureServer/0/query"
        const val AVALANCHE_URL = "https://api.avalanche.org/v2/public/products/map-layer"
        private const val AWDB = "https://wcc.sc.egov.usda.gov/awdbRestApi/services/v1"
        private const val SNOTEL_STATIONS_URL =
            "$AWDB/stations?stationTriplets=*:*:SNTL&returnForecastPointMetadata=false&returnReservoirMetadata=false&returnStationElements=false&activeOnly=true"
        private const val SNOTEL_DATA = "$AWDB/data"

        /** NASA FIRMS's public 24-hour files (no key needed), per satellite. */
        const val FIRMS = "https://firms.modaps.eosdis.nasa.gov/data/active_fire"
        private val HOTSPOT_FILES = listOf(
            "noaa-20-viirs-c2/csv/J1_VIIRS_C2", "noaa-21-viirs-c2/csv/J2_VIIRS_C2", "suomi-npp-viirs-c2/csv/SUOMI_VIIRS_C2", "modis-c6.1/csv/MODIS_C6_1",
        ).flatMap { listOf("${it}_USA_contiguous_and_Hawaii_24h.csv", "${it}_Alaska_24h.csv") }

        /** EPA's public AirNow layers (ArcGIS Online, no key): the latest hour's contours and the forecast. */
        private const val EPA_SERVICES = "https://services.arcgis.com/cJ9YHowT8TU7DUyn/ArcGIS/rest/services"
        const val AIR_NOW_URL = "$EPA_SERVICES/AirNowLatestContoursCombined/FeatureServer/0/query"
        const val AIR_FORECAST_URL = "$EPA_SERVICES/AirNow_National_Air_Quality_Index_(AQI)_Forecast/FeatureServer"
    }
}
