package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session SP2: park hours, closures and one marker per place. */
class ParkPlacesTest {
    private fun poi(id: String, name: String, category: PoiCategory, lat: Double, lon: Double, details: Map<String, String> = emptyMap()) =
        Poi(id, name, category, GeoPoint(lat, lon), updatedAt = Instant.EPOCH, details = details)

    private val center = poi(
        "nps:v1", "Main Visitor Center", PoiCategory.NPS_VISITOR_CENTER, 39.0, -106.0,
        mapOf(
            "hours" to "Main Visitor Center\t9:00AM - 5:00PM\t9:00AM - 5:00PM\t9:00AM - 5:00PM\t9:00AM - 5:00PM\t9:00AM - 5:00PM\tClosed\t",
            "closures" to "2026-12-25\t2026-12-25\tChristmas\tClosed\n2026-12-24\t2026-12-24\tEve\t9:00AM - 1:00PM\n2027-06-01\t2027-06-01\tLater\tClosed\nbad line",
            "park" to "abcd",
        ),
    )

    @Test
    fun hoursAndClosures() {
        // Monday 21 December 2026.
        assertEquals("9:00AM - 5:00PM", ParkPlaces.hoursOn(center, LocalDate.of(2026, 12, 21)))
        assertEquals("9:00AM - 1:00PM", ParkPlaces.hoursOn(center, LocalDate.of(2026, 12, 24)))
        assertEquals("Closed", ParkPlaces.hoursOn(center, LocalDate.of(2026, 12, 25)))
        assertEquals("Closed", ParkPlaces.hoursOn(center, LocalDate.of(2026, 12, 26)))
        // A blank day is unknown, not closed.
        assertNull(ParkPlaces.hoursOn(center, LocalDate.of(2026, 12, 27)))
        val ahead = ParkPlaces.closuresAhead(center, LocalDate.of(2026, 12, 20))
        assertEquals(listOf("Eve", "Christmas"), ahead.map { it.name })
        assertTrue(ahead[1].closed)
        assertEquals("https://www.nps.gov/abcd/index.htm", ParkPlaces.pageUrl(center))
    }

    @Test
    fun oneMarkerPerPlace() {
        val camp = poi("nps:c1", "Moraine Park Campground", PoiCategory.NPS_CAMPGROUND, 40.3606, -105.6000, mapOf("ridb" to "232463"))
        val ridb = poi("ridb:c232463", "Rocky Mountain National Park Moraine Park Campground", PoiCategory.RIDB_CAMPGROUND, 40.3610, -105.6010)
        val osmCamp = poi("osm:1", "Moraine Park Campground", PoiCategory.BACKCOUNTRY_CAMPSITE, 40.3615, -105.6005)
        val otherCamp = poi("osm:2", "Aspenglen Campground", PoiCategory.BACKCOUNTRY_CAMPSITE, 40.3608, -105.6001)
        val farNamesake = poi("osm:3", "Moraine Park Campground", PoiCategory.BACKCOUNTRY_CAMPSITE, 40.5, -105.6)
        val ranger = poi("osm:4", "Main Visitor Center", PoiCategory.RANGER_STATION, 39.0005, -106.0)
        val merged = ParkPlaces.merge(listOf(camp, center), listOf(ridb, osmCamp, otherCamp, farNamesake, ranger))
        assertEquals(setOf("osm:2", "osm:3", "nps:c1", "nps:v1"), merged.map { it.id }.toSet())
        assertEquals("yes", merged.single { it.id == "nps:c1" }.details["osm"])
        assertEquals("yes", merged.single { it.id == "nps:v1" }.details["osm"])
        assertEquals(listOf(ridb), ParkPlaces.merge(emptyList(), listOf(ridb)))
    }

    @Test
    fun namesMatchStrictly() {
        assertTrue(ParkPlaces.sameName("Ponderosa Campground", "Ponderosa Campground (CO)"))
        assertFalse(ParkPlaces.sameName("Cottonwood Cove Campground", "Cottonwood Cove RV Park"))
        assertFalse(ParkPlaces.sameName("Campground", "Campground"))
    }

    @Test
    fun parkPlacesHaveAChip() {
        assertEquals(PoiGroup.CAMPING, PoiGroup.entries.single { PoiCategory.NPS_CAMPGROUND in it.categories })
        assertEquals(PoiGroup.SERVICES, PoiGroup.entries.single { PoiCategory.NPS_VISITOR_CENTER in it.categories })
    }
}
