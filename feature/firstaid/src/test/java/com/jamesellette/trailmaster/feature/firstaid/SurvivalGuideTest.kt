/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.firstaid

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurvivalGuideTest {
    private val pack = SurvivalGuide.parse(File("src/main/assets/survival-guide/v1/pack.json").readText())

    @Test fun packHasReviewedTopicsAndOfflineImages() {
        assertEquals(6, pack.topics.size)
        assertEquals(1, pack.version)
        assertTrue(pack.topics.all { it.review.status == "approved-general" && it.review.reviewer.isNotBlank() && it.review.date.isNotBlank() })
        assertTrue(pack.topics.all { it.image != null && it.image.alt.isNotBlank() && File("src/main/assets/${it.image.path}").isFile })
        assertTrue(File("src/main/assets/${pack.licensePath}").isFile)
        assertFalse(pack.topics.any { it.id == "medical" || it.id == "fire" || it.id == "food" })
    }

    @Test fun keywordSearchAndCrossLinksUseStableIds() {
        assertEquals("water", SurvivalGuide.search(pack, "water purification").first().id)
        assertEquals("weather", SurvivalGuide.search(pack, "forecast").first().id)
        assertEquals(pack.topics, SurvivalGuide.search(pack, "   "))
        assertTrue(pack.topics.all { t -> t.links.all { id -> pack.topics.any { it.id == id } } })
        assertTrue(pack.topics.all { t -> t.firstAid.all { it in setOf("check", "cold", "heat") } })
    }

    @Test fun bookmarksSurvivePackUpdatesAndOfferRetiredReplacement() {
        val saved = setOf("water", "old")
        val updated = pack.copy(version = 2, topics = pack.topics.filterNot { it.id == "water" }, retired = listOf(SurvivalRetired("water", "overview"), SurvivalRetired("old")))
        val state = SurvivalGuide.bookmarks(updated, saved)
        assertTrue(state.active.isEmpty())
        assertEquals(listOf("water", "old"), state.retired.map { it.id })
        assertEquals(setOf("overview", "old"), SurvivalGuide.replace(updated, saved, "water"))
        assertEquals(setOf("water"), SurvivalGuide.replace(updated, saved, "old"))
        assertEquals(listOf("water"), SurvivalGuide.bookmarks(pack.copy(version = 2), saved).active)
        assertEquals(listOf("old"), SurvivalGuide.bookmarks(pack.copy(version = 2), saved).retired.map { it.id })
    }

    @Test fun reusableTextIncludesAttributionReviewAndImageDescription() {
        val text = SurvivalGuide.text(pack, pack.topics.first())
        assertTrue(text.contains("Kyle Corry"))
        assertTrue(text.contains("CC BY-SA 4.0"))
        assertTrue(text.contains("Ridgeline editorial review"))
        assertTrue(text.contains("Image description:"))
        assertTrue(text.contains(pack.topics.first().source))
    }
}
