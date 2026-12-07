/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HazardReportsTest {
    private val now = Instant.parse("2026-12-06T18:00:00Z")
    private val here = GeoPoint(36.15, -96.25)

    private fun hazard(id: String, point: GeoPoint, confirms: Int = 0, clears: Int = 0, expires: Instant = now.plus(Duration.ofDays(3))) =
        Hazard(id, HazardType.BLOWDOWN, point, reportedAt = now.minus(Duration.ofHours(2)), expiresAt = expires, confirmations = confirms, clears = clears)

    @Test
    fun aGoodReportHasNoProblems() {
        assertEquals(emptyList<HazardProblem>(), HazardReports.problems(HazardDraft(HazardType.WASHOUT, here, "", Duration.ofDays(30))))
    }

    @Test
    fun problemsAreFound() {
        assertEquals(listOf(HazardProblem.NO_TYPE), HazardReports.problems(HazardDraft(null, here, "", Duration.ofDays(1))))
        assertEquals(listOf(HazardProblem.NOTE_NEEDED), HazardReports.problems(HazardDraft(HazardType.OTHER, here, "  ", Duration.ofDays(1))))
        assertEquals(listOf(HazardProblem.NOTE_TOO_LONG), HazardReports.problems(HazardDraft(HazardType.SNOW, here, "x".repeat(301), Duration.ofDays(1))))
        assertEquals(listOf(HazardProblem.TOO_LONG_LASTING), HazardReports.problems(HazardDraft(HazardType.SNOW, here, "", Duration.ofDays(31))))
    }

    @Test
    fun defaultsSuitEachKind() {
        assertEquals(Duration.ofDays(30), HazardReports.defaultLasts(HazardType.WASHOUT))
        assertEquals(Duration.ofDays(3), HazardReports.defaultLasts(HazardType.BEAR_ACTIVITY))
        assertTrue(HazardReports.LASTS_CHOICES.all { it <= HazardReports.MAX_LASTS })
        assertTrue(HazardType.entries.all { HazardReports.defaultLasts(it) in HazardReports.LASTS_CHOICES })
    }

    @Test
    fun expiredOrClearedReportsStopShowing() {
        assertTrue(HazardReports.showing(hazard("a", here), now))
        assertFalse(HazardReports.showing(hazard("b", here, expires = now), now))
        assertTrue(HazardReports.showing(hazard("c", here, confirms = 1, clears = 2), now))
        assertFalse(HazardReports.showing(hazard("d", here, confirms = 1, clears = 3), now))
    }

    @Test
    fun hazardsAlongATrailInOrder() {
        // A line running north about 2.2 km.
        val line = listOf(GeoPoint(36.10, -96.25), GeoPoint(36.12, -96.25))
        val near = HazardReports.along(
            line,
            listOf(
                hazard("far-along", GeoPoint(36.118, -96.2505)),
                hazard("early", GeoPoint(36.102, -96.2495)),
                hazard("off", GeoPoint(36.11, -96.24)), // about 900 m east
                hazard("expired", GeoPoint(36.11, -96.25), expires = now.minusSeconds(1)),
            ),
            now,
        )
        assertEquals(listOf("early", "far-along"), near.map { it.hazard.id })
        assertTrue(near[0].alongMeters < near[1].alongMeters)
        assertTrue(near.all { it.offMeters <= HazardReports.NEAR_TRAIL_METERS })
    }

    @Test
    fun serverCodesRoundTrip() {
        HazardType.entries.forEach { assertEquals(it, hazardTypeOf(it.code)) }
        assertEquals("bear_activity", HazardType.BEAR_ACTIVITY.code)
        assertEquals(HazardType.OTHER, hazardTypeOf("volcano"))
        assertEquals(HazardVote.CLEAR, HazardVote.of("clear"))
    }
}
