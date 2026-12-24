/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import com.jamesellette.trailmaster.core.data.sensors.SensorCalibrationStore
import com.jamesellette.trailmaster.core.data.sensors.SensorProbe
import com.jamesellette.trailmaster.core.model.DiagnosticSensor
import com.jamesellette.trailmaster.core.model.LevelReference
import com.jamesellette.trailmaster.core.model.SensorCapability
import com.jamesellette.trailmaster.core.model.SensorReading
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SensorDiagnosticsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun main() { Dispatchers.setMain(dispatcher) }
    @After fun reset() { Dispatchers.resetMain() }

    @Test fun ownsAndReleasesOnlyItsListener() = runTest(dispatcher) {
        val probe = FakeProbe()
        val calibration = FakeCalibration()
        val viewModel = SensorDiagnosticsViewModel(probe, calibration, Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC))
        viewModel.start()
        assertEquals(1, probe.starts)
        probe.emit(SensorReading(DiagnosticSensor.PRESSURE, listOf(1013.0), 1_000))
        assertEquals(1013.0, viewModel.readings.value[DiagnosticSensor.PRESSURE]!!.values.single(), 0.0)
        viewModel.start()
        assertEquals(1, probe.starts)
        viewModel.stop()
        assertEquals(1, probe.stops)
        viewModel.stop()
        assertEquals(1, probe.stops)
        assertTrue(calibration.level.value == LevelReference())
    }

    private class FakeProbe : SensorProbe {
        var starts = 0
        var stops = 0
        private var callback: ((SensorReading) -> Unit)? = null
        override fun capabilities() = mapOf(DiagnosticSensor.PRESSURE to SensorCapability(DiagnosticSensor.PRESSURE, true))
        override fun start(onReading: (SensorReading) -> Unit) { starts++; callback = onReading }
        override fun stop() { stops++; callback = null }
        fun emit(reading: SensorReading) { callback?.invoke(reading) }
    }

    private class FakeCalibration : SensorCalibrationStore {
        override val level = MutableStateFlow(LevelReference())
        override fun setLevel(reference: LevelReference) { level.value = reference }
        override fun resetLevel() { level.value = LevelReference() }
    }
}
