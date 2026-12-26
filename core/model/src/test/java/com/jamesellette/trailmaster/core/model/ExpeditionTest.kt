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
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpeditionTest {
    private val zone = ZoneId.of("America/Denver")
    private val start = LocalDate.of(2027, 7, 10)
    private val created = Instant.parse("2027-07-01T12:00:00Z")
    private val origin = GeoPoint(40.0, -105.6)

    /** A point [meters] north of the origin, [east] metres east. */
    private fun north(meters: Double, east: Double = 0.0) =
        GeoPoint(origin.latitude + meters / 111_195.0, origin.longitude + east / (111_195.0 * kotlin.math.cos(Math.toRadians(origin.latitude))))

    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Instant = date.atTime(hour, minute).atZone(zone).toInstant()

    /** Three days of 10 km each, north in a straight line, camps at the first two ends. */
    private val route = (0..30).map { north(it * 1000.0) }

    private fun day(n: Int, camp: String? = "Camp $n", moving: Duration? = Duration.ofHours(4)) = ExpeditionDay(
        number = n, name = "Day $n", fromMeters = (n - 1) * 10_000.0, toMeters = n * 10_000.0,
        campName = if (n == 3) null else camp, campPoint = north(n * 10_000.0), campPoiId = if (n == 3 || camp == null) null else "camp$n",
        movingTime = moving, startPoint = north((n - 1) * 10_000.0),
    )

    private fun expedition(days: List<ExpeditionDay> = listOf(day(1), day(2), day(3))) = Expedition(
        id = 1, routeId = 7, name = "Three days", startDate = start, timeZone = zone.id, days = days,
        createdAt = created, updatedAt = created,
    )

    private fun recording(id: Long, date: LocalDate, from: Double, to: Double, off: Double = 0.0): JournalTrack {
        val steps = 20
        val points = (0..steps).map { i -> north(from + (to - from) * i / steps, off) }
        return JournalTrack(id, "Hike $id", at(date, 8), at(date, 15), kotlin.math.abs(to - from), 4 * 3_600_000L, 300.0, points)
    }

    // --- The itinerary and its dates ---

    @Test
    fun daysComeFromTheRouteWithCampsAndTheFinishHasNone() {
        val wps = listOf(north(0.0), north(10_000.0), north(20_000.0))
        val draft = RouteDraft(wps, wps.zipWithNext { a, b -> PlannedLeg.straight(a, b, RoutingMode.STRAIGHT_LINE) })
        val stages = DayPlanning.stages(draft, listOf(1)).map { if (it.order == 0) it.copy(overnightPoiId = "hut") else it }
        val days = DayPlanning.days(draft, stages)
        val hut = Poi("hut", "Lost Lake Hut", PoiCategory.SHELTER, north(10_000.0), updatedAt = created)
        val out = Expeditions.daysFrom(days, mapOf("hut" to hut), mapOf(1 to Duration.ofHours(3)))
        assertEquals(2, out.size)
        assertEquals("Lost Lake Hut", out[0].campName)
        assertEquals("hut", out[0].campPoiId)
        assertEquals(Duration.ofHours(3), out[0].movingTime)
        assertNull(out[1].campName)
        assertEquals(out[0].toMeters, out[1].fromMeters, 0.01)
        assertEquals(draft.line.first(), out[0].startPoint)
    }

    @Test
    fun datesFollowTheStartAndDelaysMoveLaterDays() {
        val e = expedition()
        assertEquals(start, e.dateOf(1))
        assertEquals(start.plusDays(2), e.lastDate)
        val shifted = Expeditions.shift(e, fromDay = 2, by = 1, now = created)
        assertEquals(start, shifted.dateOf(1))
        assertEquals(start.plusDays(2), shifted.dateOf(2))
        assertEquals(start.plusDays(3), shifted.lastDate)
    }

    @Test
    fun aMissedDayShowsAsBehindUntilTheDaysAreMoved() {
        val e = expedition().copy(status = ExpeditionStatus.ACTIVE, currentDay = 2)
        // Day 2 was planned for the 11th; still at camp 1 on the 12th.
        val late = Expeditions.schedule(e, at(start.plusDays(2), 9))
        assertEquals(1, late.daysBehind)
        val moved = Expeditions.shift(e, 2, late.daysBehind, created)
        assertEquals(0, Expeditions.schedule(moved, at(start.plusDays(2), 9)).daysBehind)
        // Before the trip, it's ahead, not behind.
        assertEquals(9, Expeditions.schedule(expedition(), at(start.minusDays(9), 9)).daysAhead)
    }

    @Test
    fun aChangedItineraryIsNoticedAndRebasedByPlace() {
        val e = expedition().copy(lastAlongMeters = 21_000.0, currentDay = 3)
        val sameDays = listOf(day(1), day(2), day(3))
        assertFalse(Expeditions.itineraryChanged(e.days, sameDays))
        // The hiker joins days 2 and 3 into one long last day.
        val joined = listOf(day(1), day(2).copy(toMeters = 30_000.0, campName = null, campPoiId = null))
        assertTrue(Expeditions.itineraryChanged(e.days, joined))
        val rebased = Expeditions.rebase(e, joined, created)
        assertEquals(2, rebased.dayCount)
        assertEquals(2, rebased.currentDay)
        // A delay stays with its day number.
        val delayed = Expeditions.shift(e, 2, 1, created)
        assertEquals(1, Expeditions.rebase(delayed, joined, created).day(2)!!.delayDays)
    }

    // --- Progress and resuming ---

    @Test
    fun progressMovesTheDayOnAtCampAndNeverBack() {
        var e = expedition().copy(status = ExpeditionStatus.ACTIVE)
        e = Expeditions.progress(e, 5_000.0, created)
        assertEquals(1, e.currentDay)
        e = Expeditions.progress(e, 9_900.0, created)
        assertEquals(2, e.currentDay) // within 150 m of camp 1
        e = Expeditions.progress(e, 3_000.0, created) // a stray match back on day 1's ground
        assertEquals(2, e.currentDay)
        assertEquals(3_000.0, e.lastAlongMeters!!, 0.0)
        assertTrue(Expeditions.worthKeeping(e, 3_060.0, created))
        assertFalse(Expeditions.worthKeeping(e, 3_010.0, created.plusSeconds(10)))
        assertTrue(Expeditions.worthKeeping(e, 3_010.0, created.plusSeconds(61)))
    }

    @Test
    fun resumingAnOutAndBackMatchesTheWayBackNotTheWayOut() {
        // Out 10 km and back the same way: the line passes every spot twice.
        val out = (0..10).map { north(it * 1000.0) }
        val line = out + out.asReversed().drop(1)
        val target = FollowTarget(FollowKind.ROUTE, "7", "Out and back")
        val here = north(4_000.0, 5.0) // 4 km from the start, on the way back (16 km along)
        val fresh = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE)
        assertEquals(4_000.0, fresh.update(here, 5f, created, 0).guidance.alongMeters, 50.0)
        val resumed = Follower(target, line, emptyList(), OffRouteSettings(), HikingPace.AVERAGE, resumeAlong = 15_800.0)
        assertEquals(16_000.0, resumed.update(here, 5f, created, 0).guidance.alongMeters, 50.0)
    }

    // --- Before departure ---

    private fun readiness(maps: ReadinessStatus = ReadinessStatus.READY, weather: ReadinessStatus = ReadinessStatus.READY) = Readiness(
        listOf(
            ReadinessItem(ReadinessKind.MAPS, maps, if (maps == ReadinessStatus.PARTIAL) 0.6 else if (maps == ReadinessStatus.READY) 1.0 else 0.0),
            ReadinessItem(ReadinessKind.ELEVATION, ReadinessStatus.READY),
            ReadinessItem(ReadinessKind.ROUTING, ReadinessStatus.READY),
            ReadinessItem(ReadinessKind.POIS, ReadinessStatus.READY),
            ReadinessItem(ReadinessKind.WEATHER, weather, fetchedAt = created),
        ),
    )

    private fun plan(returnBy: Instant, email: String? = "pat@example.com", startsAt: Instant = at(start, 7)) = TripPlan(
        id = "p", linkToken = "t",
        draft = TripPlanDraft(
            hikerName = "Sam", title = "Three days", trailheadName = null, trailhead = origin, route = emptyList(), timeZone = zone.id,
            startsAt = startsAt, returnBy = returnBy, alertAfterMinutes = 60, contactName = "Pat", contactEmail = email, instructions = null, live = false,
        ),
        status = TripPlanStatus.PLANNED, backAt = null, alertQueuedAt = null, createdAt = created,
    )

    private fun water(vararg at: Double): WaterAnalysis {
        val pois = at.mapIndexed { i, a -> Poi("w$i", "Spring $i", PoiCategory.SPRING, north(a), updatedAt = created) }
        return WaterIntelligence.analyze(WaterRoute.of(route, 30_000.0), pois, now = created)
    }

    private fun checks(e: Expedition = expedition(), input: PreflightInput) = Expeditions.preflight(e, input).associateBy { it.kind }

    @Test
    fun aPreparedTripIsReadyExceptWaterWhichIsAlwaysForReview() {
        val c = checks(input = PreflightInput(readiness(), null, water(5_000.0, 15_000.0, 25_000.0), plan(at(start.plusDays(2), 18)), created))
        for (k in listOf(ExpeditionCheckKind.MAPS, ExpeditionCheckKind.ELEVATION, ExpeditionCheckKind.ROUTING, ExpeditionCheckKind.POIS,
            ExpeditionCheckKind.FORECAST, ExpeditionCheckKind.CAMPS, ExpeditionCheckKind.DAYLIGHT, ExpeditionCheckKind.CONTACT,
            ExpeditionCheckKind.TRIP_PLAN, ExpeditionCheckKind.RETURN)) {
            assertEquals(k.name, CheckStatus.READY, c.getValue(k).status)
        }
        assertEquals(CheckStatus.WARNING, c.getValue(ExpeditionCheckKind.WATER).status)
        assertEquals(10_000.0, c.getValue(ExpeditionCheckKind.WATER).meters!!, 1.0)
        assertTrue(c.getValue(ExpeditionCheckKind.WATER).days.isEmpty())
        // Nothing on the phone for fire: unknown, never green.
        assertEquals(CheckStatus.UNKNOWN, c.getValue(ExpeditionCheckKind.FIRE).status)
    }

    @Test
    fun missingCoverageAndUnresolvedChecksAreShown() {
        val e = expedition(listOf(day(1, camp = null), day(2), day(3, moving = null)))
        val c = checks(e, PreflightInput(readiness(maps = ReadinessStatus.PARTIAL, weather = ReadinessStatus.MISSING), null, water(15_000.0), null, created))
        assertEquals(CheckStatus.WARNING, c.getValue(ExpeditionCheckKind.MAPS).status)
        assertEquals(0.6, c.getValue(ExpeditionCheckKind.MAPS).share!!, 0.0)
        assertEquals(CheckStatus.MISSING, c.getValue(ExpeditionCheckKind.FORECAST).status)
        assertEquals(listOf(1), c.getValue(ExpeditionCheckKind.CAMPS).days)
        assertEquals(listOf(1, 3), c.getValue(ExpeditionCheckKind.WATER).days)
        // Day 3 has no moving time: the daylight check can't clear the whole trip.
        assertEquals(CheckStatus.WARNING, c.getValue(ExpeditionCheckKind.DAYLIGHT).status)
        assertEquals(CheckStatus.MISSING, c.getValue(ExpeditionCheckKind.TRIP_PLAN).status)
        assertEquals(CheckStatus.MISSING, c.getValue(ExpeditionCheckKind.CONTACT).status)
        assertEquals(e.lastDate, c.getValue(ExpeditionCheckKind.RETURN).date)
        assertTrue(c.values.filter { it.unresolved }.size >= 6)
        // Reviewing a check takes it off the unresolved list without making it green.
        val reviewed = checks(e.copy(reviewed = setOf(ExpeditionCheckKind.CAMPS)), PreflightInput(readiness(), null, null, null, created))
        assertTrue(reviewed.getValue(ExpeditionCheckKind.CAMPS).reviewed)
        assertFalse(reviewed.getValue(ExpeditionCheckKind.CAMPS).unresolved)
        assertEquals(CheckStatus.WARNING, reviewed.getValue(ExpeditionCheckKind.CAMPS).status)
        assertEquals(CheckStatus.UNKNOWN, reviewed.getValue(ExpeditionCheckKind.WATER).status)
    }

    @Test
    fun aDayEndingAfterSunsetAndAnEarlyReturnAreWarnings() {
        val long = expedition(listOf(day(1), day(2, moving = Duration.ofHours(11)), day(3)))
        val c = checks(long, PreflightInput(readiness(), null, null, plan(at(start.plusDays(1), 18), email = null), created))
        assertEquals(listOf(2), c.getValue(ExpeditionCheckKind.DAYLIGHT).days)
        assertEquals(CheckStatus.WARNING, c.getValue(ExpeditionCheckKind.RETURN).status)
        assertEquals(start.plusDays(1), c.getValue(ExpeditionCheckKind.RETURN).date)
        assertEquals(CheckStatus.WARNING, c.getValue(ExpeditionCheckKind.CONTACT).status)
        // Starting at 6 instead of 8: 11 h plus breaks ends about 7:15 pm, before a July sunset at 40° N.
        val early = long.copy(departTime = LocalTime.of(6, 0))
        val daylight = checks(early, PreflightInput(null, null, null, null, created)).getValue(ExpeditionCheckKind.DAYLIGHT)
        assertEquals(emptyList<Int>(), daylight.days)
        assertEquals(CheckStatus.READY, daylight.status)
    }

    @Test
    fun fireRestrictionsAreAWarningAndNoneReportedIsReady() {
        val source = FireRuleSource("usfs", "Arapaho NF", "USFS", "National forest", false, "https://example.com", null, true, null)
        val area = FireRuleArea("usfs", FireStage.STAGE_1, "Stage 1", null, null, null, null, null, null, -106.0, 39.0, -105.0, 41.0, emptyList())
        val with = FireRulesHere(listOf(FireRestriction(area, source)), emptyList(), emptyList(), created, created)
        val none = FireRulesHere(emptyList(), listOf(source), emptyList(), created, null)
        val fire = checks(input = PreflightInput(readiness(), with, null, null, created)).getValue(ExpeditionCheckKind.FIRE)
        assertEquals(CheckStatus.WARNING, fire.status)
        assertEquals(FireStage.STAGE_1, fire.fireStage)
        assertTrue(fire.campfireBan)
        assertEquals(CheckStatus.READY, checks(input = PreflightInput(readiness(), none, null, null, created)).getValue(ExpeditionCheckKind.FIRE).status)
    }

    // --- On the trail ---

    @Test
    fun theDashboardPutsWhatNeedsAttentionFirst() {
        val e = expedition().copy(status = ExpeditionStatus.ACTIVE, currentDay = 2)
        val water = listOf("Spring 1" to 5_000.0, "Spring 2" to 24_000.0)
        // Sunset is about 8:30 pm; 5 km to camp at 4 km/h from 7:45 pm arrives after it.
        val evening = at(start.plusDays(1), 19, 45)
        val sun = SunTimes.of(north(15_000.0), start.plusDays(1))
        val position = ExpeditionPosition(north(15_000.0), 15_000.0, nextName = "Pass", nextMeters = 1_200.0)
        val d = Expeditions.dashboard(e, position, water, sun, BatteryState(15, charging = false), HikingPace.AVERAGE, evening)!!
        assertEquals(2, d.day.number)
        assertEquals(5_000.0, d.todayLeftMeters, 0.01)
        assertEquals(15_000.0, d.totalLeftMeters, 0.01)
        assertEquals("Spring 2", d.waterName)
        assertEquals(9_000.0, d.waterMeters!!, 0.01)
        assertTrue(d.noWaterBeforeCamp)
        assertEquals("Camp 2", d.campName)
        assertTrue(d.darkBeforeCamp)
        assertTrue(d.lowBattery)
        assertEquals(setOf(DashboardItem.DAYLIGHT, DashboardItem.BATTERY, DashboardItem.WATER), d.order.take(3).toSet())
        assertEquals(DashboardItem.POSITION, d.order[3])
        // Mid-morning on a charged phone with water ahead: the usual order.
        val calm = Expeditions.dashboard(e, position.copy(alongMeters = 11_000.0), listOf("Spring" to 12_000.0), sun, BatteryState(80, false), HikingPace.AVERAGE, at(start.plusDays(1), 9))!!
        assertEquals(DashboardItem.entries.toList(), calm.order)
        assertFalse(calm.noWaterBeforeCamp)
    }

    @Test
    fun followingsOwnTimeIsSharedOutToTodaysCamp() {
        val e = expedition().copy(currentDay = 1)
        val p = ExpeditionPosition(north(5_000.0), 5_000.0, remainingTime = Duration.ofHours(10))
        val d = Expeditions.dashboard(e, p, emptyList(), null, null, HikingPace.AVERAGE, created)!!
        // 5 km of the 25 km left: a fifth of the time.
        assertEquals(Duration.ofHours(2), d.timeToCamp)
        assertNull(d.daylightLeft)
        assertNull(d.waterName)
    }

    // --- The journal ---

    @Test
    fun threeDailyRecordingsMakeOneJournalWithEachTrackIntact() {
        val e = expedition()
        val tracks = listOf(
            recording(3, start.plusDays(2), 20_000.0, 30_000.0),
            recording(1, start, 0.0, 10_000.0),
            recording(2, start.plusDays(1), 10_000.0, 20_000.0),
        )
        val points = listOf(
            JournalPoint(JournalKind.MARKER, 11, 1, at(start, 10), north(4_000.0), "Water dry"),
            JournalPoint(JournalKind.PHOTO, 21, 2, at(start.plusDays(1), 12), north(14_000.0), "photo"),
        )
        val j = Expeditions.journal(e, route, tracks, points, emptyList())
        assertEquals(listOf(listOf(1L), listOf(2L), listOf(3L)), j.days.map { d -> d.recordings.map { it.item.id } })
        assertEquals(listOf(start, start.plusDays(1), start.plusDays(2)), j.days.map { it.date })
        assertTrue(j.days.all { d -> d.recordings.all { it.placement == Placement.ROUTE } })
        // Each recording is the same object it came in as: its points and stats untouched.
        assertEquals(tracks[1], j.days[0].recordings.single().item)
        assertEquals(10_000.0, j.days[1].recordedMeters, 0.01)
        assertEquals(listOf(11L), j.days[0].markers.map { it.item.id })
        assertEquals(listOf(21L), j.days[1].photos.map { it.item.id })
        assertTrue(j.unplaced.isEmpty())
    }

    @Test
    fun anOutAndBacksWayBackGoesOnItsOwnDay() {
        val out = (0..10).map { north(it * 1000.0) }
        val line = out + out.asReversed().drop(1)
        val e = expedition(listOf(
            ExpeditionDay(1, "Out", 0.0, 10_000.0, campName = "Lake"),
            ExpeditionDay(2, "Back", 10_000.0, 20_000.0),
        )).copy(startDate = start)
        val tracks = listOf(recording(1, start, 0.0, 10_000.0), recording(2, start.plusDays(1), 10_000.0, 0.0))
        val j = Expeditions.journal(e, line, tracks, emptyList(), emptyList())
        assertEquals(listOf(1L), j.days[0].recordings.map { it.item.id })
        assertEquals(listOf(2L), j.days[1].recordings.map { it.item.id })
    }

    @Test
    fun aRecordingOffTheRouteGoesByDateAndCorrectionsWin() {
        val e = expedition()
        val tracks = listOf(
            recording(1, start, 0.0, 10_000.0),
            // A walk into town on day 2, far east of the route.
            recording(2, start.plusDays(1), 12_000.0, 13_000.0, off = 5_000.0),
            // Something a week later, off the route: not part of the trip.
            recording(9, start.plusDays(7), 0.0, 1_000.0, off = 5_000.0),
        )
        val points = listOf(JournalPoint(JournalKind.MARKER, 31, 1, at(start, 9), north(1_000.0), "Car parked"))
        val auto = Expeditions.journal(e, route, tracks, points, emptyList())
        assertEquals(Placement.DATE, auto.days[1].recordings.single().placement)
        assertEquals(listOf(9L), auto.unplaced.map { it.id })
        val fixed = Expeditions.journal(e, route, tracks, points, listOf(
            JournalCorrection(JournalKind.RECORDING, 2, null),
            JournalCorrection(JournalKind.RECORDING, 9, 3),
            JournalCorrection(JournalKind.MARKER, 31, 2),
        ))
        assertTrue(fixed.days[1].recordings.isEmpty())
        assertEquals(listOf(2L), fixed.leftOut.map { it.id })
        assertEquals(Placement.CORRECTED, fixed.days[2].recordings.single().placement)
        assertTrue(fixed.days[0].markers.isEmpty())
        assertEquals(Placement.CORRECTED, fixed.days[1].markers.single().placement)
        assertTrue(fixed.unplaced.isEmpty())
        // The tracks themselves are the ones passed in.
        assertEquals(tracks[2], fixed.days[2].recordings.single().item)
    }

    @Test
    fun theWindowCoversTheTripADayEitherSide() {
        val e = expedition()
        val (from, until) = Expeditions.window(e, created)
        assertEquals(start.minusDays(1).atStartOfDay(zone).toInstant(), from)
        assertEquals(start.plusDays(4).atStartOfDay(zone).toInstant(), until)
        val active = e.copy(status = ExpeditionStatus.ACTIVE)
        val late = at(start.plusDays(6), 12)
        assertNotNull(Expeditions.window(active, late).second.takeIf { it.isAfter(late) })
    }
}
