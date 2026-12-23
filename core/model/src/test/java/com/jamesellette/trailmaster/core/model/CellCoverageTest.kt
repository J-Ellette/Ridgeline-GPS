package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CellCoverageTest {
    private val line = listOf(GeoPoint(40.0, -105.0), GeoPoint(40.0, -104.99))

    @Test fun measuresGapButNotUnknown() {
        val r = CellCoverageAlong.of(line, CellCarriers.ATT) { p ->
            when { p.longitude < -104.997 -> true; p.longitude < -104.994 -> false; else -> null }
        }!!
        assertTrue(r.gapMeters > 200)
        assertTrue(r.unknownMeters > 250)
        assertTrue(r.known)
        assertTrue(r.gapShare < 0.5)
    }

    @Test fun unknownIsNotNoCoverage() {
        val r = CellCoverageAlong.of(line, CellCarriers.VERIZON) { null }!!
        assertEquals(0.0, r.gapMeters, 0.0)
        assertEquals(r.lengthMeters, r.unknownMeters, 0.001)
        assertFalse(r.known)
        assertNull(CellCoverageAlong.of(line, "invalid") { false })
        assertNull(CellCoverageAlong.of(emptyList(), CellCarriers.ATT) { false })
    }

    @Test fun fullCoverageAndNoCoverageAreDifferent() {
        assertEquals(0.0, CellCoverageAlong.of(line, CellCarriers.TMOBILE) { true }!!.gapMeters, 0.0)
        val r = CellCoverageAlong.of(line, CellCarriers.TMOBILE) { false }!!
        assertEquals(r.lengthMeters, r.gapMeters, 0.001)
        assertEquals(1.0, r.gapShare, 0.001)
    }

    @Test fun coverageDownloadIncludesRouteLookupZoom() {
        val spec = OfflineRegionSpec("test", OfflineArea.Corridor(line), setOf(MapLayers.COVERAGE.id), false, 10, 10)
        val source = OfflinePlanner.plan(spec).sources.single()
        assertTrue(MapLayers.COVERAGE_MAX_ZOOM in source.zooms!!)
    }
}
