package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CountySafetyTest {
    private val assets = File("src/main/assets/guardian")
    private fun county(p: GeoPoint) = countyAt(File(assets, "counties.bin").inputStream(), p)

    @Test fun coloradoRadioAndSameCodeWorkOffline() {
        val point = GeoPoint(40.5853, -105.0844)
        val larimer = requireNotNull(county(point))
        assertEquals("08069", larimer.code)
        val radio = requireNotNull(radioAt(File(assets, "radio.tsv").inputStream(), larimer, point))
        assertEquals("008069", radio.same)
        assertTrue(radio.mhz.toDouble() in 162.4..162.55)
        assertTrue(radio.call.isNotBlank())
        assertEquals("41051",county(GeoPoint(45.52,-122.68))?.code)
        assertNull(county(GeoPoint(0.0,0.0)))
    }

    @Test fun skipCloserPartialAndAdjacentCountyTransmitters() {
        val input = "date\n008069\tA\t162.500\t40\t-105\tA\tNORTH\n008067\tB\t162.450\t40\t-105\tB\t-\n"
        assertNull(radioAt(input.byteInputStream(), County("08069","Larimer"),GeoPoint(40.0,-105.0)))
    }
}
