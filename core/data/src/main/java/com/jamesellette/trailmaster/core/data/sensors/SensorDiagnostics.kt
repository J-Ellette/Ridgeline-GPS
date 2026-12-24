/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.model.DiagnosticSensor
import com.jamesellette.trailmaster.core.model.LevelReference
import com.jamesellette.trailmaster.core.model.SensorCapability
import com.jamesellette.trailmaster.core.model.SensorDiagnostics
import com.jamesellette.trailmaster.core.model.SensorQuality
import com.jamesellette.trailmaster.core.model.SensorReading
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Foreground diagnostics only: each caller owns and unregisters its own listeners. */
interface SensorProbe {
    fun capabilities(): Map<DiagnosticSensor, SensorCapability>
    fun start(onReading: (SensorReading) -> Unit)
    fun stop()
}

/** Shared tool offsets; deliberately separate from Horizons camera calibration. */
interface SensorCalibrationStore {
    val level: StateFlow<LevelReference>
    fun setLevel(reference: LevelReference)
    fun resetLevel()
}

class AndroidSensorProbe @Inject constructor(@param:ApplicationContext private val context: Context) : SensorProbe {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    private val listeners = mutableMapOf<DiagnosticSensor, SensorEventListener>()
    private val latest = mutableMapOf<DiagnosticSensor, SensorReading>()
    private var locationListener: LocationListener? = null
    private var callback: ((SensorReading) -> Unit)? = null

    override fun capabilities(): Map<DiagnosticSensor, SensorCapability> = DiagnosticSensor.entries.associateWith { kind ->
        if (kind == DiagnosticSensor.LOCATION) {
            val providers = locations?.allProviders.orEmpty()
            val usable = providers.filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
            SensorCapability(kind, usable.isNotEmpty(), locationAllowed(), usable.any { runCatching { locations?.isProviderEnabled(it) == true }.getOrDefault(false) })
        } else {
            val sensor = sensor(kind)
            val fallbackSensor = if (kind == DiagnosticSensor.ROTATION_VECTOR) sensors?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) else null
            val fallback = sensor == null && fallbackSensor != null
            val detail = (sensor ?: fallbackSensor)?.let { "${it.name} · ${it.vendor}" }
            SensorCapability(kind, sensor != null || fallback, kind != DiagnosticSensor.STEP_COUNTER || stepsAllowed(), true, fallback, detail)
        }
    }

    override fun start(onReading: (SensorReading) -> Unit) {
        stop()
        callback = onReading
        for ((kind, capability) in capabilities()) {
            if (!capability.present || !capability.permissionGranted || !capability.enabled) continue
            if (kind == DiagnosticSensor.LOCATION) {
                startLocation()
                continue
            }
            val sensor = sensor(kind) ?: if (kind == DiagnosticSensor.ROTATION_VECTOR) sensors?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) else null
            if (sensor == null) continue
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val reading = SensorReading(kind, event.values.map { it.toDouble() }, now(), quality(event.accuracy), error = false)
                    latest[kind] = reading
                    callback?.invoke(reading)
                }
                override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                    val previous = latest[kind]
                    val reading = (previous ?: SensorReading(kind, atMillis = now())).copy(quality = quality(accuracy), atMillis = now())
                    latest[kind] = reading
                    callback?.invoke(reading)
                }
            }
            listeners[kind] = listener
            if (runCatching { sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) == true }.getOrDefault(false).not()) {
                callback?.invoke(SensorReading(kind, atMillis = now(), error = true))
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        val manager = locations ?: return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let(::location)
        val listener = LocationListener { location(it) }
        locationListener = listener
        var requested = false
        providers.forEach { provider ->
            if (runCatching { manager.requestLocationUpdates(provider, 5_000L, 0f, listener, Looper.getMainLooper()) }.isSuccess) requested = true
        }
        if (!requested) callback?.invoke(SensorReading(DiagnosticSensor.LOCATION, atMillis = now(), error = true))
    }

    private fun location(location: Location) {
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        callback?.invoke(SensorReading(DiagnosticSensor.LOCATION, listOf(location.latitude, location.longitude), location.time, SensorDiagnostics.locationQuality(accuracy), accuracy))
    }

    override fun stop() {
        listeners.values.forEach { sensors?.unregisterListener(it) }
        listeners.clear()
        locationListener?.let { listener -> runCatching { locations?.removeUpdates(listener) } }
        locationListener = null
        callback = null
        latest.clear()
    }

    private fun sensor(kind: DiagnosticSensor): Sensor? = when (kind) {
        DiagnosticSensor.PRESSURE -> sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE)
        DiagnosticSensor.ACCELEROMETER -> sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        DiagnosticSensor.GYROSCOPE -> sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        DiagnosticSensor.MAGNETOMETER -> sensors?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        DiagnosticSensor.ROTATION_VECTOR -> sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        DiagnosticSensor.STEP_COUNTER -> sensors?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        DiagnosticSensor.LOCATION -> null
    }

    private fun locationAllowed(): Boolean = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    private fun stepsAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun quality(accuracy: Int): SensorQuality = when (accuracy) {
        SensorManager.SENSOR_STATUS_UNRELIABLE -> SensorQuality.UNRELIABLE
        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> SensorQuality.LOW
        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> SensorQuality.MEDIUM
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> SensorQuality.HIGH
        else -> SensorQuality.UNKNOWN
    }

    private fun now(): Long = System.currentTimeMillis()
}

@Singleton
class AndroidSensorCalibrationStore @Inject constructor(@ApplicationContext context: Context) : SensorCalibrationStore {
    private val prefs = context.getSharedPreferences("sensor-tool-calibration", Context.MODE_PRIVATE)
    private val _level = MutableStateFlow(LevelReference(prefs.getFloat("level-x", 0f).toDouble(), prefs.getFloat("level-y", 0f).toDouble(), prefs.getBoolean("level-set", false)))
    override val level: StateFlow<LevelReference> = _level.asStateFlow()

    override fun setLevel(reference: LevelReference) {
        prefs.edit().putFloat("level-x", reference.xDegrees.toFloat()).putFloat("level-y", reference.yDegrees.toFloat()).putBoolean("level-set", reference.isSet).apply()
        _level.value = reference
    }

    override fun resetLevel() = setLevel(LevelReference())
}
