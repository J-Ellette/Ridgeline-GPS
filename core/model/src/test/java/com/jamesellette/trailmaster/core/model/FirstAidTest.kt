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

class FirstAidTest {
    private val now = Instant.parse("2026-12-06T18:00:00Z")
    private val here = GeoPoint(36.15, -96.25)

    private fun poi(id: String, category: PoiCategory, lat: Double, details: Map<String, String> = emptyMap()) =
        Poi(id, id, category, GeoPoint(lat, -96.25), updatedAt = now, details = details)

    @Test
    fun emergencyNumbersByCountry() {
        assertEquals("911", EmergencyNumbers.forCountry("us"))
        assertEquals("911", EmergencyNumbers.forCountry(" CA "))
        assertEquals("999", EmergencyNumbers.forCountry("GB"))
        assertEquals("000", EmergencyNumbers.forCountry("au"))
        assertEquals("111", EmergencyNumbers.forCountry("nz"))
        assertEquals("112", EmergencyNumbers.forCountry("de"))
        assertEquals(EmergencyNumbers.FALLBACK, EmergencyNumbers.forCountry(""))
        assertEquals(EmergencyNumbers.FALLBACK, EmergencyNumbers.forCountry(null))
    }

    @Test
    fun phoneNumbersPreferTheEmergencyLine() {
        assertEquals("+1 555 0100", FirstAidHelp.phone(poi("a", PoiCategory.HOSPITAL, 36.2, mapOf("phone" to "+1 555 0100;+1 555 0101"))))
        assertEquals("911", FirstAidHelp.phone(poi("b", PoiCategory.RESCUE_BASE, 36.2, mapOf("phone" to "+1 555 0100", "emergency:phone" to "911"))))
        assertEquals("+1 555 0102", FirstAidHelp.phone(poi("c", PoiCategory.RANGER_STATION, 36.2, mapOf("phone" to " ", "contact:phone" to "+1 555 0102"))))
        assertNull(FirstAidHelp.phone(poi("d", PoiCategory.URGENT_CARE, 36.2)))
    }

    @Test
    fun nearestOfEachKindInOrder() {
        val pois = (1..5).map { poi("h$it", PoiCategory.HOSPITAL, 36.15 + it * 0.1) } +
            poi("r1", PoiCategory.RANGER_STATION, 36.3) +
            poi("u1", PoiCategory.URGENT_CARE, 36.16) +
            poi("p1", PoiCategory.PEAK, 36.151)
        val help = FirstAidHelp.nearest(here, pois)
        assertEquals(listOf("h1", "h2", "h3", "u1", "r1"), help.map { it.poi.id })
        assertEquals(listOf(HelpKind.HOSPITAL, HelpKind.HOSPITAL, HelpKind.HOSPITAL, HelpKind.URGENT_CARE, HelpKind.RANGER), help.map { it.kind })
        assertEquals(11_119.0, help.first().distanceMeters, 50.0)
    }
}
