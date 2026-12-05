/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.weather

import com.jamesellette.trailmaster.core.model.HourlyForecast
import com.jamesellette.trailmaster.core.model.WeatherAlert
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Reading the National Weather Service, EPA and Census answers (Session 21A). Pure, so it's unit-tested. */
internal object WeatherParsing {
    /** What `api.weather.gov/points/{lat},{lon}` says about a place. */
    data class NwsPoint(val hourlyUrl: String, val place: String?, val timeZone: String? = null)

    fun point(json: JsonElement): NwsPoint? {
        val p = json.obj("properties") ?: return null
        val url = p.str("forecastHourly") ?: return null
        val rel = p.obj("relativeLocation")?.obj("properties")
        val place = rel?.let { r -> listOfNotNull(r.str("city"), r.str("state")).joinToString(", ").ifBlank { null } }
        return NwsPoint(url, place, p.str("timeZone"))
    }

    /** The hourly periods of a gridpoint's hourly forecast (asked for in SI units). */
    fun hourly(json: JsonElement): List<HourlyForecast> {
        val periods = json.obj("properties")?.get("periods") as? JsonArray ?: return emptyList()
        return periods.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val start = o.str("startTime")?.let(::instant) ?: return@mapNotNull null
            val temp = o.num("temperature") ?: return@mapNotNull null
            val unit = o.str("temperatureUnit")
            HourlyForecast(
                start = start,
                temperatureC = if (unit == "F") (temp - 32) * 5 / 9 else temp,
                humidity = o.obj("relativeHumidity")?.num("value")?.toInt(),
                windKmh = o.str("windSpeed")?.let(::windKmh),
                windDirection = o.str("windDirection")?.takeIf { it.isNotBlank() },
                precipitationChance = o.obj("probabilityOfPrecipitation")?.num("value")?.toInt(),
                summary = o.str("shortForecast").orEmpty(),
                isDaytime = (o["isDaytime"] as? JsonPrimitive)?.contentOrNull == "true",
            )
        }
    }

    /** "4 km/h", "10 to 15 km/h" (the higher end), or mph if that's what came back. */
    fun windKmh(text: String): Double? {
        val numbers = Regex("""\d+(\.\d+)?""").findAll(text).map { it.value.toDouble() }.toList()
        val top = numbers.maxOrNull() ?: return null
        return if (text.contains("mph")) top * 1.609344 else top
    }

    fun alerts(json: JsonElement): List<WeatherAlert> {
        val features = (json as? JsonObject)?.get("features") as? JsonArray ?: return emptyList()
        return features.mapNotNull { f -> alert(f) }
    }

    fun alert(feature: JsonElement): WeatherAlert? {
        val p = (feature as? JsonObject)?.obj("properties") ?: return null
        val id = p.str("id") ?: return null
        return WeatherAlert(
            id = id,
            event = p.str("event") ?: return null,
            severity = p.str("severity") ?: "Unknown",
            headline = p.str("headline"),
            description = unwrap(p.str("description").orEmpty()),
            instruction = p.str("instruction")?.let(::unwrap),
            area = p.str("areaDesc").orEmpty(),
            onset = (p.str("onset") ?: p.str("effective"))?.let(::instant),
            // "ends" is when the hazard ends; "expires" only when this message is replaced.
            ends = (p.str("ends") ?: p.str("expires"))?.let(::instant),
        )
    }

    /** The NWS wraps its text at 70 columns: rejoin the lines, keeping the paragraphs. */
    fun unwrap(text: String): String =
        text.trim().replace("\r\n", "\n").split(Regex("""\n\s*\n"""))
            .joinToString("\n\n") { it.replace(Regex("""\s*\n\s*"""), " ").trim() }

    /** The ZIP code area (2020 ZCTA) the Census geocoder puts a point in, or null (most wild land has none). */
    fun zcta(json: JsonElement): String? {
        val geos = json.obj("result")?.obj("geographies") ?: return null
        return geos.values.asSequence().flatMap { (it as? JsonArray).orEmpty() }
            .firstNotNullOfOrNull { (it as? JsonObject)?.str("ZCTA5") ?: (it as? JsonObject)?.str("GEOID") }
    }

    /** The EPA's daily UV forecast for a ZIP code: the index and the date it's for. */
    fun epaDaily(json: JsonElement): Pair<Int, LocalDate>? {
        val row = (json as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val index = row.str("UV_INDEX")?.toIntOrNull() ?: return null
        val date = row.str("DATE")?.let { runCatching { LocalDate.parse(it, EPA_DATE) }.getOrNull() } ?: return null
        return index to date
    }

    private val EPA_DATE = DateTimeFormatter.ofPattern("MMM/dd/yyyy", Locale.US)

    private fun instant(text: String): Instant? = runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

    private fun JsonElement.obj(key: String): JsonObject? = ((this as? JsonObject)?.get(key) as? JsonObject)
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull
}
