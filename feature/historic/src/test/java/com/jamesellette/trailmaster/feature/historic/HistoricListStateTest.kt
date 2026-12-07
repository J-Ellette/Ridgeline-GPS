/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.historic

import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.WalkToday
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoricListStateTest {
    private fun journey(id: String, method: String, vararg categories: HistoricCategory) = HistoricJourney(
        id, "Title $id", "Author $id", "Book", 1900, "", "", "", "", 1899, method, categories.toList(), "", "", 0.0,
        emptyList(), emptyList(), emptyList(), WalkToday("", "", "", emptyList()),
    )

    private val all = listOf(
        journey("a", "foot", HistoricCategory.JOHN_MUIR),
        journey("b", "horseback and foot", HistoricCategory.ROCKIES),
        journey("c", "mule and foot", HistoricCategory.SOUTHWEST),
    )

    @Test
    fun methodsOnOfferAreThoseTheJourneysUse() {
        assertEquals(listOf(TravelMethod.FOOT, TravelMethod.HORSEBACK, TravelMethod.MULE), HistoricListState(all = all).methods)
    }

    @Test
    fun filtersByMethodAndSearch() {
        val horse = HistoricListState(all = all, method = TravelMethod.HORSEBACK)
        assertEquals(listOf(HistoricCategory.ROCKIES), horse.groups.map { it.first })
        assertEquals(listOf("c"), HistoricListState(all = all, query = "author c").shown.map { it.id })
        assertEquals(3, HistoricListState(all = all, method = TravelMethod.FOOT).shown.size)
    }
}
