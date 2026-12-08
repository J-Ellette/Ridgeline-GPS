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
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    private fun entry(name: String, kind: ItemKind = ItemKind.ROUTE, t: Long = 0, d: Double? = null, up: Double? = null, extra: String? = null) =
        LibraryEntry(ItemRef(kind, name), name, Instant.ofEpochSecond(t), d, up, extra = extra)

    @Test
    fun normalize_dropsAccentsCaseAndPunctuation() {
        assertEquals("mt elbert s trail", LibrarySearch.normalize("  Mt. Élbert's  Trail!"))
    }

    @Test
    fun matches_everyWordMustStartAWord() {
        val e = entry("Mount Elbert North Trail", extra = "Colorado's highest")
        assertTrue(LibrarySearch.matches("elb", e))
        assertTrue(LibrarySearch.matches("north mount", e))
        assertTrue(LibrarySearch.matches("colorado", e))
        assertTrue(LibrarySearch.matches("ÉLBERT", e))
        assertFalse(LibrarySearch.matches("bert", e))
        assertFalse(LibrarySearch.matches("elbert south", e))
        assertTrue(LibrarySearch.matches("  ", e))
    }

    @Test
    fun find_putsNamesStartingWithTheQueryFirst() {
        val list = listOf(entry("Big Pine Lakes", t = 3), entry("Pine Creek", t = 1), entry("Old Pine Loop", t = 2))
        // Newest first, except that a name starting with the search comes before the rest.
        assertEquals(listOf("Pine Creek", "Big Pine Lakes", "Old Pine Loop"), LibrarySearch.find("pine", list).map { it.name })
        assertEquals(listOf("Big Pine Lakes"), LibrarySearch.find("lakes", list).map { it.name })
    }

    @Test
    fun sort_ordersByTimeNameOrLength() {
        val list = listOf(entry("b", t = 1, d = 5.0), entry("A", t = 3), entry("c", t = 2, d = 9.0))
        assertEquals(listOf("A", "c", "b"), LibrarySort.RECENT.apply(list).map { it.name })
        assertEquals(listOf("A", "b", "c"), LibrarySort.NAME.apply(list).map { it.name })
        assertEquals(listOf("c", "b", "A"), LibrarySort.DISTANCE.apply(list).map { it.name })
        assertEquals(LibrarySort.RECENT, LibrarySort.parse("nonsense"))
    }

    @Test
    fun totals_countKindsAndAddUpLines() {
        val t = LibraryTotals.of(
            listOf(
                entry("r", ItemKind.ROUTE, d = 1000.0, up = 50.0),
                entry("h", ItemKind.RECORDING, d = 2500.0, up = 100.0),
                entry("p", ItemKind.PLACE),
                entry("p2", ItemKind.PLACE),
            ),
        )
        assertEquals(4, t.items)
        assertEquals(2, t.counts[ItemKind.PLACE])
        assertEquals(3500.0, t.distanceMeters, 0.0)
        assertEquals(150.0, t.ascentMeters, 0.0)
    }
}
