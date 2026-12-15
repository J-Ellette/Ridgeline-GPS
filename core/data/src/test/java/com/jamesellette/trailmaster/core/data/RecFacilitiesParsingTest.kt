package com.jamesellette.trailmaster.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.hazards.RecFacilitiesRepository
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecFacilitiesParsingTest {
    @Test
    fun readsFacilitiesAndDropsUnsafeOrNamelessOnes() {
        val body = JSONObject(
            """{"facilities":[
              {"id":"1","name":"Elk Camp","type":"campground","km":3.2,"reservable":true,"url":"https://www.recreation.gov/camping/campgrounds/1","phone":"555"},
              {"id":"2","name":"Permit Office","type":"permit","km":9,"url":"https://www.recreation.gov/permits/2","phone":null},
              {"id":"3","name":"Bad link","type":"campground","km":1,"url":"http://evil.example"},
              {"id":"4","name":" ","type":"campground","km":1,"url":"https://www.recreation.gov/x"}
            ]}""",
        )
        val parsed = RecFacilitiesRepository.parse(body, Instant.EPOCH).facilities
        assertEquals(listOf("Elk Camp", "Permit Office"), parsed.map { it.name })
        assertTrue(parsed[0].reservable)
        assertFalse(parsed[0].isPermit)
        assertTrue(parsed[1].isPermit)
        assertNull(parsed[1].phone)
    }
}
