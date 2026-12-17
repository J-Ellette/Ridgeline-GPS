/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fire restrictions at a place and along a line (Session X6), and what Good Today makes of them. */
class FireRulesTest {
    private val version = Instant.parse("2026-12-17T15:00:00Z")
    private val today = LocalDate.of(2026, 12, 17)

    private fun source(id: String, ok: Boolean = true) =
        FireRuleSource(id, "Source $id", "Owner", "Covers", stateLandsOnly = false, url = "https://x.gov", updated = null, ok = ok, lastGoodCheck = null)

    private fun box(w: Double, s: Double, e: Double, n: Double) = doubleArrayOf(w, s, e, s, e, n, w, n)

    private fun area(src: String, stage: FireStage, vararg rings: DoubleArray, since: LocalDate? = null, until: LocalDate? = null, unit: String? = "Unit $src"): FireRuleArea {
        val xs = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 0 } }
        val ys = rings.flatMap { r -> r.filterIndexed { i, _ -> i % 2 == 1 } }
        return FireRuleArea(src, stage, null, null, null, unit, since, until, "https://x.gov/order", xs.min(), ys.min(), xs.max(), ys.max(), rings.toList())
    }

    private val rules = FireRules(
        version,
        listOf(source("a"), source("b"), source("c", ok = false)),
        listOf(
            area("a", FireStage.STAGE_1, box(-104.0, 35.0, -103.0, 36.0), box(-103.6, 35.4, -103.4, 35.6), since = LocalDate.of(2026, 8, 31), until = LocalDate.of(2026, 12, 31)),
            area("a", FireStage.STAGE_2, box(-104.0, 35.0, -103.0, 36.0), until = LocalDate.of(2026, 12, 1)),
            area("b", FireStage.NONE, box(-110.0, 44.0, -109.0, 45.0), unit = null),
            area("c", FireStage.CLOSURE, box(-112.0, 46.0, -111.0, 47.0)),
            area("b", FireStage.YEAR_ROUND, box(-120.0, 40.0, -119.0, 41.0), box(-118.0, 40.0, -117.0, 41.0)),
        ),
    )

    @Test
    fun stagesFromTheFile() {
        assertEquals(FireStage.STAGE_1, FireStage.of("1"))
        assertEquals(FireStage.CLOSURE, FireStage.of("3"))
        assertEquals(FireStage.YEAR_ROUND, FireStage.of("yearround"))
        assertEquals(FireStage.OTHER, FireStage.of("something new"))
        assertTrue(FireStage.STAGE_1.bansCampfires)
        assertFalse(FireStage.YEAR_ROUND.bansCampfires)
    }

    @Test
    fun ordersInEffectOnly() {
        val here = rules.at(GeoPoint(35.2, -103.8), today, checked = version)
        assertEquals(listOf(FireStage.STAGE_1), here.restrictions.map { it.stage })
        assertTrue(here.campfireBan)
        assertFalse(here.closure)
        assertEquals(version, here.asOf)
        // Past its end date the phone drops it even before the next file comes.
        assertFalse(rules.at(GeoPoint(35.2, -103.8), LocalDate.of(2027, 1, 1)).covered)
        // Before the Stage 1 order started, only the Stage 2 one (no start date) was in effect.
        assertEquals(listOf(FireStage.STAGE_2), rules.at(GeoPoint(35.2, -103.8), LocalDate.of(2026, 8, 1)).restrictions.map { it.stage })
    }

    @Test
    fun holesAndParts() {
        assertFalse(rules.at(GeoPoint(35.5, -103.5), today).covered)
        assertEquals(FireStage.YEAR_ROUND, rules.at(GeoPoint(40.5, -117.5), today).worst)
        assertEquals(FireStage.YEAR_ROUND, rules.at(GeoPoint(40.5, -119.5), today).worst)
        assertFalse(rules.at(GeoPoint(40.5, -118.5), today).covered)
    }

    @Test
    fun noneFailedAndNothing() {
        val park = rules.at(GeoPoint(44.5, -109.5), today)
        assertTrue(park.covered)
        assertTrue(park.restrictions.isEmpty())
        assertEquals(listOf("b"), park.noneFrom.map { it.id })
        assertNull(park.worst)

        val closed = rules.at(GeoPoint(46.5, -111.5), today)
        assertEquals(listOf("c"), closed.failed.map { it.id })
        assertTrue(closed.closure)

        assertFalse(rules.at(GeoPoint(30.0, -90.0), today).covered)
    }

    @Test
    fun sparseRouteCrossesOrderBetweenPointsButRouteInsideHoleDoesNot() {
        val across = listOf(GeoPoint(35.2, -104.1), GeoPoint(35.2, -102.9))
        assertEquals(FireStage.STAGE_1, rules.along(across, today).worst)
        val insideHole = listOf(GeoPoint(35.5, -103.55), GeoPoint(35.5, -103.45))
        assertFalse(rules.along(insideHole, today).covered)
    }

    @Test
    fun mapKeepsHolesAndNestedIslands() {
        val outer = box(0.0, 0.0, 5.0, 5.0)
        val hole = box(1.0, 1.0, 4.0, 4.0)
        val island = box(2.0, 2.0, 3.0, 3.0)
        val order = area("a", FireStage.STAGE_1, island, hole, outer)
        assertEquals(listOf(listOf(outer, hole), listOf(island)), order.polygons())
    }

    @Test
    fun alongALineWorstFirst() {
        val line = listOf(GeoPoint(35.2, -103.8), GeoPoint(40.0, -110.0), GeoPoint(46.5, -111.5))
        val along = rules.along(line, today)
        assertEquals(listOf(FireStage.CLOSURE, FireStage.STAGE_1), along.restrictions.map { it.stage })
        assertEquals(FireStage.CLOSURE, along.worst)
    }

    @Test
    fun goodTodayNotesACampfireBanForOvernightTripsOnly() {
        val now = Instant.parse("2026-12-17T17:00:00Z")
        val line = listOf(GeoPoint(35.2, -103.8), GeoPoint(35.3, -103.7))
        val conditions = RouteConditions(fireRules = rules.along(line, today))
        val day = GoodToday.of(now, ZoneOffset.UTC, emptyList(), conditions, null)
        assertTrue(day.reasons.none { it is TodayReason.CampfireBan })
        val night = GoodToday.of(now, ZoneOffset.UTC, emptyList(), conditions, null, overnight = true)
        val ban = night.reasons.single { it is TodayReason.CampfireBan } as TodayReason.CampfireBan
        assertEquals(FireStage.STAGE_1, ban.stage)
        assertEquals("Unit a", ban.unit)
        assertEquals(ReasonTone.NOTE, ban.tone)
    }

    @Test
    fun goodTodayCountsAClosureAgainstAnyTrip() {
        val now = Instant.parse("2026-12-17T17:00:00Z")
        val conditions = RouteConditions(fireRules = rules.along(listOf(GeoPoint(46.5, -111.5), GeoPoint(46.6, -111.4)), today))
        val check = GoodToday.of(now, ZoneOffset.UTC, emptyList(), conditions, null)
        assertTrue(check.reasons.any { it is TodayReason.FireClosure && it.tone == ReasonTone.BAD })
        assertEquals(TodayVerdict.CHECK_FIRST, check.verdict)
    }

    @Test
    fun overnightTrips() {
        val t = Trail(
            id = "t", name = "T", lengthMeters = 40_000.0, ascentMeters = 0.0, descentMeters = 0.0, shape = TrailShape.LOOP,
            difficulty = Difficulty.MODERATE, start = GeoPoint(0.0, 0.0), bounds = BoundingBox(0.0, 0.0, 0.1, 0.1), updatedAt = version,
        )
        assertTrue(GoodToday.overnight(t))
        assertFalse(GoodToday.overnight(t.copy(lengthMeters = 8_000.0)))
        assertTrue(GoodToday.overnight(t.copy(lengthMeters = 8_000.0, isLongDistance = true)))
    }
}
