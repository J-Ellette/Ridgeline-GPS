/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.weather.WeatherParsing
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real NWS answers (public domain), trimmed, from Dec 5, 2026. */
class WeatherParsingTest {
    private fun fixture(name: String): JsonElement =
        Json.parseToJsonElement(javaClass.getResource("/weather/$name")!!.readText())

    @Test
    fun pointGivesTheHourlyForecastAndPlace() {
        val p = WeatherParsing.point(fixture("points.json"))!!
        assertEquals("https://api.weather.gov/gridpoints/BOU/54,74/forecast/hourly", p.hourlyUrl)
        assertEquals("Boulder, CO", p.place)
        assertEquals("America/Denver", p.timeZone)
    }

    @Test
    fun hourlyInSiUnits() {
        val hours = WeatherParsing.hourly(fixture("hourly.json"))
        assertEquals(3, hours.size)
        val first = hours.first()
        assertEquals(Instant.parse("2026-12-05T06:00:00Z"), first.start)
        assertEquals(3.0, first.temperatureC, 0.01)
        assertEquals(80, first.humidity)
        assertEquals(4.0, first.windKmh!!, 0.01)
        assertEquals("SW", first.windDirection)
        assertEquals(7, first.precipitationChance)
        assertEquals("Mostly Cloudy", first.summary)
    }

    @Test
    fun windRangesAndMph() {
        assertEquals(15.0, WeatherParsing.windKmh("10 to 15 km/h")!!, 0.0)
        assertEquals(16.09, WeatherParsing.windKmh("10 mph")!!, 0.01)
        assertNull(WeatherParsing.windKmh("calm"))
    }

    @Test
    fun alertsUseTheHazardsEnd() {
        val alerts = WeatherParsing.alerts(fixture("alerts.json"))
        assertEquals(2, alerts.size)
        val a = alerts.first()
        assertEquals("Winter Weather Advisory", a.event)
        assertEquals("Moderate", a.severity)
        // Ends (the hazard), not expires (this message).
        assertEquals(Instant.parse("2026-12-06T12:00:00Z"), a.ends)
        assertTrue(a.area.contains("Skagway"))
        assertTrue(a.description.isNotBlank())
        // The NWS's 70-column wrapping is undone; paragraphs stay.
        assertEquals(
            "* WHAT...Snow, 3 to 9 inches.\n\n* WHERE...Front Range.",
            WeatherParsing.unwrap("* WHAT...Snow, 3 to 9\ninches.\n\n* WHERE...Front Range."),
        )
    }

    @Test
    fun censusZipAndEpaUv() {
        val census = Json.parseToJsonElement(
            """{"result":{"input":{},"geographies":{"2020 Census ZIP Code Tabulation Areas":[{"GEOID":"80302","ZCTA5":"80302"}]}}}""",
        )
        assertEquals("80302", WeatherParsing.zcta(census))
        assertNull(WeatherParsing.zcta(Json.parseToJsonElement("""{"result":{"geographies":{"2020 Census ZIP Code Tabulation Areas":[]}}}""")))
        val uv = WeatherParsing.epaDaily(
            Json.parseToJsonElement("""[{"ZIP_CODE":"80302","CITY":"Boulder","STATE":"CO","UV_INDEX":"2","UV_ALERT":"0","DATE":"Dec/04/2026"}]"""),
        )
        assertNotNull(uv)
        assertEquals(2 to LocalDate.of(2026, 12, 4), uv)
        assertNull(WeatherParsing.epaDaily(Json.parseToJsonElement("""{"error": "The UV results could not be found for that location."}""")))
    }
}
