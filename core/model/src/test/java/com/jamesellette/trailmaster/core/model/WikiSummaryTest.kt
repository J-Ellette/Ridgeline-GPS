/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WikiSummaryTest {
    @Test
    fun aPlacesSummaryNeedsAnEnglishArticleAndText() {
        val details = mapOf("wikipedia" to "en:Longs Peak", "wikipedia_summary" to "Longs Peak is a mountain.")
        assertEquals(WikiSummary("Longs Peak", "Longs Peak is a mountain."), WikiSummary.of(details))
        assertNull(WikiSummary.of(mapOf("wikipedia" to "en:Longs Peak")))
        assertNull(WikiSummary.of(mapOf("wikipedia" to "fr:Longs Peak", "wikipedia_summary" to "Un sommet.")))
        assertNull(WikiSummary.of("Longs Peak", " "))
    }

    @Test
    fun linksToTheArticle() {
        assertEquals("https://en.wikipedia.org/wiki/Longs_Peak", WikiSummary("Longs Peak", "x").url)
        assertEquals("https://en.wikipedia.org/wiki/Centennial_Trail_%28South_Dakota%29", WikiSummary("Centennial Trail (South Dakota)", "x").url)
        assertEquals("https://en.wikipedia.org/wiki/Northville%E2%80%93Placid_Trail", WikiSummary("Northville–Placid Trail", "x").url)
    }

    @Test
    fun anOsmDescriptionCopiedFromWikipediaIsntShownTwice() {
        val barr = WikiSummary("Barr Trail", "Barr Trail is a 13-mile (21 km) trail in the Pike National Forest. It ends at the summit.")
        assertEquals(true, barr.repeats("Barr Trail is a 13-mile (21 km) trail in the Pike National Forest"))
        assertEquals(false, barr.repeats("Steep; start early to beat afternoon storms."))
        assertEquals(false, barr.repeats(" "))
    }

    @Test
    fun aPoiReadsItFromItsDetails() {
        val poi = Poi(
            "n1", "Longs Peak", PoiCategory.PEAK, GeoPoint(40.255, -105.615), updatedAt = Instant.EPOCH,
            details = mapOf("wikipedia" to "en:Longs Peak", "wikipedia_summary" to "A fourteener."),
        )
        assertEquals("A fourteener.", poi.wikipedia?.text)
        assertNull(poi.copy(details = emptyMap()).wikipedia)
    }
}
