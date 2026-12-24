/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.guardian

import com.jamesellette.trailmaster.core.data.guardian.LocalFeed
import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.testing.WorkManagerTestInitHelper
import com.jamesellette.trailmaster.core.data.guardian.GuardianSources
import com.jamesellette.trailmaster.core.data.navigation.TimedPosition
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianNotice
import com.jamesellette.trailmaster.core.model.GuardianSettings
import com.jamesellette.trailmaster.core.model.GuardianWarning
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.UnitSystem
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * Session D03's "done when": with Guardian on, a test NWS warning and a test fire within the area each send
 * one notification, and nothing comes from outside it.
 */
@RunWith(AndroidJUnit4::class)
class GuardianWatchTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    private val home = GeoPoint(38.58, -121.49)
    private var here = home
    private var onLocate: () -> Unit = {}
    private var now = Instant.parse("2026-08-01T20:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = now
    }

    // What the fake feeds hold, all near home.
    private var quakeFeatures = ""
    private var pointFeatures = ""
    private var civil = ""
    private var cancellations = ""
    private var stateDown = false
    private var jefferson = ""
    private var oregon = ""
    private var zoneDown = false
    private var stateFeatures = ""
    private val warnings = mutableListOf<String>()
    private val fires = mutableListOf<Pair<String, Double>>()
    private val posted = mutableListOf<Pair<GuardianNotice, GuardianText.Line>>()

    private fun nearHome(milesEast: Double) = LoopPlanning.destination(home, milesEast * GuardianSettings.METERS_PER_MILE, 90.0)

    private lateinit var watch: GuardianWatch

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = when {
                    // Home's zone is CAZ264; anywhere far away (north of 40°) is another zone.
                    path.startsWith("/nws/points/") -> {
                        val lat = path.substringAfter("/points/").substringBefore(',').toDouble()
                        if (zoneDown && lat > 38.7) return MockResponse().setResponseCode(503)
                        val zone = if (lat < 40) "CAZ264" else "ORZ999"
                        """{"properties":{"fireWeatherZone":"https://api.weather.gov/zones/fire/$zone"}}"""
                    }
                    path.startsWith("/nws/alerts?") -> """{"features":[$cancellations]}"""
                    path.startsWith("/nws/alerts/active") -> {
                        val ours = request.requestUrl!!.queryParameter("zone")!!.contains("CAZ264")
                        if (civil.isNotBlank()) return MockResponse().setBody("""{"features":[$civil]}""")
                        val list = if (ours) warnings else emptyList()
                        """{"features":[${list.joinToString(",") { id ->
                            """{"geometry":null,"properties":{"id":"$id","event":"Red Flag Warning","headline":"Red Flag Warning until 8 PM","status":"Actual","messageType":"Alert"}}"""
                        }}]}"""
                    }
                    path.startsWith("/quakes") -> """{"features":[$quakeFeatures]}"""
                    path.startsWith("/levels") -> """{"features":[{"attributes":{"GACC_ABBR":"ONCC","GACC_NAME_ALT":"Northern California","GACC_LEVEL":4}},{"attributes":{"GACC_ABBR":"NICC","GACC_LEVEL":2}}]}"""
                    path.startsWith("/regions") -> """{"features":[{"attributes":{"GACCAbbrev":"ONCC"}}]}"""
                    path.startsWith("/points") -> """{"features":[$pointFeatures]}"""
                    path.startsWith("/local/tarpon-springs-fl") && stateDown ->
                        return MockResponse().setResponseCode(503)
                    path.startsWith("/local/") && !path.startsWith("/local/jefferson-wa") ->
                        """{"features":[]}"""
                    path.startsWith("/local/jefferson-wa") -> if (stateDown) return MockResponse().setResponseCode(503)
                        else """{"features":[$jefferson]}"""
                    path.startsWith("/oregon") -> if (stateDown) return MockResponse().setResponseCode(503)
                        else """{"features":[$oregon]}"""
                    path.startsWith("/state") -> if (stateDown) return MockResponse().setResponseCode(503)
                        else """{"features":[$stateFeatures]}"""
                    path.startsWith("/fires") -> """{"type":"FeatureCollection","features":[${fires.joinToString(",") { (id, acres) ->
                        val c = nearHome(6.0)
                        val d = 0.01
                        """{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[${c.longitude - d},${c.latitude - d}],[${c.longitude + d},${c.latitude - d}],[${c.longitude + d},${c.latitude + d}],[${c.longitude - d},${c.latitude - d}]]]},"properties":{"poly_IRWINID":"$id","poly_IncidentName":"Test Fire","attr_IncidentSize":$acres,"attr_PercentContained":0,"attr_IncidentTypeCategory":"WF"}}"""
                    }}]}"""
                    path.startsWith("/air") -> """{"features":[{"attributes":{"gridcode":1,"Unixtime":1785600000}}]}"""
                    path.startsWith("/nwps/gauges") -> """{"gauges":[]}"""
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val sources = GuardianSources(
            OkHttpClient(),
            Files.createTempDirectory("guardian-sources").toFile(),
            clock,
            GuardianSources.Urls(nws = "$base/nws", fires = "$base/fires", air = "$base/air", nwps = "$base/nwps", points = "$base/points", california = "$base/state", oregon = "$base/oregon", localOverrides = LocalFeed.all.associate { it.key to "$base/local/${it.key}" }, quakes = "$base/quakes", levels = "$base/levels", regions = "$base/regions"),
            { emptyList() },
        )
        watch = GuardianWatch(
            context,
            sources,
            { onLocate(); TimedPosition(here, now) },
            { UnitSystem.IMPERIAL },
            clock,
            { notice, line -> posted += notice to line },
            pilot = { _, _ -> }, // Never contact Firebase from a test.
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        watch.setOn(false)
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    @Test
    fun androidAndReviewPanelUseSameExerciseText() {
        val report = GuardianWarning("exercise", "Evacuation Immediate", "Exercise only", "Practice area", null,
            issuer = "Exercise agency", message = "Exercise only\nPractice message\nTraining instruction")
        val line = GuardianText(context, UnitSystem.IMPERIAL, 25).notice(GuardianNotice(report))
        val expected = requireNotNull(javaClass.getResourceAsStream("/guardian-exercise.txt"))
            .bufferedReader().use { it.readLines().joinToString("\n") }
        assertEquals(expected, line.title + "\n" + line.text + "\n\n" + context.getString(R.string.guardian_not_official))
    }

    @Test
    fun manualResourcesAreLocalAndRequireACheckedPlace() {
        val sites = mapOf(
            LocalResource.MISSOULA to GeoPoint(46.87, -114.0),
            LocalResource.WASHOE to GeoPoint(39.53, -119.81),
            LocalResource.WASHINGTON_UT to GeoPoint(37.1, -113.58),
            LocalResource.DOUGLAS_NV to GeoPoint(38.85, -119.65),
            LocalResource.POCATELLO to GeoPoint(42.87, -112.45),
            LocalResource.DAVIS to GeoPoint(41.06, -111.97),
            LocalResource.WASHINGTON to GeoPoint(47.5, -120.5),
        )
        for ((link, point) in sites) {
            val status = GuardianStatus(latitude = point.latitude, longitude = point.longitude, checkedAt = 1L)
            assertEquals(listOf(link), status.localResources(16093.0))
            assertTrue(status.copy(noPlace = true).localResources(16093.0).isEmpty())
            assertTrue(status.copy(checkedAt = null).localResources(16093.0).isEmpty())
        }
        assertTrue(GuardianStatus(latitude = 38.58, longitude = -121.49, checkedAt = 1L).localResources(40234.0).isEmpty())
    }

    @Test
    fun overlapNeedsMatchingActionAndNearbyTimesAndCountsEachPollOnce() {
        val order = com.jamesellette.trailmaster.core.model.GuardianWarning(
            "local", "Level 3 - GO NOW", null, null, null, issued = now)
        val nws = order.copy(id = "nws", event = "Evacuation Immediate", issued = now.plusSeconds(900))
        val local = listOf(order, order.copy(id = "second"))
        val paired = RegionalChecks().record(local, listOf(nws, nws))
        assertEquals(1, paired.both)
        assertEquals(1, paired.possibleOverlap)
        for (other in listOf(nws.copy(issued = null), nws.copy(issued = now.minusSeconds(901)),
            nws.copy(event = "Shelter In Place Warning"))) {
            val unrelated = paired.record(local, listOf(other))
            assertEquals(2, unrelated.both)
            assertEquals(1, unrelated.possibleOverlap)
        }
        assertEquals(0, RegionalChecks().record(listOf(order.copy(event = "Level 2 - Get Set")), listOf(nws)).possibleOverlap)
        assertEquals(1, RegionalChecks().record(listOf(order.copy(event = "Shelter In Place")),
            listOf(nws.copy(event = "Shelter In Place Warning"))).possibleOverlap)
    }

    @Test
    fun floridaStateCheckContinuesDuringMunicipalOutage() = runTest {
        here = GeoPoint(28.15, -82.76)
        watch.setOn(true)
        val state = "Florida Division of Emergency Management"
        val city = "Tarpon Springs, FL"
        stateDown = true
        watch.check()
        assertTrue(city in watch.status.value.missedSources)
        assertEquals(setOf(state), watch.status.value.regionalChecks.keys)
        val first = watch.status.value.warningChecks
        assertEquals(setOf("NWS", state, city), first.keys)
        assertEquals(null, first.getValue(city).matches)
        assertEquals(null, first.getValue(city).lastComplete)
        assertEquals(0, first.getValue(state).matches)
        stateDown = false
        watch.check()
        assertTrue(city !in watch.status.value.missedSources)
        assertEquals(2, watch.status.value.regionalChecks.getValue(state).neither)
        assertEquals(1, watch.status.value.regionalChecks.getValue(city).neither)
        val recovered = watch.status.value.warningChecks.getValue(city)
        assertEquals(now.toEpochMilli(), recovered.lastComplete)
        assertEquals(0, recovered.matches)
        now = now.plusSeconds(300)
        stateDown = true
        watch.check()
        val failed = watch.status.value.warningChecks.getValue(city)
        assertEquals(recovered.lastComplete, failed.lastComplete)
        assertEquals(null, failed.matches)
        watch.setOn(false)
        assertTrue(watch.status.value.warningChecks.isEmpty())
    }

    @Test
    fun jeffersonPublicOrdersRespectScopeFreshnessAndOutages() = runTest {
        here = GeoPoint(47.9, -123.0)
        watch.setOn(true)
        watch.check()
        val time = now.toEpochMilli()
        val order = """{"geometry":{"type":"Polygon","coordinates":[[[-123.1,47.8],[-122.9,47.8],[-122.9,48.0],[-123.1,48.0],[-123.1,47.8]]]},"properties":{"GlobalID":"{ABC}","evactype":"Level 2","dateissued":$time,"EditDate":$time,"activeincid":"Yes","publicview":"Yes"}}"""
        for (ignored in listOf(order.replace("Level 2", "Clear"), order.replace("Level 2", "Notice"),
            order.replace("publicview\":\"Yes", "publicview\":\"No"), order.replace("activeincid\":\"Yes", "activeincid\":\"No"),
            order.replace("-123.", "-120.").replace("-122.", "-119."),
            order.replace("\"EditDate\"", "\"enddate\":$time,\"EditDate\""))) {
            jefferson = ignored
            assertEquals(0, watch.check())
            assertTrue(watch.status.value.items.isEmpty())
            assertTrue(watch.status.value.missedSources.isEmpty())
        }
        jefferson = "$order,$order"
        assertEquals(1, watch.check())
        assertEquals("Jefferson County, WA", watch.status.value.items.single().source)
        assertEquals(0, watch.check())
        fun counts() = watch.status.value.regionalChecks.getValue("Jefferson County, WA")
        assertEquals(2, counts().regionalOnly)
        // This watch also reaches King's query envelope. Its empty feed must stay independent.
        assertEquals(setOf("Jefferson County, WA", "King County, WA"), watch.status.value.regionalChecks.keys)
        assertEquals(0, watch.status.value.regionalChecks.getValue("King County, WA").regionalOnly)
        civil = """{"geometry":null,"properties":{"status":"Actual","messageType":"Alert","event":"Evacuation Immediate","id":"nws-1","senderName":"County Sheriff","expires":"${now.plusSeconds(900)}","affectedZones":["ORZ999"]}}"""
        assertEquals(1, watch.check())
        assertEquals(1, counts().both)
        assertEquals(1, watch.status.value.regionalChecks.getValue("King County, WA").nwsOnly)
        assertEquals(2, watch.status.value.items.size)
        jefferson = ""
        assertEquals(0, watch.check())
        assertEquals(1, counts().nwsOnly)
        stateDown = true
        assertEquals(0, watch.check())
        assertEquals(1, counts().nwsOnly)
        stateDown = false
        civil = ""
        jefferson = order.replace("Level 2", "Level 3")
        assertEquals(1, watch.check())
        stateDown = true
        assertEquals(0, watch.check())
        assertTrue("Jefferson County, WA" in watch.status.value.missedSources)
        stateDown = false
        assertEquals(0, watch.check())
        val before = counts()
        for (bad in listOf(order.replace("Level 2", "Unknown"), order.replace("$time", "${time - 90000000}"))) {
            jefferson = bad
            assertEquals(0, watch.check())
            assertTrue("Jefferson County, WA" in watch.status.value.missedSources)
        }
        assertEquals(before, counts())
        assertTrue(watch.status.value.warningChecks.getValue("Jefferson County, WA").incomplete)
    }

    @Test
    fun oregonWarningEscalatesAndDoesNotRepeatAfterOutage() = runTest {
        here = GeoPoint(44.0, -121.0)
        watch.setOn(true)
        watch.check()
        fun zone(level: Int, edited: Instant = now) =
            """{"geometry":{"type":"Polygon","coordinates":[[[-121.1,43.9],[-120.9,43.9],[-120.9,44.1],[-121.1,44.1],[-121.1,43.9]]]},"properties":{"County":"Deschutes","GlobalID":"{ABC}","Fire_Evacuation_Level":$level,"last_edited_date":${edited.toEpochMilli()}}}"""
        oregon = zone(2).replace("-121.", "-119.").replace("-120.", "-118.")
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.items.isEmpty())
        oregon = zone(2)
        assertEquals(1, watch.check())
        assertEquals("Oregon OEM", watch.status.value.items.single().source)
        assertEquals(0, watch.check())
        oregon = zone(3)
        assertEquals(1, watch.check())
        stateDown = true
        assertEquals(0, watch.check())
        assertTrue("Oregon OEM" in watch.status.value.missedSources)
        stateDown = false
        assertEquals(0, watch.check())
        oregon = zone(9)
        assertEquals(0, watch.check())
        assertTrue("Oregon OEM" in watch.status.value.missedSources)
        oregon = zone(3, now.minusSeconds(90000))
        assertEquals(0, watch.check())
        assertTrue("Oregon OEM" in watch.status.value.missedSources)
        assertTrue(watch.status.value.history.none { it.cancelled })
    }

    @Test
    fun earthquakeDistanceAgeAndTsunamiFlag() = runTest {
        watch.setOn(true)
        assertEquals(0, watch.check())
        fun quake(id: String, mag: Double, miles: Double, age: Long = 10, pager: String = "green"): String {
            val point = nearHome(miles)
            return """{"id":"$id","geometry":{"type":"Point","coordinates":[${point.longitude},${point.latitude},12.5]},"properties":{"type":"earthquake","mag":$mag,"time":${now.minusSeconds(age).toEpochMilli()},"alert":"$pager","tsunami":1}}"""
        }
        quakeFeatures = listOf(quake("big",5.0,50.0), quake("small",3.0,5.0), quake("far",5.0,110.0),
            quake("old",6.5,10.0,3601), quake("remote",7.0,300.0,pager="red")).joinToString(",")
        assertEquals(1, watch.check())
        val item = watch.status.value.items.single()
        assertEquals("quake:big", item.key)
        assertTrue(item.title.contains("50 mi E"))
        assertTrue(item.detail!!.contains("tsunami.gov"))
        assertEquals("https://earthquake.usgs.gov/earthquakes/eventpage/big", item.eventUrl)
        quakeFeatures += "," + quake("near",4.0,5.0) + "," + quake("impact",4.8,120.0,pager="yellow")
        assertEquals(2, watch.check())
        assertEquals(0, watch.check())
        watch.setKind(GuardianKind.EARTHQUAKES, false)
        quakeFeatures = quake("disabled",6.0,10.0)
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.items.isEmpty())
    }

    @Test
    fun severityAlwaysWinsAndUnknownDistancesRemainVisible() {
        val far = GuardianItem(com.jamesellette.trailmaster.core.model.GuardianKind.WARNINGS,
            "far", "Warning", issued = 20, distanceMeters = 500.0)
        val near = far.copy(key = "near", issued = 10, distanceMeters = 5.0)
        val unknown = far.copy(key = "unknown", issued = 30, distanceMeters = null)
        val urgent = unknown.copy(key = "urgent", severity = "Extreme")
        val rows = listOf(near, far, unknown, urgent)
        assertEquals(listOf(urgent, near, far, unknown), GuardianInbox.ordered(rows, true))
        assertEquals(listOf(urgent, unknown, far, near), GuardianInbox.ordered(rows, false))
    }

    @Test
    fun inboxKeepsVersionsAndRequiresExplicitCancellation() = runTest {
        watch.setOn(true)
        fun report(id: String, type: String, ref: String) =
            """{"geometry":null,"properties":{"status":"Actual","messageType":"$type","senderName":"County Sheriff","event":"Evacuation Immediate","id":"$id","references":[{"identifier":"$ref"}],"expires":"${now.plusSeconds(900)}","affectedZones":["CAZ264"]}}"""
        civil = report("a", "Alert", "")
        watch.check()
        val first = watch.status.value.items.single()
        watch.markRead(first.key, first.firstSeen)
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.items.single().read)
        civil = report("b", "Update", "a")
        watch.check()
        val update = watch.status.value.items.single()
        assertTrue(!update.read && update.thread == "a")
        civil = ""
        watch.check()
        assertTrue(watch.status.value.history.none { it.cancelled })
        cancellations = report("c", "Cancel", "b")
        assertEquals(0, watch.check())
        assertEquals("a", watch.status.value.history.single { it.cancelled }.thread)
        assertTrue(watch.status.value.history.single { it.key == "a" }.read)
        watch.setOn(false)
        assertTrue(watch.status.value.history.isEmpty())
    }

    @Test
    fun pointAndCivilAlertNotifyOnceDespiteStateOutage() = runTest {
        watch.setOn(true)
        stateDown = true
        assertEquals(0, watch.check())
        assertEquals(listOf("Cal OES"), watch.status.value.missedSources)
        assertEquals(2, watch.status.value.nationalLevel)
        assertEquals(4, watch.status.value.regionalLevel)
        fun point(id: String, lon: Double, category: String) =
            """{"geometry":{"type":"Point","coordinates":[$lon,38.58]},"properties":{"IncidentTypeCategory":"$category","IrwinID":"$id","ActiveFireCandidate":1,"IncidentName":"Oak","IncidentSize":2.5,"FireDiscoveryDateTime":${now.toEpochMilli()}}}"""
        pointFeatures = listOf(point("{ABC}", -121.48, "WF"), point("rx", -121.48, "RX"), point("far", -118.0, "WF")).joinToString(",")
        fun alert(id: String, zone: String, expiry: Instant) =
            """{"geometry":null,"properties":{"status":"Actual","messageType":"Alert","event":"Evacuation Immediate","id":"$id","senderName":"County Sheriff","description":"Leave via Pine Road.","instruction":"Use Gate 2.","expires":"$expiry","affectedZones":["https://api.weather.gov/zones/fire/$zone"]}}"""
        civil = listOf(alert("go", "CAZ264", now.plusSeconds(900)), alert("far", "ORZ999", now.plusSeconds(900)), alert("old", "CAZ264", now)).joinToString(",")
        assertEquals(2, watch.check())
        assertEquals(setOf("go", "fire:abc"), posted.map { it.first.report.key }.toSet())
        val details = watch.status.value.items.associate { it.key to it.detail.orEmpty() }
        assertTrue(details.getValue("go").contains("County Sheriff\nLeave via Pine Road.\nUse Gate 2.\nExpires"))
        assertTrue(details.getValue("fire:abc").contains("NIFC WFIGS"))
        assertTrue(details.getValue("fire:abc").contains("2.5 acres"))
        fires += "abc" to 2.5
        assertEquals(0, watch.check())
        assertEquals(2, watch.status.value.items.size)
        stateDown = false
        now += Duration.ofHours(1)
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.missedSources.isEmpty())
        assertEquals(1, watch.status.value.items.size)
    }

    @Test
    fun pushRequiresLocalConfirmationAndSharesTheHourlyNotificationMemory() = runTest {
        val data = mapOf("type" to "guardian_nws_refresh", "id" to "abc", "zone" to "CAZ264",
            "deadline" to now.plusSeconds(300).toEpochMilli().toString())
        assertEquals(0, watch.checkPush(data))
        watch.setOn(true)
        watch.setPush(true)
        watch.check()
        assertEquals(0, watch.checkPush(data))
        civil = """{"geometry":null,"properties":{"status":"Actual","messageType":"Alert","event":"Evacuation Immediate","id":"abc","senderName":"County Sheriff","expires":"${now.plusSeconds(900)}","affectedZones":["CAZ264"]}}"""
        assertEquals(0, watch.checkPush(data + ("deadline" to now.toEpochMilli().toString())))
        assertEquals(0, watch.checkPush(data + ("type" to "other")))
        assertEquals(0, watch.checkPush(data + ("id" to "not-local")))
        assertEquals(1, watch.checkPush(data))
        assertEquals(0, watch.checkPush(data))
        assertEquals(0, watch.check())
        assertEquals("abc", posted.single().first.report.key)
        civil = civil.replace("abc", "def")
        assertEquals(1, watch.check())
        assertEquals(0, watch.checkPush(data + ("id" to "def")))
        assertEquals(2, posted.size)
    }

    @Test
    fun queuedRefreshCannotConsumeAnAlertAfterOptOutOrZoneChange() = runTest {
        watch.setOn(true)
        watch.setPush(true)
        watch.check()
        val data = mapOf("type" to "guardian_nws_refresh", "id" to "queued", "zone" to "CAZ264",
            "deadline" to now.plusSeconds(300).toEpochMilli().toString())
        civil = """{"geometry":null,"properties":{"status":"Actual","messageType":"Alert","event":"Evacuation Immediate","id":"queued","senderName":"County Sheriff","expires":"${now.plusSeconds(900)}","affectedZones":["CAZ264"]}}"""
        val before = server.requestCount
        assertEquals(0, watch.checkPush(data - "zone"))
        assertEquals(0, watch.checkPush(data + ("zone" to "ORZ999")))
        assertEquals(before, server.requestCount)
        onLocate = { watch.setPush(false) }
        assertEquals(0, watch.checkPush(data))
        onLocate = {}
        assertTrue(!watch.pushEnabled.value)
        assertEquals(0, watch.checkPush(data))
        assertTrue(posted.isEmpty())
        // Lite polling must still find the warning exactly once.
        assertEquals(1, watch.check())
        assertEquals(0, watch.check())
        assertEquals("queued", posted.single().first.report.key)
    }

    @Test
    fun queuedRefreshCannotNotifyACancelledReport() = runTest {
        watch.setOn(true)
        watch.setPush(true)
        watch.check()
        cancellations = """{"geometry":null,"properties":{"status":"Actual","messageType":"Cancel","senderName":"County Sheriff","event":"Evacuation Immediate","id":"cancel","references":[{"identifier":"queued"}],"expires":"${now.plusSeconds(900)}","affectedZones":["CAZ264"]}}"""
        val data = mapOf("type" to "guardian_nws_refresh", "id" to "queued", "zone" to "CAZ264",
            "deadline" to now.plusSeconds(300).toEpochMilli().toString())
        assertEquals(0, watch.checkPush(data))
        assertTrue(posted.isEmpty())
    }

    @Test
    fun radiusChangeClearsPushTopicsBeforeTheConnectedRefresh() = runTest {
        watch.setOn(true)
        watch.setPush(true)
        watch.check()
        assertTrue(watch.acceptsTopic("CAZ264"))
        watch.setRadius(10)
        assertTrue(!watch.acceptsTopic("CAZ264"))
        watch.check()
        assertTrue(watch.acceptsTopic("CAZ264"))
    }

    @Test
    fun aMissingZoneDoesNotDropOtherWarnings() = runTest {
        zoneDown = true
        watch.setOn(true)
        watch.check()
        warnings += "new"
        assertEquals(1, watch.check())
        assertEquals(listOf("NWS (partial)"), watch.status.value.missedSources)
        zoneDown = false
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.missedSources.isEmpty())
    }

    @Test
    fun civilPolygonTakesPriorityOverZoneAndExcludesHoles() = runTest {
        watch.setOn(true)
        watch.check()
        val shell = "[[-125,35],[-117,35],[-117,42],[-125,42],[-125,35]]"
        val hole = "[[-123,37],[-120,37],[-120,40],[-123,40],[-123,37]]"
        fun alert(id: String, rings: String) =
            """{"geometry":{"type":"Polygon","coordinates":[$rings]},"properties":{"status":"Actual","messageType":"Alert","event":"Shelter In Place Warning","id":"$id","senderName":"County","description":"Stay indoors.","expires":"${now.plusSeconds(600)}","affectedZones":["CAZ264"]}}"""
        civil = alert("excluded", "$shell,$hole") + "," + alert("inside", shell)
        assertEquals(1, watch.check())
        assertEquals("inside", posted.single().first.report.key)
        assertEquals(0, watch.check())
    }

    @Test
    fun stateOrderMustReachTheAreaAndBeCurrent() = runTest {
        watch.setOn(true)
        assertEquals(0, watch.check())
        fun zone(id: String, lon: Double, age: Long) =
            """{"geometry":{"type":"Polygon","coordinates":[[[$lon,38.58],[$lon,38.60],[${lon + 0.02},38.60],[$lon,38.58]]]},"properties":{"COUNTY":"Sacramento","ZONE_ID":"$id","STATUS":"Evacuation Order","PUBLIC_INFO":"Follow deputies.","EDIT_DATE":${now.minusSeconds(age).toEpochMilli()}}}"""
        stateFeatures = zone("A", -121.48, 60) + "," + zone("B", -118.0, 60)
        assertEquals(1, watch.check())
        assertTrue(watch.status.value.items.single().detail!!.contains("Cal OES"))
        assertEquals(0, watch.check())
        stateFeatures = zone("old", -121.48, 90000) + "," + zone("C", -121.48, 20)
        assertEquals(1, watch.check())
        assertEquals(listOf("Cal OES"), watch.status.value.missedSources)
        assertTrue(watch.status.value.items.single().key.endsWith(":C"))
        stateFeatures = zone("old", -121.48, 90000)
        assertEquals(0, watch.check())
        assertEquals(listOf("Cal OES"), watch.status.value.missedSources)
        // A county's trial order in the live layer is not an order, nor a gap in the feed.
        stateFeatures = zone("trial", -121.48, 20).replace("\"STATUS\"", "\"NOTES\":\"This is a test\",\"STATUS\"")
        assertEquals(0, watch.check())
        assertTrue(watch.status.value.missedSources.isEmpty())
        stateFeatures = zone("flood", -121.48, 20).replace("\"STATUS\"", "\"NOTES\":\"Flooding\",\"STATUS\"")
        assertEquals(1, watch.check())
    }

    @Test
    fun offByDefault_andChecksNothingWhenOff() = runTest {
        assertEquals(false, watch.settings.value.on)
        warnings += "w1"
        assertEquals(0, watch.check())
        assertTrue(posted.isEmpty())
    }

    @Test
    fun aTestWarningAndATestFire_eachNotifyOnce_andNothingFromOutside() = runTest {
        watch.setOn(true)
        // What's there when Guardian is turned on is listed, not notified.
        fires += "old" to 300.0
        assertEquals(0, watch.check())
        assertEquals(listOf("fire:old"), watch.status.value.items.map { it.key })

        now += Duration.ofHours(1)
        warnings += "w1"
        fires += "new" to 40.0
        assertEquals(2, watch.check())
        assertEquals(setOf(GuardianKind.WARNINGS, GuardianKind.FIRES), posted.map { it.first.report.kind }.toSet())
        assertEquals("Red Flag Warning near you", posted.first { it.first.report is GuardianWarning }.second.title)
        assertEquals("New fire within 25 miles: Test Fire", posted.first { it.first.report.kind == GuardianKind.FIRES }.second.title)

        // The next check: still active, not told again.
        now += Duration.ofHours(1)
        assertEquals(0, watch.check())
        assertEquals(2, posted.size)
        assertEquals(3, watch.status.value.items.size)

        // Far away (another state): nothing from home's area reaches you.
        here = GeoPoint(44.0, -121.3)
        now += Duration.ofHours(1)
        warnings += "w2"
        fires += "another" to 500.0
        assertEquals(0, watch.check())
        assertEquals(2, posted.size)
        assertTrue(watch.status.value.items.isEmpty())
        assertEquals(4, watch.status.value.checksToday)
    }

    @Test
    fun theSmallerArea_leavesOutAFireBeyondIt() = runTest {
        watch.setRadius(10)
        watch.setOn(true)
        watch.check()
        // The test fire is 6 miles east: inside 10 miles.
        fires += "near" to 40.0
        now += Duration.ofHours(1)
        assertEquals(1, watch.check())
        assertEquals("New fire within 10 miles: Test Fire", posted.single().second.title)
    }

    @Test
    fun turnedOffAndOn_startsAfresh() = runTest {
        watch.setOn(true)
        watch.check()
        warnings += "w1"
        now += Duration.ofHours(1)
        assertEquals(1, watch.check())
        watch.setOn(false)
        assertTrue(watch.status.value.items.isEmpty())
        watch.setOn(true)
        // On again: the first check lists, the warning already there isn't notified again.
        assertEquals(0, watch.check())
        assertEquals(1, watch.status.value.items.size)
    }

    @Test
    fun everyNotification_saysItIsntAnOfficialEvacuationWarning() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notice = GuardianNotice(GuardianWarning("w1", "Red Flag Warning", "Red Flag Warning until 8 PM", null, null))
        GuardianNotifications.post(context, notice, GuardianText.Line("Red Flag Warning near you", "Red Flag Warning until 8 PM"))
        val nm = context.getSystemService(NotificationManager::class.java)
        val n = shadowOf(nm).allNotifications.single()
        val big = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(big, big.contains("Guardian isn't an official evacuation warning. Follow local authorities and emergency alerts."))
        assertEquals(GuardianNotifications.CHANNEL, n.channelId)
    }

    @Test
    fun twoAlerts_areGroupedUnderASummaryThatOpensGuardian() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        GuardianNotifications.post(
            context,
            GuardianNotice(GuardianWarning("w1", "Red Flag Warning", "Red Flag Warning until 8 PM", null, null)),
            GuardianText.Line("Red Flag Warning near you", "Red Flag Warning until 8 PM"),
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        assertEquals("one alert needs no summary", 1, shadowOf(nm).allNotifications.size)
        GuardianNotifications.post(
            context,
            GuardianNotice(GuardianWarning("w2", "Flash Flood Warning", "Flash Flood Warning until 9 PM", null, null)),
            GuardianText.Line("Flash Flood Warning near you", "Flash Flood Warning until 9 PM"),
        )
        val all = shadowOf(nm).allNotifications
        assertEquals(3, all.size)
        val groups = all.map { it.group }.toSet()
        assertEquals(1, groups.size)
        val summary = all.single { it.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
        assertEquals("2 Guardian alerts near you", summary.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        // Where the summary opens is checked on the emulator: Robolectric's app has no launcher activity.
        assertTrue(summary.contentIntent != null)
    }
}
