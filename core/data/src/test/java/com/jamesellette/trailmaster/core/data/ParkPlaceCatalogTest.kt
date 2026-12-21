package com.jamesellette.trailmaster.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.data.hazards.ParkPlaceCatalog
import com.jamesellette.trailmaster.core.model.ParkPlaces
import com.jamesellette.trailmaster.core.model.PoiCategory
import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Session SP2: the bundled national park places answer offline with hours, sites, water and the Recreation.gov match. */
@RunWith(AndroidJUnit4::class)
class ParkPlaceCatalogTest {
    @Test
    fun bundledParkPlacesWorkOffline() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "test-nps.db")
        GZIPInputStream(context.assets.open("nps-v1.bin")).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(1, db.version)
            fun place(id: String) = ParkPlaceCatalog.query(db, "id = ?", arrayOf(id)).single()
            val center = place("v43cb2bd0-1913-410f-8b61-f8e7907b353c")
            assertEquals(PoiCategory.NPS_VISITOR_CENTER, center.category)
            assertEquals("nps:v43cb2bd0-1913-410f-8b61-f8e7907b353c", center.id)
            assertEquals("Coronado National Memorial", center.details["park_name"])
            assertTrue(ParkPlaces.weekHours(center).isNotEmpty())
            assertNotNull(center.details["collected"])

            val camp = place("cc4cb1781-c59f-4065-afe3-f7a327b075a2")
            assertEquals(PoiCategory.NPS_CAMPGROUND, camp.category)
            assertEquals("34", camp.details["first_come"])
            assertEquals("No water", camp.details["water"])
            // Blank in the source stays absent, so the sheet says "not listed" rather than "no".
            assertNull(camp.details["booking"])

            val moraine = place("cd322e1e9-8058-4c42-80a3-9fbc82583190")
            assertEquals("232463", ParkPlaces.recreationGovId(moraine))

            val all = ParkPlaceCatalog.query(db, "1", emptyArray())
            assertTrue(all.count { it.category == PoiCategory.NPS_VISITOR_CENTER } > 500)
            assertTrue(all.count { it.category == PoiCategory.NPS_CAMPGROUND } > 500)
        }
    }
}
