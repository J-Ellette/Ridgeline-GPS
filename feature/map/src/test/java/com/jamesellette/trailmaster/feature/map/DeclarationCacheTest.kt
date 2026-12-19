package com.jamesellette.trailmaster.feature.map

import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class DeclarationCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val today = LocalDate.parse("2026-12-18")
    private fun snapshot(day: Int) =
        """{"date":"2026-12-$day","counties":{"08069":{"DR-TEST":["2026-12-10","Exercise"]}}}"""

    @Test fun declarationAfterStartAppearsOnceOnReturnTrip() {
        val county = County("08069", "Larimer")
        val start = County("08031", "Denver")
        val data = org.json.JSONObject(snapshot(17))
        assertTrue(routeDeclarations(listOf(start), data).isEmpty())
        val found = routeDeclarations(listOf(start, county, start, county), data).single()
        assertEquals(county, found.county)
        assertEquals("DR-TEST", found.id)
        assertEquals("Exercise", found.title)
        assertEquals("2026-12-10", found.date)
    }

    @Test fun refreshSurvivesRestartAndRejectsDamagedOrOlderData() {
        val file = File(folder.root, "cache")
        fun cache() = DeclarationCache(file) { snapshot(15) }
        cache().read(today) { snapshot(17) }
        assertEquals(snapshot(17), file.readText())
        for (bad in listOf("{", snapshot(16), snapshot(19), snapshot(18).replace("Exercise", ""))) {
            assertEquals("2026-12-17", cache().read(today) { bad }.getString("date"))
            assertEquals(snapshot(17), file.readText())
        }
        val offline = cache().read(today) { throw java.io.IOException() }
        assertEquals("Exercise", offline.getJSONObject("counties").getJSONObject("08069").getJSONArray("DR-TEST").getString(1))
        cache().read(today) { """{"date":"2026-12-18","counties":{}}""" }
        assertEquals(0, cache().read(today).getJSONObject("counties").length())
    }

    @Test fun packagedSnapshotWorksOfflineAndFutureDatesAreHidden() {
        val file = folder.newFile()
        file.writeText("broken")
        val cache = DeclarationCache(file) { File("src/main/assets/guardian/declarations.json").readText() }
        val packaged = cache.read(LocalDate.MAX)
        assertNotEquals("0001-01-01", packaged.getString("date"))
        assertEquals(0, cache.read(LocalDate.MIN).getJSONObject("counties").length())
    }
}
