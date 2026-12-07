/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailNamesTest {
    private fun trail(id: String, name: String) = Trail(
        id = id, name = name, lengthMeters = 4800.0, ascentMeters = 0.0, descentMeters = 0.0,
        shape = TrailShape.LOOP, difficulty = Difficulty.EASY, start = GeoPoint(36.2, -96.2),
        bounds = BoundingBox(36.1, -96.3, 36.3, -96.1), updatedAt = Instant.EPOCH,
    )

    private val draft = NameSuggestionDraft("u310900144", "Unnamed trail near Keystone State Park", "Two Rivers Trail", NameSource.SIGN)

    @Test
    fun unnamedTrailsAreKnownByTheirName() {
        assertTrue(trail("u1", "Unnamed trail near Keystone State Park").isUnnamed)
        assertFalse(trail("w1", "Two Rivers Trail").isUnnamed)
    }

    @Test
    fun editLinksOpenTheWayOrRelation() {
        assertEquals("https://www.openstreetmap.org/edit?way=310900144", trail("u310900144", "x").openStreetMapEditUrl)
        assertEquals("https://www.openstreetmap.org/edit?way=12", trail("k12", "x").openStreetMapEditUrl)
        assertEquals("https://www.openstreetmap.org/edit?relation=7", trail("r7", "x").openStreetMapEditUrl)
        assertNull(trail("x9", "x").openStreetMapEditUrl)
        assertNull(trail("u", "x").openStreetMapEditUrl)
    }

    @Test
    fun aGoodSuggestionHasNoProblems() {
        assertEquals(emptyList<NameSuggestionProblem>(), TrailNames.problems(draft))
        assertEquals(emptyList<NameSuggestionProblem>(), TrailNames.problems(draft.copy(link = "https://www.travelok.com/state-parks/keystone")))
    }

    @Test
    fun problemsAreFound() {
        assertEquals(listOf(NameSuggestionProblem.NO_NAME), TrailNames.problems(draft.copy(name = "   ")))
        assertEquals(listOf(NameSuggestionProblem.NAME_TOO_LONG), TrailNames.problems(draft.copy(name = "a".repeat(81))))
        assertEquals(listOf(NameSuggestionProblem.SAME_NAME), TrailNames.problems(draft.copy(currentName = "two rivers trail ")))
        assertEquals(listOf(NameSuggestionProblem.NO_SOURCE), TrailNames.problems(draft.copy(source = null)))
        assertEquals(listOf(NameSuggestionProblem.BAD_LINK), TrailNames.problems(draft.copy(link = "keystone park")))
        assertEquals(listOf(NameSuggestionProblem.NOTE_TOO_LONG), TrailNames.problems(draft.copy(note = "n".repeat(301))))
    }

    @Test
    fun spacesAreTidied() {
        assertEquals("Two Rivers Trail", TrailNames.cleaned(draft.copy(name = "  Two   Rivers Trail ")).name)
    }
}
