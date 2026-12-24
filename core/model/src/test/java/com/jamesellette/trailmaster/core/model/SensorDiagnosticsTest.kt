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

class SensorDiagnosticsTest {
    private fun capability(kind: DiagnosticSensor = DiagnosticSensor.ACCELEROMETER, present: Boolean = true, permission: Boolean = true, enabled: Boolean = true) =
        SensorCapability(kind, present, permission, enabled)

    @Test fun distinguishesAbsentDeniedDisabledWaitingAndErrors() {
        assertEquals(SensorStatus.ABSENT, SensorDiagnostics.status(capability(present = false, permission = false), null, 0))
        assertEquals(SensorStatus.DENIED, SensorDiagnostics.status(capability(permission = false), null, 0))
        assertEquals(SensorStatus.DISABLED, SensorDiagnostics.status(capability(enabled = false), null, 0))
        assertEquals(SensorStatus.WAITING, SensorDiagnostics.status(capability(), null, 0))
        assertEquals(SensorStatus.ERROR, SensorDiagnostics.status(capability(), SensorReading(DiagnosticSensor.ACCELEROMETER, atMillis = 0, error = true), 0))
    }

    @Test fun replaysFreshLowAndStaleReadings() {
        val cap = capability(DiagnosticSensor.MAGNETOMETER)
        val ready = SensorReading(DiagnosticSensor.MAGNETOMETER, listOf(1.0), 1_000, SensorQuality.HIGH)
        val low = ready.copy(atMillis = 2_000, quality = SensorQuality.LOW)
        assertEquals(SensorStatus.READY, SensorDiagnostics.status(cap, ready, 2_000))
        assertEquals(SensorStatus.LOW_ACCURACY, SensorDiagnostics.status(cap, low, 3_000))
        assertEquals(SensorStatus.STALE, SensorDiagnostics.status(cap, low, 8_000))
        assertEquals(SensorStatus.STALE, SensorDiagnostics.status(cap, ready.copy(atMillis = 20_000), 2_000))
    }

    @Test fun locationUsesExistingAccuracyAndFreshnessThresholds() {
        val cap = capability(DiagnosticSensor.LOCATION)
        val fix = SensorReading(DiagnosticSensor.LOCATION, listOf(40.0, -105.0), 1_000, accuracyMeters = 25f)
        assertEquals(SensorStatus.READY, SensorDiagnostics.status(cap, fix, 2_000))
        assertEquals(SensorStatus.LOW_ACCURACY, SensorDiagnostics.status(cap, fix.copy(accuracyMeters = 26f), 2_000))
        assertEquals(SensorStatus.LOW_ACCURACY, SensorDiagnostics.status(cap, fix.copy(accuracyMeters = null), 2_000))
        assertEquals(SensorStatus.STALE, SensorDiagnostics.status(cap, fix, 32_000))
        assertEquals(SensorQuality.LOW, SensorDiagnostics.locationQuality(26f))
    }

    @Test fun levelReferenceCorrectsBothAxesAndResetRestoresRaw() {
        val raw = SensorDiagnostics.level(listOf(1.0, -2.0, 9.8))!!
        val reference = SensorDiagnostics.reference(raw)!!
        assertTrue(reference.isSet)
        val corrected = SensorDiagnostics.level(listOf(1.0, -2.0, 9.8), reference = reference)!!
        assertEquals(0.0, corrected.x, 1e-9)
        assertEquals(0.0, corrected.y, 1e-9)
        assertTrue(corrected.level)
        val reset = SensorDiagnostics.level(listOf(1.0, -2.0, 9.8), reference = LevelReference())!!
        assertEquals(raw.x, reset.x, 1e-9)
        assertEquals(raw.y, reset.y, 1e-9)
        assertFalse(reset.level)
        assertTrue(SensorDiagnostics.reference(SensorDiagnostics.level(listOf(0.0, 0.0, 9.8)))!!.isSet)
    }

    @Test fun levelRemapsDisplayRotationAndRejectsMissingGravity() {
        val portrait = SensorDiagnostics.level(listOf(2.0, 1.0, 9.8))!!
        val landscape = SensorDiagnostics.level(listOf(2.0, 1.0, 9.8), rotation = 1)!!
        assertEquals(portrait.rawY, landscape.rawX, 1e-9)
        assertEquals(-portrait.rawX, landscape.rawY, 1e-9)
        assertNull(SensorDiagnostics.level(listOf(0.0, 0.0, 0.0)))
        assertNull(SensorDiagnostics.reference(SensorDiagnostics.level(listOf(8.0, 0.0, 1.0))))
    }
}
