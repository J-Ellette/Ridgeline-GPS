/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.guardian.GuardianSources
import com.jamesellette.trailmaster.core.model.FireHotspot
import com.jamesellette.trailmaster.core.model.FloodCategory
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianArea
import com.jamesellette.trailmaster.core.model.GuardianSettings
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.AqiCategory
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Session D03: Guardian's feeds, asked about the area only, and what reaches it. */
class GuardianSourcesTest {
    private val server = MockWebServer()
    private val now = Instant.parse("2026-08-01T20:00:00Z")
    private val center = GeoPoint(38.58, -121.49)
    private val area = GuardianArea(center, 25 * GuardianSettings.METERS_PER_MILE)
    private val requests = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
    private var week = "{}"
    private var coastal: String? = null
    private var spots = emptyList<FireHotspot>()

    private fun at(milesEast: Double, milesNorth: Double = 0.0): GeoPoint =
        LoopPlanning.destination(LoopPlanning.destination(center, milesEast * GuardianSettings.METERS_PER_MILE, 90.0), milesNorth * GuardianSettings.METERS_PER_MILE, 0.0)

    private fun square(c: GeoPoint, d: Double = 0.01) =
        "[[[${c.longitude - d},${c.latitude - d}],[${c.longitude + d},${c.latitude - d}],[${c.longitude + d},${c.latitude + d}],[${c.longitude - d},${c.latitude + d}],[${c.longitude - d},${c.latitude - d}]]]"

    private lateinit var sources: GuardianSources

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.path.orEmpty()
                val body = when {
                    path.startsWith("/week") -> week
                    path.startsWith("/nws/points/") -> {
                        // Points east of the centre are in another fire zone.
                        val lon = path.substringAfterLast(',').toDouble()
                        val fire = if (lon > center.longitude + 0.2) "CAZ999" else "CAZ264"
                        """{"properties":{"forecastZone":"https://api.weather.gov/zones/forecast/CAZ017","county":"https://api.weather.gov/zones/county/CAC067","fireWeatherZone":"https://api.weather.gov/zones/fire/$fire"}}"""
                    }
                    path.startsWith("/nws/alerts/active") -> coastal ?: alerts()
                    path.startsWith("/fires") -> fires()
                    path.startsWith("/air") -> """{"features":[{"attributes":{"gridcode":4,"Unixtime":1785600000}}]}"""
                    path.startsWith("/nwps/gauges") -> gauges()
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        sources = GuardianSources(
            OkHttpClient(),
            Files.createTempDirectory("guardian").toFile(),
            Clock.fixed(now, ZoneOffset.UTC),
            GuardianSources.Urls(week = "$base/week", nws = "$base/nws", fires = "$base/fires", air = "$base/air", nwps = "$base/nwps"),
            { spots },
        )
    }

    @After
    fun tearDown() = server.shutdown()

    private fun alerts(): String {
        fun alert(id: String, event: String, geometry: String?, type: String = "Alert") =
            """{"geometry":${geometry ?: "null"},"properties":{"id":"$id","event":"$event","headline":"$event issued","areaDesc":"Here","status":"Actual","messageType":"$type","ends":"2026-08-02T03:00:00-07:00","references":[{"identifier":"old-$id"}]}}"""
        val near = """{"type":"Polygon","coordinates":${square(at(10.0))}}"""
        val far = """{"type":"Polygon","coordinates":${square(at(60.0))}}"""
        return """{"features":[${listOf(
            alert("rfw", "Red Flag Warning", null),
            alert("ffw-near", "Flash Flood Warning", near),
            alert("ffw-far", "Flash Flood Warning", far),
            alert("cancelled", "Fire Weather Watch", null, "Cancel"),
            alert("heat", "Excessive Heat Warning", null),
        ).joinToString(",")}]}"""
    }

    private fun fires(): String {
        fun f(id: String, type: String, c: GeoPoint) =
            """{"type":"Feature","geometry":{"type":"Polygon","coordinates":${square(c)}},"properties":{"poly_IRWINID":"$id","poly_IncidentName":"Fire $id","attr_IncidentSize":1200,"attr_PercentContained":10,"attr_IncidentTypeCategory":"$type"}}"""
        // The far one is in the box's corner but more than 25 miles away.
        return """{"type":"FeatureCollection","features":[${f("wf", "WF", at(5.0))},${f("rx", "RX", at(-8.0))},${f("corner", "WF", at(22.0, 22.0))}]}"""
    }

    private fun gauges(): String {
        fun g(id: String, cat: String, p: GeoPoint) =
            """{"lid":"$id","name":"River $id","latitude":${p.latitude},"longitude":${p.longitude},"status":{"observed":{"floodCategory":"$cat","primary":14.2,"primaryUnit":"ft","validTime":"2026-08-01T19:30:00Z"}}}"""
        return """{"gauges":[${g("MINOR1", "minor", at(3.0))},${g("DRY1", "no_flooding", at(2.0))},${g("ACT1", "action", at(1.0))},${g("FAR1", "major", at(22.0, 22.0))}]}"""
    }

    @Test
    fun weeklyMapCacheSurvivesFailedRefreshAndFiltersOldEvents() = runTest {
        fun quake(id: String, mag: Double, age: Long) =
            """{"id":"$id","geometry":{"type":"Point","coordinates":[-121.5,38.6,7.5]},"properties":{"type":"earthquake","time":${now.minusSeconds(age).toEpochMilli()},"mag":$mag}}"""
        week = """{"metadata":{"generated":${now.minusSeconds(1800).toEpochMilli()}},"features":[${quake("ok",3.1,36000)},${quake("small",2.4,36000)},${quake("old",6.0,700000)}]}"""
        assertNull(sources.earthquakeWeek(false))
        val fresh = requireNotNull(sources.earthquakeWeek(true))
        assertEquals("ok", fresh.events.single().id)
        assertTrue(fresh.geoJson().contains(""""mag":3.1"""))
        week = """{"error":"offline"}"""
        assertEquals(fresh, sources.earthquakeWeek(true))
        assertEquals(fresh, sources.earthquakeWeek(false))
        assertEquals(2, requests.count { it.path!!.startsWith("/week") })
    }

    @Test
    fun tideSectionsShowOnlyLiveTsunamiAlertsOnce() = runTest {
        fun feature(event: String, seconds: Long) =
            """{"geometry":null,"properties":{"id":"$event","event":"$event","senderName":"NWS","status":"Actual","messageType":"Alert","expires":"${now.plusSeconds(seconds)}"}}"""
        coastal = """{"features":[${feature("Tsunami Advisory", 100)},${feature("Tsunami Warning", 300)},${feature("Red Flag Warning", 300)}]}"""
        val section = listOf(listOf(at(1.0), at(2.0), at(3.0)))
        val active = sources.coastalAlerts(section)
        assertEquals(listOf("Tsunami Warning", "Tsunami Advisory"), active.alerts.map { it.event })
        assertTrue(!active.incomplete)
        coastal = """{"features":[${feature("Tsunami Warning", -1)}]}"""
        assertTrue(sources.coastalAlerts(section).alerts.isEmpty())
        coastal = """{"error":"unavailable"}"""
        assertTrue(sources.coastalAlerts(section).incomplete)
    }

    @Test
    fun warnings_byTheAreasZones_polygonsOnlyWhereTheyReach() = runTest {
        val found = sources.warnings(area, GuardianSettings.NWS_EVENTS).alerts
        assertEquals(setOf("rfw", "ffw-near"), found.map { it.id }.toSet())
        assertEquals(listOf("old-rfw"), found.first { it.id == "rfw" }.references)
        val query = requests.last { it.path!!.startsWith("/nws/alerts/active") }.requestUrl!!
        val zones = query.queryParameter("zone")!!.split(',').toSet()
        // Each place's forecast zone, county and fire zone, the east side's own fire zone included.
        assertEquals(setOf("CAZ017", "CAC067", "CAZ264", "CAZ999"), zones)
        assertEquals(GuardianSettings.NWS_EVENTS.joinToString(","), query.queryParameter("event"))
        // 17 places in the area, each looked up once; asked again, the zones come from the phone.
        val lookups = requests.count { it.path!!.startsWith("/nws/points/") }
        assertTrue("lookups: $lookups", lookups in 1..17)
        sources.warnings(area, GuardianSettings.NWS_EVENTS)
        assertEquals(lookups, requests.count { it.path!!.startsWith("/nws/points/") })
    }

    @Test
    fun fires_wildfiresInTheArea_notBurnsOrTheBoxCorners() = runTest {
        val (fires, all) = sources.fires(area)
        assertEquals(listOf("wf"), fires.map { it.fire.id })
        assertEquals(3, all.size)
        val q = requests.last().requestUrl!!
        assertEquals("esriGeometryEnvelope", q.queryParameter("geometryType"))
        val box = q.queryParameter("geometry")!!.split(',').map { it.toDouble() }
        assertTrue(box[0] < center.longitude && box[2] > center.longitude && box[1] < center.latitude && box[3] > center.latitude)
    }

    @Test
    fun hotspots_newConfidentAndNotAtAMappedFireOrBurn() = runTest {
        val (_, perimeters) = sources.fires(area)
        fun spot(p: GeoPoint, conf: String = "n", age: Duration = Duration.ofHours(2)) = FireHotspot(p, now.minus(age), "NOAA-20", conf, 5.0)
        spots = listOf(
            spot(at(-15.0, 10.0)),
            spot(at(-8.0)), // at the prescribed burn
            spot(at(12.0, -3.0), conf = "l"),
            spot(at(0.0, 15.0), age = Duration.ofHours(30)),
            spot(at(40.0)), // outside the area
        )
        val found = sources.hotspots(area, perimeters)!!
        assertEquals(1, found.keys.size)
        assertTrue(found.keys.single().startsWith(String.format(Locale.ROOT, "spot:%.4f", at(-15.0, 10.0).latitude)))
        spots = listOf(spot(at(-8.0)))
        assertNull(sources.hotspots(area, perimeters))
    }

    @Test
    fun air_andFloods() = runTest {
        assertEquals(AqiCategory.UNHEALTHY, sources.air(center)!!.category)
        val q = requests.last().requestUrl!!
        assertEquals("esriGeometryPoint", q.queryParameter("geometryType"))
        assertEquals("false", q.queryParameter("returnGeometry"))
        val floods = sources.floods(area)
        assertEquals(listOf("MINOR1"), floods.map { it.gaugeId })
        assertEquals(FloodCategory.MINOR, floods.single().category)
        assertEquals(14.2, floods.single().stageFeet!!, 0.01)
    }
}
