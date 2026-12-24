package com.jamesellette.trailmaster.core.database

import com.jamesellette.trailmaster.core.model.PoiCategory
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LongDistanceExtrasTest {
    @Test fun townServicesReadHoursAndExtraShops() {
        val json = """{"towns":[{"poi":"n1","name":"Leadville","lat":39,"lon":-106,"along_m":10,"off_m":20,
            "services":{"POST_OFFICE":{"name":"Post Office","lat":39,"lon":-106,"m":100,
              "details":{"opening_hours":"Mo-Fr 09:00-17:00","hours_source":"All the Places","hours_collected":"2026-12-20"}}},
            "extras":[{"category":"GAS_STATION","name":"Love's","lat":39,"lon":-106,"m":200,
              "details":{"showers":"yes","laundry":"no"}}]}]}"""
        val town = LongDistanceExtras.towns(json).single()
        val post = town.services.single()
        assertEquals(PoiCategory.POST_OFFICE, post.category)
        assertEquals("Mo-Fr 09:00-17:00", post.details["opening_hours"])
        assertEquals("2026-12-20", post.details["hours_collected"])
        assertEquals("yes", town.extraServices.single().details["showers"])
        assertEquals("no", town.extraServices.single().details["laundry"])
    }

    @Test fun oldTownFilesStillReadWithoutDetailsOrExtras() {
        val json = """{"towns":[{"poi":"n1","name":"Town","lat":39,"lon":-106,"along_m":10,"off_m":20,
            "services":{"GROCERY":{"name":"Market","lat":39,"lon":-106,"m":100}}}]}"""
        val town = LongDistanceExtras.towns(json).single()
        assertTrue(town.services.single().details.isEmpty())
        assertTrue(town.extraServices.isEmpty())
    }
}
