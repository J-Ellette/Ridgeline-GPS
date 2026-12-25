/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvironmentalTest {
    @Test fun ruuviRawV2DecodesBigEndianAndMac() {
        val data = byteArrayOf(5, 0x13, 0x88.toByte(), 0x53, 0x94.toByte(), 0xc3.toByte(), 0x50, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 7, 0xaa.toByte(), 0xbb.toByte(), 0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte())
        val packet = EnvironmentalCodec.ruuvi(data, 1000)!!
        assertEquals(25.0, packet.reading.temperatureC!!, 0.001)
        assertEquals(53.49, packet.reading.humidityPercent!!, 0.001)
        assertEquals(1000.0, packet.reading.pressureHpa!!, 0.001)
        assertEquals(7, packet.sequence)
        assertEquals("AA:BB:CC:DD:EE:FF", packet.mac)
        assertNull(EnvironmentalCodec.ruuvi(byteArrayOf(3, 0, 0), 1000))
    }

    @Test fun ruuviInvalidSentinelsAreMissingNotZero() {
        val packet = EnvironmentalCodec.ruuvi(byteArrayOf(5, 0x80.toByte(), 0, 0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte()), 1000)!!
        assertNull(packet.reading.temperatureC)
        assertNull(packet.reading.humidityPercent)
        assertNull(packet.reading.pressureHpa)
    }

    @Test fun essUsesLittleEndianAndRejectsInvalidValues() {
        assertEquals(-12.34, EnvironmentalCodec.characteristic(EnvironmentalCodec.TEMPERATURE, byteArrayOf(0x2e, 0xfb.toByte()), 1)!!.temperatureC!!, 0.001)
        assertEquals(42.5, EnvironmentalCodec.characteristic(EnvironmentalCodec.HUMIDITY, byteArrayOf(0x9a.toByte(), 0x10), 1)!!.humidityPercent!!, 0.001)
        assertEquals(1013.25, EnvironmentalCodec.characteristic(EnvironmentalCodec.PRESSURE, byteArrayOf(0x02, 0x76, 0x0f, 0), 1)!!.pressureHpa!!, 0.001)
        assertNull(EnvironmentalCodec.characteristic(EnvironmentalCodec.TEMPERATURE, byteArrayOf(0, 0x80.toByte()), 1)!!.temperatureC)
        assertNull(EnvironmentalCodec.characteristic(EnvironmentalCodec.HUMIDITY, byteArrayOf(0xff.toByte(), 0xff.toByte()), 1)!!.humidityPercent)
        assertNull(EnvironmentalCodec.characteristic(EnvironmentalCodec.PRESSURE, byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte()), 1)!!.pressureHpa)
        assertNull(EnvironmentalCodec.characteristic(EnvironmentalCodec.PRESSURE, byteArrayOf(1), 1))
    }

    @Test fun mergedFieldsExpireIndependently() {
        val old = EnvironmentalReading(temperatureC = 10.0, humidityPercent = 50.0, atMillis = 1_000)
        val newer = EnvironmentalReading(pressureHpa = 1013.0, atMillis = 130_000)
        val merged = old.merge(newer)
        assertEquals(10.0, merged.temperatureC!!, 0.0)
        assertEquals(50.0, merged.humidityPercent!!, 0.0)
        assertEquals(1013.0, merged.pressureHpa!!, 0.0)
        val fresh = merged.fresh(130_000)
        assertNull(fresh.temperatureC)
        assertNull(fresh.humidityPercent)
        assertEquals(1013.0, fresh.pressureHpa!!, 0.0)
        assertTrue(fresh.hasValues)
        assertFalse(merged.fresh(300_000).hasValues)
        assertEquals(10.0, old.fresh(500).temperatureC!!, 0.0)
    }

    @Test fun pressureAltitudeUsesStandardAtmosphere() {
        assertEquals(0.0, EnvironmentalCodec.pressureAltitude(1013.25), 0.001)
        assertTrue(EnvironmentalCodec.pressureAltitude(900.0) > 900)
    }
}
