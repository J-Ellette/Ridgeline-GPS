/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoricSheetTest {
    private val metadata = """
        {"name": "Ridgeline GPS historic topo maps", "attribution": "USGS",
         "sheets": [
           {"name": "Boulder", "year": 1902, "scale": 62500, "bounds": [-105.5, 40.0, -105.25, 40.25]},
           {"name": "West Denver", "year": 1899, "scale": 125000, "bounds": [-105.5, 39.5, -105.0, 40.25]},
           {"name": "Boulder", "year": 1957, "scale": 24000, "bounds": [-105.375, 40.0, -105.25, 40.125]},
           {"name": "Say \"Hi\"", "year": 1950, "scale": 24000, "bounds": [-106, 39, -105.9, 39.1]}
         ]}
    """.trimIndent()

    @Test
    fun readsTheSheetList() {
        val sheets = HistoricSheet.parseAll(metadata)
        assertEquals(4, sheets.size)
        assertEquals(HistoricSheet("Boulder", 1902, 62500, BoundingBox(40.0, -105.5, 40.25, -105.25)), sheets[0])
        assertEquals("Say \"Hi\"", sheets[3].name)
        assertEquals(emptyList<HistoricSheet>(), HistoricSheet.parseAll("""{"name": "no sheets"}"""))
    }

    @Test
    fun theOldestDetailedSheetIsShownAndCoarseOnesOnlyFillGaps() {
        val sheets = HistoricSheet.parseAll(metadata)
        // Over Boulder: the 1902 1:62,500 beats both the 1957 1:24,000 and the coarse 1899 1:125,000.
        assertEquals(1902, HistoricSheet.shownAt(sheets, GeoPoint(40.02, -105.29))!!.year)
        // South of the Boulder sheet only West Denver covers it.
        assertEquals("West Denver", HistoricSheet.shownAt(sheets, GeoPoint(39.8, -105.2))!!.name)
        assertNull(HistoricSheet.shownAt(sheets, GeoPoint(35.0, -100.0)))
    }
}
