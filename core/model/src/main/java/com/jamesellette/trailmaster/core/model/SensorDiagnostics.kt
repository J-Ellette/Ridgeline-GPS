/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

enum class DiagnosticSensor { PRESSURE, ACCELEROMETER, GYROSCOPE, MAGNETOMETER, ROTATION_VECTOR, STEP_COUNTER, LOCATION }

enum class SensorQuality { UNKNOWN, UNRELIABLE, LOW, MEDIUM, HIGH }

enum class SensorStatus { READY, WAITING, STALE, LOW_ACCURACY, ABSENT, DENIED, DISABLED, ERROR }

data class SensorCapability(
    val kind: DiagnosticSensor,
    val present: Boolean,
    val permissionGranted: Boolean = true,
    val enabled: Boolean = true,
    val fallback: Boolean = false,
    val detail: String? = null,
)

data class SensorReading(
    val kind: DiagnosticSensor,
    val values: List<Double> = emptyList(),
    val atMillis: Long,
    val quality: SensorQuality = SensorQuality.UNKNOWN,
    val accuracyMeters: Float? = null,
    val error: Boolean = false,
)

data class LevelReference(val xDegrees: Double = 0.0, val yDegrees: Double = 0.0, val set: Boolean = false) {
    val isSet: Boolean get() = set || xDegrees != 0.0 || yDegrees != 0.0
}

data class LevelReading(val rawX: Double, val rawY: Double, val x: Double, val y: Double) {
    val level: Boolean get() = hypot(x, y) <= 0.5
}

/** Pure sensor status and level arithmetic; Android access stays behind SensorProbe. */
object SensorDiagnostics {
    const val LOCATION_ACCURACY_METERS = 25f
    const val LEVEL_REFERENCE_MAX_DEGREES = 15.0

    fun staleMillis(kind: DiagnosticSensor): Long = when (kind) {
        DiagnosticSensor.LOCATION -> 30_000L
        DiagnosticSensor.STEP_COUNTER -> 120_000L
        DiagnosticSensor.PRESSURE -> 10_000L
        else -> 5_000L
    }

    fun status(capability: SensorCapability, reading: SensorReading?, nowMillis: Long): SensorStatus = when {
        !capability.present -> SensorStatus.ABSENT
        !capability.permissionGranted -> SensorStatus.DENIED
        !capability.enabled -> SensorStatus.DISABLED
        reading?.error == true -> SensorStatus.ERROR
        reading == null || (reading.values.isEmpty() && reading.quality != SensorQuality.LOW && reading.quality != SensorQuality.UNRELIABLE) -> SensorStatus.WAITING
        nowMillis - reading.atMillis > staleMillis(capability.kind) || reading.atMillis - nowMillis > 5_000L -> SensorStatus.STALE
        reading.quality == SensorQuality.UNRELIABLE || reading.quality == SensorQuality.LOW ||
            (capability.kind == DiagnosticSensor.LOCATION && (reading.accuracyMeters == null || reading.accuracyMeters > LOCATION_ACCURACY_METERS)) -> SensorStatus.LOW_ACCURACY
        else -> SensorStatus.READY
    }

    fun locationQuality(accuracy: Float?): SensorQuality = when {
        accuracy == null -> SensorQuality.UNKNOWN
        accuracy > LOCATION_ACCURACY_METERS -> SensorQuality.LOW
        accuracy > 10f -> SensorQuality.MEDIUM
        else -> SensorQuality.HIGH
    }

    /** [rotation] is Android's display rotation (0, 1, 2, 3); axes are remapped to the screen. */
    fun level(values: List<Double>, rotation: Int = 0, reference: LevelReference = LevelReference()): LevelReading? {
        if (values.size < 3 || values.take(3).any { !it.isFinite() }) return null
        val (x, y, z) = values
        if (hypot(hypot(x, y), z) < 1.0) return null
        val (sx, sy) = when (rotation) {
            1 -> y to -x
            2 -> -x to -y
            3 -> -y to x
            else -> x to y
        }
        val rawX = Math.toDegrees(atan2(sx, sqrt(sy * sy + z * z)))
        val rawY = Math.toDegrees(atan2(sy, sqrt(sx * sx + z * z)))
        return LevelReading(rawX, rawY, rawX - reference.xDegrees, rawY - reference.yDegrees)
    }

    fun reference(reading: LevelReading?): LevelReference? =
        reading?.takeIf { abs(it.rawX) <= LEVEL_REFERENCE_MAX_DEGREES && abs(it.rawY) <= LEVEL_REFERENCE_MAX_DEGREES }
            ?.let { LevelReference(it.rawX, it.rawY, true) }
}
