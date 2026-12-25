/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class UnitFormatterTest {
    private val imperial = UnitFormatter(UnitSystem.IMPERIAL, Locale.US)
    private val metric = UnitFormatter(UnitSystem.METRIC, Locale.US)

    @Test
    fun defaultIsImperial() {
        assertEquals(UnitSystem.IMPERIAL, UnitFormatter().unitSystem)
        assertEquals(UnitSystem.IMPERIAL, UserPreferences().unitSystem)
    }

    @Test
    fun imperialDistanceSwitchesToFeetWhenShort() {
        assertEquals(Measurement("6.2", "mi"), imperial.distance(10_000.0))
        assertEquals(Measurement("0.1", "mi"), imperial.distance(161.0))
        assertEquals(Measurement("328", "ft"), imperial.distance(100.0))
        assertEquals(Measurement("2,185.0", "mi"), imperial.distance(3_516_400.0))
    }

    @Test
    fun metricDistanceSwitchesToMetresWhenShort() {
        assertEquals(Measurement("10.0", "km"), metric.distance(10_000.0))
        assertEquals(Measurement("999", "m"), metric.distance(999.4))
        assertEquals(Measurement("1.0", "km"), metric.distance(1000.0))
    }

    @Test
    fun elevation() {
        assertEquals(Measurement("1,500", "ft"), imperial.elevation(457.2))
        assertEquals("457 m", metric.elevation(457.2).toString())
    }

    @Test
    fun pace() {
        // 1.4 m/s is a typical walking speed: 19:10 per mile, 11:54 per km.
        assertEquals(Measurement("19:10", "/mi"), imperial.pace(1.4))
        assertEquals(Measurement("11:54", "/km"), metric.pace(1.4))
        assertEquals(Measurement("--", "/mi"), imperial.pace(0.0))
    }

    @Test
    fun speed() {
        assertEquals(Measurement("3.1", "mph"), imperial.speed(1.4))
        assertEquals(Measurement("5.0", "km/h"), metric.speed(1.4))
    }

    @Test
    fun durations() {
        assertEquals("< 1 min", imperial.duration(30))
        assertEquals("45 min", imperial.duration(45 * 60L))
        assertEquals("2 h 05 min", imperial.duration(2 * 3600L + 5 * 60))
        assertEquals("1:02:03", imperial.clock(3723))
    }

    @Test
    fun weatherUnits() {
        assertEquals("38°F", imperial.temperature(3.3))
        assertEquals("3°C", metric.temperature(3.3))
        assertEquals(Measurement("9", "mph"), imperial.windSpeed(15.0))
        assertEquals(Measurement("15", "km/h"), metric.windSpeed(15.0))
        assertEquals(Measurement("29.92", "inHg"), imperial.pressure(1013.25))
        assertEquals(Measurement("1,013", "hPa"), metric.pressure(1013.25))
        assertEquals(Measurement("-0.12", "inHg"), imperial.pressureChange(-4.0))
        assertEquals(Measurement("+1.5", "hPa"), metric.pressureChange(1.5))
    }

    @Test
    fun environmentalUnitsKeepSensorPrecision() {
        assertEquals("65.3°F", imperial.temperaturePrecise(18.5))
        assertEquals("18.5°C", metric.temperaturePrecise(18.5))
        assertEquals(Measurement("29.92", "inHg"), imperial.pressurePrecise(1013.25))
        assertEquals(Measurement("1,013.25", "hPa"), metric.pressurePrecise(1013.25))
    }
}
