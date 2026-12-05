/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.pois

import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.FlowNormals
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.model.distanceMeters
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * The latest readings from USGS stream gauges, from the USGS Water Data API (api.waterdata.usgs.gov,
 * free, no key; it replaces the WaterServices API, which USGS retires in 2027).
 */
@Singleton
class StreamGauges @Inject constructor(
    private val network: TileNetwork,
    private val clock: Clock,
    @ApplicationContext context: Context,
) {
    private val normalsDir = File(context.filesDir, "hazards/flow")

    /**
     * How [reading]'s flow compares with the same day in past years (Session 21B): "running high" above the
     * 90th percentile. The gauge's whole-year percentiles are fetched once and kept for a year, so this
     * works offline. Null without a flow, without enough record, or when it can't be fetched.
     */
    suspend fun level(reading: GaugeReading): Pair<FlowLevel, FlowNormals>? = withContext(Dispatchers.IO) {
        val cfs = reading.dischargeCfs ?: return@withContext null
        val day = reading.observedAt.atZone(java.time.ZoneOffset.UTC).toLocalDate()
        val all = runCatching { normals(reading.siteId) }.getOrNull() ?: return@withContext null
        val normals = all[String.format(Locale.ROOT, "%02d-%02d", day.monthValue, day.dayOfMonth)] ?: return@withContext null
        normals.level(cfs)?.let { it to normals }
    }

    private fun normals(siteId: String): Map<String, FlowNormals> {
        val file = File(normalsDir, "${siteId.replace(Regex("[^A-Za-z0-9-]"), "_")}.json")
        val fresh = file.exists() && Duration.between(Instant.ofEpochMilli(file.lastModified()), clock.instant()) < NORMALS_AGE
        val text = if (fresh) file.readText() else {
            val url = "$STATISTICS/observationNormals".toHttpUrl().newBuilder()
                .addQueryParameter("monitoring_location_id", siteId)
                .addQueryParameter("parameter_code", DISCHARGE)
                .addQueryParameter("computation_type", "percentile")
                .addQueryParameter("normal_type", "DOY")
                .build()
            runCatching { get(url.toString()) }.getOrElse { e -> if (file.exists()) file.readText() else throw e }
                .also { normalsDir.mkdirs(); file.writeText(it) }
        }
        return parseNormals(text)
    }

    /**
     * The nearest gauge to [point] (within about 15 km) with a reading in the last [GaugeReading.STALE],
     * or null if there's none. Throws [IOException] when offline or the service fails.
     */
    suspend fun nearest(point: GeoPoint): GaugeReading? = withContext(Dispatchers.IO) {
        val bbox = listOf(point.longitude - LON_SPAN, point.latitude - LAT_SPAN, point.longitude + LON_SPAN, point.latitude + LAT_SPAN)
            .joinToString(",") { String.format(Locale.ROOT, "%.4f", it) }
        val url = "$BASE/collections/latest-continuous/items".toHttpUrl().newBuilder()
            .addQueryParameter("f", "json")
            .addQueryParameter("bbox", bbox)
            .addQueryParameter("parameter_code", "$DISCHARGE,$GAUGE_HEIGHT")
            .addQueryParameter("limit", "200")
            .build()
        val readings = parseLatest(get(url.toString()), point, clock.instant())
        val best = readings.minByOrNull { it.distanceMeters } ?: return@withContext null
        val name = runCatching { siteName(best.siteId) }.getOrNull() ?: best.siteId.removePrefix("USGS-")
        best.copy(siteName = name)
    }

    /**
     * Gauges within [maxOffMeters] of [line] with a recent reading (Session 21B), nearest the line first,
     * at most [max], each with its name. Throws [IOException] when offline.
     */
    suspend fun along(line: List<GeoPoint>, maxOffMeters: Double = 1_000.0, max: Int = 4): List<GaugeReading> = withContext(Dispatchers.IO) {
        if (line.size < 2) return@withContext emptyList()
        val pad = 0.01
        val bbox = listOf(line.minOf { it.longitude } - pad, line.minOf { it.latitude } - pad, line.maxOf { it.longitude } + pad, line.maxOf { it.latitude } + pad)
            .joinToString(",") { String.format(Locale.ROOT, "%.4f", it) }
        val url = "$BASE/collections/latest-continuous/items".toHttpUrl().newBuilder()
            .addQueryParameter("f", "json")
            .addQueryParameter("bbox", bbox)
            .addQueryParameter("parameter_code", "$DISCHARGE,$GAUGE_HEIGHT")
            .addQueryParameter("limit", "500")
            .build()
        parseLatestBy(get(url.toString()), clock.instant()) { p -> alongLine(line, p)?.offMeters ?: Double.MAX_VALUE }
            .filter { it.distanceMeters <= maxOffMeters }
            .sortedBy { it.distanceMeters }
            .take(max)
            .map { r -> r.copy(siteName = runCatching { siteName(r.siteId) }.getOrNull() ?: r.siteId.removePrefix("USGS-")) }
    }

    private fun siteName(id: String): String? {
        val o = Json.parseToJsonElement(get("$BASE/collections/monitoring-locations/items/$id?f=json")).jsonObject
        return (o["properties"] as? JsonObject)?.string("monitoring_location_name")?.let(::tidy)
    }

    private fun get(url: String): String =
        network.downloadClient.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("USGS answered ${response.code}")
            response.body?.string() ?: throw IOException("Empty response")
        }

    companion object {
        const val BASE = "https://api.waterdata.usgs.gov/ogcapi/v1"
        const val STATISTICS = "https://api.waterdata.usgs.gov/statistics/v0"
        private val NORMALS_AGE: Duration = Duration.ofDays(365)

        /** The USGS Statistics API's day-of-year percentiles of daily mean flow, by "MM-DD". */
        internal fun parseNormals(text: String): Map<String, FlowNormals> {
            val features = Json.parseToJsonElement(text).jsonObject["features"] as? JsonArray ?: return emptyMap()
            val out = HashMap<String, FlowNormals>()
            for (f in features) {
                val data = ((f as? JsonObject)?.get("properties") as? JsonObject)?.get("data") as? JsonArray ?: continue
                for (series in data) {
                    val s = series as? JsonObject ?: continue
                    if (s.string("parameter_code") != DISCHARGE) continue
                    for (v in s["values"] as? JsonArray ?: continue) {
                        val o = v as? JsonObject ?: continue
                        val day = o.string("time_of_year") ?: continue
                        val values = (o["values"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() } ?: continue
                        val ps = (o["percentiles"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() } ?: continue
                        val years = (o["sample_count"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
                        val map = ps.zip(values).mapNotNull { (p, x) -> if (p != null && x != null) p to x else null }.toMap()
                        // Too short a record says little about "normal".
                        if (years >= MIN_YEARS && map.isNotEmpty()) out[day] = FlowNormals(map, years)
                    }
                }
            }
            return out
        }

        private const val MIN_YEARS = 10
        private const val DISCHARGE = "00060"
        private const val GAUGE_HEIGHT = "00065"
        private const val LAT_SPAN = 0.14
        private const val LON_SPAN = 0.18

        /** Each site's latest flow and height, if measured recently, with its distance from [from]. */
        internal fun parseLatest(text: String, from: GeoPoint, now: Instant): List<GaugeReading> =
            parseLatestBy(text, now) { distanceMeters(from, it) }

        /** As [parseLatest], with each site's distance measured by [distance] (from a line, say). */
        internal fun parseLatestBy(text: String, now: Instant, distance: (GeoPoint) -> Double): List<GaugeReading> {
            val features = Json.parseToJsonElement(text).jsonObject["features"] as? JsonArray ?: return emptyList()
            data class Value(val site: String, val parameter: String, val value: Double, val time: Instant, val point: GeoPoint)
            val values = features.mapNotNull { element ->
                val f = element as? JsonObject ?: return@mapNotNull null
                val p = f["properties"] as? JsonObject ?: return@mapNotNull null
                val value = (p["value"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                val time = p.string("time")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() } ?: return@mapNotNull null
                val coords = ((f["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
                    ?.takeIf { it.size >= 2 } ?: return@mapNotNull null
                Value(p.string("monitoring_location_id") ?: return@mapNotNull null, p.string("parameter_code").orEmpty(), value, time,
                    GeoPoint(coords[1], coords[0]))
            }.filter { java.time.Duration.between(it.time, now) <= GaugeReading.STALE }
            return values.groupBy { it.site }.map { (site, list) ->
                val flow = list.filter { it.parameter == DISCHARGE }.maxByOrNull { it.time }
                val height = list.filter { it.parameter == GAUGE_HEIGHT }.maxByOrNull { it.time }
                GaugeReading(
                    siteId = site,
                    siteName = site,
                    distanceMeters = distance(list.first().point),
                    dischargeCfs = flow?.value,
                    gaugeHeightFeet = height?.value,
                    observedAt = listOfNotNull(flow?.time, height?.time).max(),
                    fetchedAt = now,
                )
            }
        }

        /** "BOULDER CREEK AT NORTH 75TH STREET NEAR BOULDER, CO" → "Boulder Creek at North 75th Street near Boulder, CO". */
        internal fun tidy(name: String): String {
            val small = setOf("at", "near", "above", "below", "of", "and", "the", "in", "on")
            // USGS's usual abbreviations, written out.
            val words = mapOf("nr" to "near", "bl" to "below", "blw" to "below", "ab" to "above", "abv" to "above", "r" to "River", "cr" to "Creek", "nf" to "North Fork", "sf" to "South Fork", "mf" to "Middle Fork")
            return name.trim().split(Regex(" +")).mapIndexed { i, word ->
                val w = word.lowercase(Locale.ROOT)
                when {
                    // "CO" in "..., CO" is a state, not "Creek".
                    w in words && (i > 0 || w.endsWith("f")) && name.indexOf(", $word") < 0 -> words.getValue(w)
                    word.length == 3 && word.endsWith(".") -> word // "CO." state codes keep their case
                    i > 0 && w in small -> w
                    word.length == 2 && word.all(Char::isLetter) && i > 0 && word == word.uppercase(Locale.ROOT) && name.indexOf(", $word") >= 0 -> word
                    else -> w.replaceFirstChar { it.titlecase(Locale.ROOT) }
                }
            }.joinToString(" ")
        }

        private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
