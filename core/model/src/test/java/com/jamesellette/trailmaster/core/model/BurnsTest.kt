/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session M2: how far a line runs through each burn, and what the conditions card and Good Today make of it. */
class BurnsTest {
    private val cameron = Burn("Cameron Peak", 2020, 208_743, "MTBS")
    private val hayman = Burn("Hayman", 2002, 129_312, "MTBS")
    private val recent = Burn("New One", 2025, 900, "NIFC")

    // A line due east along 40° N, about 8.5 km long; burns by longitude.
    private val line = listOf(GeoPoint(40.0, -105.6), GeoPoint(40.0, -105.5))
    private fun burnsBy(lon: Double): List<Burn> = buildList {
        if (lon in -105.58..-105.55) add(cameron) // about 2.6 km
        if (lon in -105.56..-105.54) { add(hayman); add(hayman) } // two pieces of one burn: counted once
        if (lon in -105.5005..-105.5) add(recent) // a sliver at the end: under MIN_METERS
    }

    @Test
    fun metersInsideEachBurnAndWhereItStarts() {
        val on = BurnsAlong.of(line) { burnsBy(it.longitude) }!!
        val length = distanceMeters(line[0], line[1])
        assertEquals(length, on.lengthMeters, 1.0)
        assertEquals(listOf(cameron, hayman), on.crossings.map { it.burn })
        val c = on.crossings[0]
        assertEquals(0.03 / 0.1 * length, c.meters, 120.0)
        assertEquals(0.02 / 0.1 * length, c.firstAlongMeters, 60.0)
        assertEquals(0.02 / 0.1 * length, on.crossings[1].meters, 120.0)
        assertEquals(cameron, on.longest?.burn)
    }

    @Test
    fun unknownWhenMostOfTheLineCantBeLookedAt() {
        assertNull(BurnsAlong.of(line) { if (it.longitude < -105.52) null else emptyList() })
        // Some of it unknown is fine.
        val on = BurnsAlong.of(line) { if (it.longitude > -105.52) null else burnsBy(it.longitude) }!!
        assertEquals(2, on.crossings.size)
    }

    @Test
    fun noBurnsIsAnAnswerNotNull() {
        val on = BurnsAlong.of(line) { emptyList() }!!
        assertTrue(on.crossings.isEmpty())
    }

    @Test
    fun recentBurnsAreTheLastFiveYears() {
        assertTrue(BurnsAlong.recent(cameron, 2025))
        assertTrue(!BurnsAlong.recent(cameron, 2026))
        assertTrue(!BurnsAlong.recent(hayman, 2026))
        val on = BurnsOnLine(5_000.0, listOf(BurnCrossing(hayman, 900.0, 0.0), BurnCrossing(cameron, 500.0, 10.0)))
        assertEquals(listOf(cameron), on.recent(2024).map { it.burn })
    }

    @Test
    fun conditionsCardAndGoodToday() {
        val now = Instant.parse("2024-07-01T15:00:00Z")
        val on = BurnsOnLine(5_000.0, listOf(BurnCrossing(hayman, 900.0, 0.0), BurnCrossing(cameron, 500.0, 10.0)))
        val lines = ConditionsSummary.of(now, emptyList(), emptyList(), RouteConditions(burns = on), null, null, null)
        assertTrue(lines.contains(SummaryLine.Burns(on)))
        // None crossed: no line (the overlay has larger fires only, so "no burns" would claim too much).
        val none = ConditionsSummary.of(now, emptyList(), emptyList(), RouteConditions(burns = BurnsOnLine(5_000.0, emptyList())), null, null, null)
        assertTrue(none.none { it is SummaryLine.Burns })

        val check = GoodToday.of(now, ZoneOffset.UTC, listOf(SummaryLine.Burns(on)), null, null)
        assertEquals(listOf(TodayReason.RecentBurn("Cameron Peak", 2020, 500.0)), check.reasons)
        assertEquals(ReasonTone.NOTE, check.reasons.single().tone)
        // Hayman alone is too old for a note.
        val old = BurnsOnLine(5_000.0, listOf(BurnCrossing(hayman, 900.0, 0.0)))
        assertTrue(GoodToday.of(now, ZoneOffset.UTC, listOf(SummaryLine.Burns(old)), null, null).reasons.isEmpty())
    }
}
