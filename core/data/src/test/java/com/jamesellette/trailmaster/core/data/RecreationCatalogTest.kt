package com.jamesellette.trailmaster.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.hazards.RecreationCatalog
import com.jamesellette.trailmaster.core.model.PoiCategory
import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecreationCatalogTest {
    @Test
    fun bundledCatalogHasOfflineDetailsAndSpecificBookingLinks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "test-ridb.db")
        GZIPInputStream(context.assets.open("ridb-v1.bin")).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            fun place(id: String) = RecreationCatalog.query(db, "p.id = ?", arrayOf(id), true).single()
            val campground = place("c10317461")
            assertEquals(PoiCategory.RIDB_CAMPGROUND, campground.category)
            assertTrue(campground.details.getValue("cost").contains("first-come"))
            assertEquals("National Park Service", campground.details["agency"])
            assertEquals("https://www.recreation.gov/camping/campgrounds/10317461", campground.details["url"])
            val site = place("s1")
            assertEquals("6", site.details["people"])
            assertEquals("2", site.details["vehicles"])
            assertEquals("https://www.recreation.gov/camping/campsites/1", site.details["url"])
            val entrance = place("p464")
            assertEquals("Baxter Pass", entrance.details["zone"])
            assertEquals("https://www.recreation.gov/permits/233262", entrance.details["url"])
            val trailhead = com.jamesellette.trailmaster.core.model.GeoPoint(36.844746, -118.297658)
            val nearby = RecreationCatalog.suggestions(trailhead, listOf(campground, entrance))
            assertTrue(nearby.single().isPermit)
            assertTrue(nearby.single().distanceKm < 0.01)
            assertTrue(RecreationCatalog.suggestions(campground.point, listOf(entrance)).isEmpty())
            val dots = RecreationCatalog.query(db, "p.lat BETWEEN 36.84 AND 36.85 AND p.lon BETWEEN -118.30 AND -118.29", emptyArray(), false)
            assertTrue(dots.any { it.id == entrance.id })
        }
    }
}
