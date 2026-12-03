/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.pois

import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.distanceMeters
import java.io.IOException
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
) {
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
        private const val DISCHARGE = "00060"
        private const val GAUGE_HEIGHT = "00065"
        private const val LAT_SPAN = 0.14
        private const val LON_SPAN = 0.18

        /** Each site's latest flow and height, if measured recently, with its distance from [from]. */
        internal fun parseLatest(text: String, from: GeoPoint, now: Instant): List<GaugeReading> {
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
                    distanceMeters = distanceMeters(from, list.first().point),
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
