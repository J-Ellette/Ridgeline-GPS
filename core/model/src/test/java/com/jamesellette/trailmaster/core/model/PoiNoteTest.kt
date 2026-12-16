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

class PoiNoteTest {
    private fun poi(category: PoiCategory, vararg details: Pair<String, String>) =
        Poi("n1", "Test", category, GeoPoint(40.0, -105.0), updatedAt = Instant.EPOCH, details = details.toMap())

    @Test
    fun springsAreUnreliableAndNeedTreating() {
        assertEquals(listOf(PoiNote.WaterMayBeUnreliable, PoiNote.TreatWater), PoiNote.of(poi(PoiCategory.SPRING)))
    }

    @Test
    fun tapsAreUnreliableOnlyWhenSeasonal() {
        assertTrue(PoiNote.of(poi(PoiCategory.DRINKING_WATER)).isEmpty())
        val seasonal = PoiNote.of(poi(PoiCategory.DRINKING_WATER, "seasonal" to "summer"))
        assertEquals(listOf(PoiNote.WaterMayBeUnreliable, PoiNote.Seasonal("summer")), seasonal)
        assertEquals(listOf(PoiNote.NotDrinkingWater), PoiNote.of(poi(PoiCategory.DRINKING_WATER, "drinking_water" to "no")))
    }

    @Test
    fun campsiteRulesAndFees() {
        val notes = PoiNote.of(
            poi(PoiCategory.BACKCOUNTRY_CAMPSITE, "bear_box" to "yes", "fee" to "yes", "reservation" to "required",
                "backcountry" to "yes", "food_storage" to "bear canister required", "opening_hours" to "May-Oct"),
        )
        assertEquals(
            listOf(PoiNote.BearBox, PoiNote.FoodStorage("bear canister required"), PoiNote.OpeningHours("May-Oct"), PoiNote.Fee,
                PoiNote.ReservationNeeded, PoiNote.Backcountry),
            notes,
        )
        assertEquals(listOf(PoiNote.NoFee), PoiNote.of(poi(PoiCategory.SHELTER, "fee" to "no")))
    }

    @Test
    fun groupsCoverEveryCategoryOnce() {
        val all = PoiGroup.entries.flatMap { it.categories }
        assertEquals(PoiCategory.entries.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        assertFalse(PoiCategory.PEAK in PoiGroup.categories(PoiGroup.DEFAULT))
    }

    @Test
    fun overturePlacesKnowTheirSources() {
        val shop = poi(PoiCategory.OUTFITTER, "data_source" to "Overture Maps", "overture_sources" to "Foursquare, Meta")
        assertTrue(shop.fromOverture)
        assertFalse(shop.fromGnis)
        assertEquals("Foursquare, Meta", shop.overtureSources)
        assertFalse(poi(PoiCategory.GROCERY).fromOverture)
        assertEquals("", poi(PoiCategory.GROCERY).overtureSources)
        assertTrue(PoiCategory.OUTFITTER in PoiGroup.AROUND_TOWN.categories)
        assertTrue(PoiCategory.GROCERY in PoiGroup.AROUND_TOWN.categories)
    }

    @Test
    fun readingsGoStaleAfterTwoDays() {
        val r = GaugeReading("USGS-1", "Creek", 100.0, 12.0, 2.1, Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-01T01:00:00Z"))
        assertFalse(r.isStale(Instant.parse("2026-12-02T00:00:00Z")))
        assertTrue(r.isStale(Instant.parse("2026-12-03T01:00:00Z")))
    }

    @Test
    fun findsWhereAPointIsAlongALine() {
        // A line 2 km east along latitude 40, then 1 km north.
        val east = 2000 / (111_195.0 * kotlin.math.cos(Math.toRadians(40.0)))
        val line = listOf(GeoPoint(40.0, -105.0), GeoPoint(40.0, -105.0 + east), GeoPoint(40.0 + 1000 / 111_195.0, -105.0 + east))
        val spring = alongLine(line, GeoPoint(40.0 + 100 / 111_195.0, -105.0 + east / 2))!!
        assertEquals(1000.0, spring.alongMeters, 5.0)
        assertEquals(100.0, spring.offMeters, 2.0)
        val shelter = alongLine(line, GeoPoint(40.0 + 500 / 111_195.0, -105.0 + east * 1.01))!!
        assertEquals(2500.0, shelter.alongMeters, 25.0)
    }
}
