/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StateParksTest {
    private val oklahoma = BoundingBox(33.62, -103.0, 37.0, -94.43)
    private val texas = BoundingBox(25.84, -106.65, 36.5, -93.51)
    private val arkansas = BoundingBox(33.0, -94.62, 36.5, -89.64)

    private fun trail(manager: LandManager, start: GeoPoint = GeoPoint(36.13, -96.33)) = Trail(
        id = "w1", name = "Keystone Loop", lengthMeters = 3000.0, ascentMeters = 50.0, descentMeters = 50.0,
        shape = TrailShape.LOOP, difficulty = Difficulty.EASY, landManager = manager, start = start,
        bounds = BoundingBox(start.latitude, start.longitude, start.latitude + 0.01, start.longitude + 0.01),
        updatedAt = Instant.parse("2026-12-20T00:00:00Z"),
    )

    @Test
    fun `the shipped list has all 50 states with https links`() {
        val all = StateParks.all
        assertEquals(50, all.size)
        all.values.forEach { a ->
            assertTrue(a.code, a.site.startsWith("https://"))
            assertTrue(a.code, a.booking == null || a.booking!!.startsWith("https://"))
            assertTrue(a.code, a.fees == null || a.fees!!.startsWith("https://"))
        }
        assertEquals("Oklahoma State Parks", all.getValue("OK").name)
        assertEquals("https://www.travelok.com/state-parks/bookings", all.getValue("OK").booking)
        assertEquals("https://okstateparks.reserveamerica.com/posProducts.do?contractCode=OK&tti=Annual%20Passes", all.getValue("OK").fees)
        assertEquals(LocalDate.of(2026, 12, 20), all.getValue("OK").checked)
    }

    @Test
    fun `empty links and dates stay empty and bad rows are left out`() {
        val list = StateParks.parse(
            "# comment\ncode\tagency\tsite\tbooking\tfees\tchecked\n" +
                "XX\tSomewhere Parks\thttps://parks.example\t\t\t\n" +
                "YY\tNo Site\t\t\t\t2026-12-20\n" +
                "ZZ\tBad Link\thttp://insecure.example\tjavascript:x\t\t2026-12-20\n",
        )
        assertEquals(setOf("XX"), list.keys)
        val xx = list.getValue("XX")
        assertNull(xx.booking)
        assertNull(xx.fees)
        assertNull(xx.checked)
    }

    @Test
    fun `only a state park trail gets its agency`() {
        assertEquals("OK", StateParks.forTrail(trail(LandManager.STATE_PARK), "OK")?.code)
        assertEquals("OK", StateParks.forTrail(trail(LandManager.STATE_PARK), "ok")?.code)
        listOf(LandManager.LOCAL_PARK, LandManager.NATIONAL_FOREST, LandManager.NATIONAL_PARK, LandManager.UNKNOWN).forEach {
            assertNull(it.name, StateParks.forTrail(trail(it), "OK"))
        }
        assertNull(StateParks.forTrail(trail(LandManager.STATE_PARK), null))
    }

    @Test
    fun `a trail across a state line goes by its start`() {
        // One file: that state, whatever the box says.
        assertEquals("OK", StateParks.stateOf(GeoPoint(36.13, -96.33), listOf("OK" to oklahoma)))
        // Starts in Oklahoma, near Arkansas: only Oklahoma's area holds the start.
        assertEquals("OK", StateParks.stateOf(GeoPoint(35.4, -94.7), listOf("AR" to arkansas, "OK" to oklahoma)))
        // Both areas hold it: the smaller one.
        assertEquals("OK", StateParks.stateOf(GeoPoint(34.0, -97.0), listOf("TX" to texas, "OK" to oklahoma)))
        assertNull(StateParks.stateOf(GeoPoint(40.0, -80.0), listOf("TX" to texas, "OK" to oklahoma)))
        assertNull(StateParks.stateOf(GeoPoint(40.0, -80.0), emptyList()))
    }
}
