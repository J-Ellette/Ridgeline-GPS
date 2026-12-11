/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailExtrasTest {
    @Test
    fun `feedback opens a new post with the version filled in`() {
        assertEquals("https://ridgelinegps.com/community/new?version=Outdoors%201.0", ShareLinks.feedback("1.0"))
        assertEquals("https://ridgelinegps.com/community/new?version=Outdoors", ShareLinks.feedback(""))
    }

    private val now = Instant.parse("2026-12-08T18:00:00Z")
    private val spring = Poi("n1", "Cold Spring", PoiCategory.SPRING, GeoPoint(35.0, -83.0), updatedAt = now)
    private val tap = Poi("n2", "", PoiCategory.DRINKING_WATER, GeoPoint(35.01, -83.0), updatedAt = now)
    private val camp = Poi("n3", "Camp", PoiCategory.BACKCOUNTRY_CAMPSITE, GeoPoint(35.0, -83.0005), updatedAt = now)

    private fun report(id: String, status: WaterStatus, daysAgo: Long, poiId: String? = "n1", at: GeoPoint = spring.point) =
        WaterReport(id, poiId, at, status, observedAt = now.minus(Duration.ofDays(daysAgo)), reportedAt = now)

    private fun trail(manager: LandManager, name: String = "Half Dome") = Trail(
        id = "w123", name = name, lengthMeters = 1000.0, ascentMeters = 100.0, descentMeters = 100.0,
        shape = TrailShape.OUT_AND_BACK, difficulty = Difficulty.HARD, landManager = manager,
        start = GeoPoint(37.7, -119.5), bounds = BoundingBox(37.7, -119.6, 37.8, -119.5), updatedAt = now,
        geometry = (0..1000).map { GeoPoint(37.7 + it * 0.0001, -119.5 - (it % 7) * 0.00003) },
    )

    @Test
    fun water_latestCurrentReportPerSource() {
        val reports = listOf(
            report("old", WaterStatus.FLOWING, 40),
            report("a", WaterStatus.LOW, 5),
            report("b", WaterStatus.DRY, 1),
            // Not made from a source, but within 100 m of the spring: about it.
            report("near", WaterStatus.FLOWING, 2, poiId = null, at = GeoPoint(35.0003, -83.0)),
        )
        assertEquals(listOf("b", "near", "a"), WaterReports.forSource(spring, reports, now).map { it.id })
        val latest = WaterReports.latest(listOf(spring, tap, camp), reports, now)
        assertEquals(mapOf("n1" to "b"), latest.mapValues { it.value.id })
    }

    @Test
    fun water_draftRules() {
        val ok = WaterDraft(spring, WaterStatus.DRY, observedAt = now.minus(Duration.ofDays(3)))
        assertTrue(WaterReports.problems(ok, now).isEmpty())
        assertEquals(listOf(WaterProblem.NO_STATUS), WaterReports.problems(ok.copy(status = null), now))
        assertEquals(listOf(WaterProblem.TOO_OLD), WaterReports.problems(ok.copy(observedAt = now.minus(Duration.ofDays(31))), now))
        assertEquals(listOf(WaterProblem.NOTE_TOO_LONG), WaterReports.problems(ok.copy(note = "x".repeat(301)), now))
    }

    @Test
    fun water_markerOffers_nearSourceOnlyOnceAndNotTooOld() {
        fun marker(id: Long, kind: MarkerKind, at: GeoPoint, daysAgo: Long) =
            FieldMarker(id, 1, now.minus(Duration.ofDays(daysAgo)), at, kind, "Water dry")
        val markers = listOf(
            marker(1, MarkerKind.WATER_DRY, GeoPoint(35.0005, -83.0), 2), // ~55 m from the spring
            marker(2, MarkerKind.WATER_DRY, GeoPoint(35.0004, -83.0), 1), // same spring, newer: this one
            marker(3, MarkerKind.WATER_DRY, GeoPoint(35.05, -83.0), 1), // far from any source
            marker(4, MarkerKind.CAR_PARKED, spring.point, 1),
            marker(5, MarkerKind.WATER_DRY, tap.point, 45), // aged out
            marker(6, MarkerKind.WATER_DRY, tap.point, 1), // already offered
        )
        val offers = WaterReports.markerOffers(markers, listOf(spring, tap, camp), alreadyOffered = setOf(6L), now = now)
        assertEquals(listOf(2L), offers.map { it.marker.id })
        assertEquals("n1", offers.single().poi.id)
    }

    @Test
    fun permits_onlyOnFederalLand() {
        assertEquals("https://www.recreation.gov/search?q=Half%20Dome", Permits.recreationGovUrl(trail(LandManager.NATIONAL_PARK)))
        assertNotNull(Permits.recreationGovUrl(trail(LandManager.BLM)))
        assertNull(Permits.recreationGovUrl(trail(LandManager.STATE_PARK)))
        assertNull(Permits.recreationGovUrl(trail(LandManager.UNKNOWN)))
    }

    @Test
    fun shareLinks_roundTripAndFitTheLine() {
        val t = trail(LandManager.NATIONAL_PARK, name = "Mist & Panorama: \"loop\" #1")
        val link = ShareLinks.link(ShareLinks.trail(t))
        assertTrue(link, link.startsWith("https://share.ridgelinegps.com/t/w123#n="))
        assertTrue(link.length < 4000)
        val back = ShareLinks.parse(link)!!
        assertEquals(SharedLine.Kind.TRAIL, back.kind)
        assertEquals("w123", back.trailId)
        assertEquals(t.name, back.name)
        assertEquals(1000.0, back.distanceMeters, 0.0)
        assertTrue(back.line.size in 2..ShareLinks.MAX_POINTS)
        assertEquals(t.geometry.first().latitude, back.line.first().latitude, 1e-5)
        assertEquals(t.geometry.last().latitude, back.line.last().latitude, 1e-5)

        val route = Route(name = "Loop", geometry = listOf(GeoPoint(1.0, 2.0), GeoPoint(1.1, 2.1)), distanceMeters = 15000.0, createdAt = now, updatedAt = now)
        val r = ShareLinks.parse(ShareLinks.link(ShareLinks.route(route)))!!
        assertEquals(SharedLine.Kind.ROUTE, r.kind)
        assertNull(r.trailId)
        assertEquals(2, r.line.size)
    }

    @Test
    fun shareLinks_refuseOtherAndDamagedLinks() {
        assertNull(ShareLinks.parse("https://share.ridgelinegps.com/p/AbCdEfGhIjKlMnOpQrStUvWx"))
        assertNull(ShareLinks.parse("https://evil.example/t/w1#n=x&p=_p~iF~ps|U_ulLnnqC"))
        assertNull(ShareLinks.parse("https://share.ridgelinegps.com/t/w1"))
        assertNull(ShareLinks.parse("https://share.ridgelinegps.com/t/../x#p=_p~iF~ps|U_ulLnnqC"))
        assertNull(ShareLinks.parse("https://share.ridgelinegps.com/r#n=x&p=%%%"))
    }

    @Test
    fun summary_saysNoneReportedNeverNone_andSkipsUncheckedFeeds() {
        val lines = ConditionsSummary.of(now, emptyList(), emptyList(), null, null, null, null)
        assertEquals(listOf(SummaryLine.NoClosuresReported(false, null), SummaryLine.NoneReported(7)), lines)
    }

    @Test
    fun summary_countsRecentHazards_closuresFirst_andNamesEachSource() {
        fun hazard(id: String, type: HazardType, daysAgo: Long) = HazardNear(
            Hazard(id, type, GeoPoint(0.0, 0.0), reportedAt = now.minus(Duration.ofDays(daysAgo)), expiresAt = now.plus(Duration.ofDays(5))),
            100.0, 10.0,
        )
        val hazards = listOf(hazard("t1", HazardType.BLOWDOWN, 1), hazard("t2", HazardType.BLOWDOWN, 3), hazard("w", HazardType.WASHOUT, 2), hazard("old", HazardType.SNOW, 12), hazard("c", HazardType.CLOSURE, 20))
        val dry = WaterNear(spring, 500.0, report("d", WaterStatus.DRY, 2))
        val fetched = now.minus(Duration.ofHours(2))
        val conditions = RouteConditions(
            firesFetchedAt = fetched,
            fires = emptyList(),
            snotelFetchedAt = fetched,
            snotel = listOf(
                SnotelReading("1", "High", GeoPoint(0.0, 0.0), 9800.0, 1.0, LocalDate.of(2026, 12, 8), 14.0, 3.0, 20.0, fetched),
                SnotelReading("2", "Mid", GeoPoint(0.0, 0.0), 8500.0, 1.0, LocalDate.of(2026, 12, 8), 2.0, 0.5, 25.0, fetched),
                SnotelReading("3", "Low", GeoPoint(0.0, 0.0), 7000.0, 1.0, LocalDate.of(2026, 12, 8), 0.0, 0.0, 30.0, fetched),
            ),
        )
        val park = ParkAlerts(
            "yose", "Yosemite National Park",
            listOf(ParkAlert("a1", "yose", "Yosemite National Park", ParkAlertCategory.CAUTION, "Icy trails", "", null, fetched)),
            fetched,
        )
        val lines = ConditionsSummary.of(now, hazards, listOf(dry), conditions, emptyList(), fetched, park)

        val closures = lines[0] as SummaryLine.Closures
        assertEquals(listOf("c"), closures.hazards.map { it.id })
        val reported = lines[1] as SummaryLine.Reported
        assertEquals(mapOf(HazardType.BLOWDOWN to 2, HazardType.WASHOUT to 1), reported.counts)
        assertEquals(1, reported.older)
        assertEquals("t1", reported.firstId)
        assertEquals(listOf("d"), (lines[2] as SummaryLine.Water).dry.map { it.report.id })
        val snow = lines[3] as SummaryLine.Snow
        assertEquals(8500.0, snow.lowestFeet!!, 0.0)
        assertEquals(2, snow.stations)
        assertTrue(lines[4] is SummaryLine.NoFire)
        assertTrue(lines[5] is SummaryLine.NoWeatherAlerts)
        assertEquals(listOf("Icy trails"), (lines[6] as SummaryLine.ParkWarnings).alerts.map { it.title })
        assertEquals(ConditionSource.SNOTEL, snow.source)
    }
}
