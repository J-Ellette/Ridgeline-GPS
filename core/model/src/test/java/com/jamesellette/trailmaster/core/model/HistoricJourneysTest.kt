/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricJourneysTest {
    private fun stop(id: String, lat: Double?) =
        StoryStop(id, id, "", lat?.let { GeoPoint(it, -75.0) }, "", "", "")

    private fun journey(id: String, year: Int, vararg categories: HistoricCategory) = HistoricJourney(
        id = id, title = "Walk $id", author = "A. Walker", book = "Book $id", published = year + 1, edition = "", publicDomain = "",
        url = "", travelled = "", year = year, method = "foot", categories = categories.toList(), summary = "", context = "",
        lengthMeters = 0.0,
        stops = listOf(stop("a", 40.0), stop("b", 40.01), stop("c", 40.02), stop("lost", null)),
        segments = listOf(
            HistoricSegment("a", "b", Confidence.VERIFIED, "", listOf(GeoPoint(40.0, -75.0), GeoPoint(40.01, -75.0))),
            HistoricSegment("b", "c", Confidence.APPROXIMATE, "", listOf(GeoPoint(40.01, -75.0), GeoPoint(40.02, -75.0))),
        ),
        sections = listOf(HistoricSection("Second half", "b", "c")),
        walkToday = WalkToday("", "", "", emptyList()),
    )

    @Test
    fun categoriesFollowTheListOrderAndSkipEmptyOnes() {
        val muir = journey("muir", 1867, HistoricCategory.JOHN_MUIR, HistoricCategory.SOUTH)
        val early = journey("early", 1805, HistoricCategory.SOUTH)
        val grouped = HistoricJourneys.byCategory(listOf(muir, early))
        assertEquals(listOf(HistoricCategory.JOHN_MUIR, HistoricCategory.SOUTH), grouped.map { it.first })
        // Oldest first, and a journey shows under each of its categories.
        assertEquals(listOf("early", "muir"), grouped[1].second.map { it.id })
    }

    @Test
    fun theLineJoinsSegmentsWithoutRepeatingStops() {
        val j = journey("x", 1900)
        assertEquals(3, j.line.size)
        assertEquals(40.0, j.bounds!!.south, 1e-9)
        assertEquals(40.02, j.bounds!!.north, 1e-9)
    }

    @Test
    fun sectionsAndDistances() {
        val j = journey("x", 1900)
        assertEquals(listOf("b"), HistoricJourneys.segments(j, j.sections.single()).map { it.fromStop })
        assertTrue(HistoricJourneys.segments(j, HistoricSection("Backwards", "c", "a")).isEmpty())
        val d = HistoricJourneys.stopDistances(j)
        assertEquals(0.0, d.getValue("a"), 0.0)
        assertEquals(2224.0, d.getValue("c"), 10.0)
        assertTrue("lost" !in d)
    }

    @Test
    fun searchLooksAtTitlesAuthorsAndStops() {
        val js = listOf(journey("x", 1900), journey("y", 1901))
        assertEquals(listOf("y"), HistoricJourneys.search(js, "walk y").map { it.id })
        assertEquals(2, HistoricJourneys.search(js, "LOST").size)
        assertTrue(HistoricJourneys.search(js, "  ").isEmpty())
    }
}
