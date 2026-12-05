/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.weather

import android.content.Context
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.UvReading
import com.jamesellette.trailmaster.core.model.UvSource
import com.jamesellette.trailmaster.core.model.WeatherAlert
import com.jamesellette.trailmaster.core.model.WeatherReport
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Weather for a place or a line (Session 21A): the NWS hourly forecast and active alerts (api.weather.gov,
 * free, no key) and the EPA's daily UV index, saved on the phone with when each was fetched so it can be
 * shown, with its age, with no signal. Nothing about the user is sent: only the coordinates asked about.
 */
@Singleton
class WeatherRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val network: TileNetwork,
    private val clock: Clock,
) {
    private val dir = File(context.filesDir, "weather")
    private val lock = Mutex()
    private val _changes = MutableStateFlow(0)

    /** Bumped whenever saved weather changes. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** What a refresh managed. */
    enum class Outcome { UPDATED, OFFLINE, NOT_COVERED }

    /** The saved report nearest [point] (within [NEAR_METERS]), updated as new weather is saved. */
    fun observe(point: GeoPoint): Flow<WeatherReport?> = _changes.map { cached(point) }.flowOn(Dispatchers.IO)

    /** The saved report nearest [point], or null. */
    suspend fun cached(point: GeoPoint): WeatherReport? = withContext(Dispatchers.IO) {
        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        files.mapNotNull { f -> keyPoint(f.name)?.let { it to f } }
            .map { (p, f) -> Triple(p, f, distanceMeters(p, point)) }
            .filter { it.third <= NEAR_METERS }
            .minByOrNull { it.third }
            ?.let { (_, f, _) -> runCatching { read(f) }.getOrNull() }
    }

    /**
     * Refreshes the weather for [line] (or one point) unless what's saved at its start is under [maxAge] old.
     * Null when nothing needed doing.
     */
    suspend fun refreshIfOlder(line: List<GeoPoint>, maxAge: Duration = REFRESH_AGE): Outcome? {
        val point = line.firstOrNull() ?: return null
        val saved = cached(point)
        val now = clock.instant()
        val fresh = saved?.forecastFetchedAt?.let { Duration.between(it, now) < maxAge } == true &&
            saved.alertsCheckedAt?.let { Duration.between(it, now) < maxAge } == true &&
            distanceMeters(saved.point, point) < SAME_PLACE_METERS
        return if (fresh) null else refresh(line)
    }

    /**
     * Fetches the forecast at the start of [line] and the alerts along it (up to [ALERT_POINTS] places), and
     * saves them as one report at the start. Never throws: with no signal it's [Outcome.OFFLINE] and what was
     * saved before stays.
     */
    suspend fun refresh(line: List<GeoPoint>): Outcome = withContext(Dispatchers.IO) {
        val start = line.firstOrNull() ?: return@withContext Outcome.NOT_COVERED
        val now = clock.instant()
        val point = try {
            get(pointsUrl(start))?.let { WeatherParsing.point(it) }
        } catch (e: IOException) {
            return@withContext Outcome.OFFLINE
        } ?: return@withContext Outcome.NOT_COVERED
        val hourly = runCatching { get("${point.hourlyUrl}?units=si") }.getOrNull()
        val alerts = runCatching {
            samples(line).flatMap { p -> get(alertsUrl(p))?.let { (it as? JsonObject)?.get("features") as? JsonArray }.orEmpty() }
                .distinctBy { (it as? JsonObject)?.let(WeatherParsing::alert)?.id }
        }.getOrNull()
        val uv = runCatching { epaUv(start) }.getOrNull()
        lock.withLock {
            val file = fileFor(start)
            val old = runCatching { if (file.exists()) Json.parseToJsonElement(file.readText()) as? JsonObject else null }.getOrNull()
            val entry = buildJsonObject {
                put("v", 1)
                put("lat", start.latitude)
                put("lon", start.longitude)
                point.place?.let { put("place", it) }
                point.timeZone?.let { put("tz", it) }
                // A part that failed keeps what was saved before, with its own older time.
                val hourlyTrimmed = hourly?.let(::trimHourly)
                if (hourlyTrimmed != null) {
                    put("hourly", hourlyTrimmed)
                    put("forecastFetchedAt", now.toString())
                } else {
                    old?.get("hourly")?.let { put("hourly", it) }
                    old?.get("forecastFetchedAt")?.let { put("forecastFetchedAt", it) }
                }
                if (alerts != null) {
                    put("alerts", JsonArray(alerts))
                    put("alertsCheckedAt", now.toString())
                } else {
                    old?.get("alerts")?.let { put("alerts", it) }
                    old?.get("alertsCheckedAt")?.let { put("alertsCheckedAt", it) }
                }
                val uvJson = uv?.let {
                    buildJsonObject {
                        put("index", it.index)
                        put("date", it.date.toString())
                        put("source", it.source.name)
                    }
                } ?: old?.get("uv")
                uvJson?.let { put("uv", it) }
            }
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeText(entry.toString())
            tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
            prune(now)
        }
        _changes.value += 1
        if (hourly == null && alerts == null) Outcome.OFFLINE else Outcome.UPDATED
    }

    /** The EPA's daily UV for the ZIP code area the point is in, or null (none there, or no answer). */
    private fun epaUv(point: GeoPoint): UvReading? {
        val census = CENSUS.toHttpUrl().newBuilder()
            .addQueryParameter("x", String.format(Locale.ROOT, "%.5f", point.longitude))
            .addQueryParameter("y", String.format(Locale.ROOT, "%.5f", point.latitude))
            .addQueryParameter("benchmark", "Public_AR_Current")
            .addQueryParameter("vintage", "Current_Current")
            .addQueryParameter("layers", "2020 Census ZIP Code Tabulation Areas")
            .addQueryParameter("format", "json")
            .build().toString()
        val zip = get(census)?.let(WeatherParsing::zcta) ?: return null
        val (index, date) = get("$EPA_UV/$zip/JSON")?.let(WeatherParsing::epaDaily) ?: return null
        return UvReading(index, date, UvSource.EPA)
    }

    private fun read(file: File): WeatherReport? {
        val o = Json.parseToJsonElement(file.readText()) as? JsonObject ?: return null
        val lat = o.num("lat") ?: return null
        val lon = o.num("lon") ?: return null
        val uv = (o["uv"] as? JsonObject)?.let { u ->
            val index = (u["index"] as? JsonPrimitive)?.intOrNull ?: return@let null
            val date = u.str("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@let null
            UvReading(index, date, runCatching { UvSource.valueOf(u.str("source")!!) }.getOrDefault(UvSource.EPA))
        }
        return WeatherReport(
            point = GeoPoint(lat, lon),
            place = o.str("place"),
            timeZone = o.str("tz"),
            forecastFetchedAt = o.str("forecastFetchedAt")?.let(Instant::parse),
            hours = o["hourly"]?.let(WeatherParsing::hourly).orEmpty(),
            alertsCheckedAt = o.str("alertsCheckedAt")?.let(Instant::parse),
            alerts = (o["alerts"] as? JsonArray)?.mapNotNull(WeatherParsing::alert).orEmpty().distinctBy(WeatherAlert::id),
            uv = uv,
        )
    }

    /** Keeps the next three days of hours, without the long text and icons, so a saved report stays small. */
    private fun trimHourly(json: JsonElement): JsonElement? {
        val props = (json as? JsonObject)?.get("properties") as? JsonObject ?: return null
        val periods = props["periods"] as? JsonArray ?: return null
        val kept = buildJsonArray {
            periods.take(KEEP_HOURS).forEach { p ->
                val o = p as? JsonObject ?: return@forEach
                add(JsonObject(o.filterKeys { it in HOURLY_KEYS }))
            }
        }
        return buildJsonObject { put("properties", buildJsonObject { put("periods", kept) }) }
    }

    /** Old reports (older than [KEEP_DAYS]) are deleted, so the folder doesn't grow forever. */
    private fun prune(now: Instant) {
        dir.listFiles().orEmpty().filter { now.toEpochMilli() - it.lastModified() > Duration.ofDays(KEEP_DAYS).toMillis() }.forEach { it.delete() }
    }

    /** Up to [ALERT_POINTS] places along [line], evenly spread, for the alerts. */
    private fun samples(line: List<GeoPoint>): List<GeoPoint> {
        if (line.size <= ALERT_POINTS) return line
        return (0 until ALERT_POINTS).map { i -> line[(i * (line.size - 1)) / (ALERT_POINTS - 1)] }.distinct()
    }

    private fun get(url: String): JsonElement? {
        val request = Request.Builder().url(url).header("Accept", "application/geo+json, application/json").build()
        network.downloadClient.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return Json.parseToJsonElement(response.body?.string() ?: throw IOException("Empty answer"))
        }
    }

    private fun fileFor(p: GeoPoint) = File(dir, String.format(Locale.ROOT, "%.3f_%.3f.json", p.latitude, p.longitude))

    private fun keyPoint(name: String): GeoPoint? {
        val parts = name.removeSuffix(".json").split('_')
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        return GeoPoint(lat, lon)
    }

    private fun pointsUrl(p: GeoPoint) = String.format(Locale.ROOT, "$NWS/points/%.4f,%.4f", p.latitude, p.longitude)
    private fun alertsUrl(p: GeoPoint) = String.format(Locale.ROOT, "$NWS/alerts/active?point=%.4f,%.4f", p.latitude, p.longitude)

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    companion object {
        private const val NWS = "https://api.weather.gov"
        private const val CENSUS = "https://geocoding.geo.census.gov/geocoder/geographies/coordinates"
        private const val EPA_UV = "https://data.epa.gov/efservice/getEnvirofactsUVDAILY/ZIP"

        /** A saved report counts for anywhere this near it (a little under two NWS grid cells). */
        const val NEAR_METERS = 5_000.0
        private const val SAME_PLACE_METERS = 1_000.0
        val REFRESH_AGE: Duration = Duration.ofMinutes(30)
        private const val ALERT_POINTS = 5
        private const val KEEP_HOURS = 72
        private const val KEEP_DAYS = 10L
        private val HOURLY_KEYS = setOf(
            "startTime", "isDaytime", "temperature", "temperatureUnit", "relativeHumidity", "windSpeed",
            "windDirection", "probabilityOfPrecipitation", "shortForecast",
        )
    }
}
