/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.sensors.SensorCalibrationStore
import com.jamesellette.trailmaster.core.data.sensors.SensorProbe
import com.jamesellette.trailmaster.core.model.DiagnosticSensor
import com.jamesellette.trailmaster.core.model.LevelReading
import com.jamesellette.trailmaster.core.model.LevelReference
import com.jamesellette.trailmaster.core.model.SensorCapability
import com.jamesellette.trailmaster.core.model.SensorDiagnostics
import com.jamesellette.trailmaster.core.model.SensorReading
import com.jamesellette.trailmaster.core.model.SensorStatus
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

const val SENSOR_DIAGNOSTICS_TAG = "sensors:screen"
const val SENSOR_LEVEL_TAG = "sensors:level"
fun sensorTag(kind: DiagnosticSensor) = "sensors:${kind.name.lowercase()}"

@HiltViewModel
class SensorDiagnosticsViewModel @Inject constructor(
    private val probe: SensorProbe,
    private val calibration: SensorCalibrationStore,
    private val clock: Clock,
) : ViewModel() {
    private val _capabilities = MutableStateFlow(probe.capabilities())
    val capabilities: StateFlow<Map<DiagnosticSensor, SensorCapability>> = _capabilities.asStateFlow()
    private val _readings = MutableStateFlow<Map<DiagnosticSensor, SensorReading>>(emptyMap())
    val readings: StateFlow<Map<DiagnosticSensor, SensorReading>> = _readings.asStateFlow()
    private val _now = MutableStateFlow(clock.millis())
    val now: StateFlow<Long> = _now.asStateFlow()
    val reference = calibration.level
    private var active = false
    private var ticker: Job? = null

    fun start() {
        if (active) return
        active = true
        _capabilities.value = probe.capabilities()
        probe.start { reading -> _readings.update { it + (reading.kind to reading) } }
        ticker = viewModelScope.launch {
            while (active) {
                _now.value = clock.millis()
                delay(1_000)
            }
        }
    }

    fun refresh() {
        _capabilities.value = probe.capabilities()
        if (active) {
            probe.stop()
            probe.start { reading -> _readings.update { it + (reading.kind to reading) } }
        }
    }

    fun stop() {
        if (!active) return
        active = false
        ticker?.cancel()
        ticker = null
        probe.stop()
    }

    fun calibrateLevel(reading: LevelReading?) {
        SensorDiagnostics.reference(reading)?.let(calibration::setLevel)
    }

    fun resetLevel() = calibration.resetLevel()

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SensorDiagnosticsScreen(onBack: () -> Unit, viewModel: SensorDiagnosticsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val readings by viewModel.readings.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val reference by viewModel.reference.collectAsStateWithLifecycle()
    var compassCheck by rememberSaveable { mutableStateOf(false) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { viewModel.refresh() }
    val stepsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { viewModel.stop() }
    DisposableEffect(Unit) { onDispose { viewModel.stop() } }
    val accelerometer = readings[DiagnosticSensor.ACCELEROMETER]
    val accelCapability = capabilities[DiagnosticSensor.ACCELEROMETER]
    val level = if (accelCapability != null && SensorDiagnostics.status(accelCapability, accelerometer, now) == SensorStatus.READY) {
        accelerometer?.let { SensorDiagnostics.level(it.values, displayRotation(context), reference) }
    } else null

    Scaffold(
        modifier = Modifier.testTag(SENSOR_DIAGNOSTICS_TAG),
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.sensors_title)) }, navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.sensors_back))
                }
            })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text(stringResource(R.string.sensors_intro), style = MaterialTheme.typography.bodyMedium)
            DiagnosticSensor.entries.forEach { kind ->
                val capability = capabilities[kind] ?: return@forEach
                val reading = readings[kind]
                val status = SensorDiagnostics.status(capability, reading, now)
                SensorRow(kind, capability, reading, status, now, onPermission = {
                    when (kind) {
                        DiagnosticSensor.LOCATION -> locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        DiagnosticSensor.STEP_COUNTER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) stepsPermission.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                        else -> Unit
                    }
                }, onLocationSettings = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }, onRetry = viewModel::refresh)
            }
            LevelCard(level, reference, onCalibrate = { viewModel.calibrateLevel(level) }, onReset = viewModel::resetLevel)
            CompassCheck(
                expanded = compassCheck,
                onToggle = { compassCheck = !compassCheck },
                magnetometer = capabilities[DiagnosticSensor.MAGNETOMETER]?.let { SensorDiagnostics.status(it, readings[DiagnosticSensor.MAGNETOMETER], now) },
                rotation = capabilities[DiagnosticSensor.ROTATION_VECTOR]?.let { SensorDiagnostics.status(it, readings[DiagnosticSensor.ROTATION_VECTOR], now) },
            )
        }
    }
}

@Composable
private fun SensorRow(kind: DiagnosticSensor, capability: SensorCapability, reading: SensorReading?, status: SensorStatus, now: Long, onPermission: () -> Unit, onLocationSettings: () -> Unit, onRetry: () -> Unit) {
    val statusColor = when (status) {
        SensorStatus.READY -> MaterialTheme.colorScheme.primary
        SensorStatus.LOW_ACCURACY, SensorStatus.STALE -> MaterialTheme.colorScheme.tertiary
        SensorStatus.ABSENT, SensorStatus.DENIED, SensorStatus.DISABLED, SensorStatus.ERROR -> MaterialTheme.colorScheme.error
        SensorStatus.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(Modifier.fillMaxWidth().testTag(sensorTag(kind)), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(sensorName(kind)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(statusName(status)), color = statusColor, style = MaterialTheme.typography.bodyMedium)
            capability.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (capability.fallback) Text(stringResource(R.string.sensors_rotation_fallback), style = MaterialTheme.typography.bodySmall)
            if (reading?.quality == com.jamesellette.trailmaster.core.model.SensorQuality.UNKNOWN && kind in setOf(DiagnosticSensor.ACCELEROMETER, DiagnosticSensor.GYROSCOPE, DiagnosticSensor.MAGNETOMETER, DiagnosticSensor.ROTATION_VECTOR)) {
                Text(stringResource(R.string.sensors_accuracy_unknown), style = MaterialTheme.typography.bodySmall)
            }
            reading?.takeIf { it.values.isNotEmpty() }?.let {
                Text(sensorValue(kind, it), style = MaterialTheme.typography.bodyMedium)
                val age = ((now - it.atMillis) / 1_000).coerceAtLeast(0)
                Text(stringResource(R.string.sensors_age, age), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (kind == DiagnosticSensor.STEP_COUNTER && status == SensorStatus.STALE) Text(stringResource(R.string.sensors_steps_stationary), style = MaterialTheme.typography.bodySmall)
            if (status == SensorStatus.DENIED) TextButton(onClick = onPermission) { Text(stringResource(if (kind == DiagnosticSensor.LOCATION) R.string.sensors_allow_location else R.string.sensors_allow_steps)) }
            if (kind == DiagnosticSensor.LOCATION && status == SensorStatus.DISABLED) TextButton(onClick = onLocationSettings) { Text(stringResource(R.string.sensors_location_settings)) }
            if (status == SensorStatus.ERROR) TextButton(onClick = onRetry) { Text(stringResource(R.string.sensors_retry)) }
        }
    }
}

@Composable
private fun LevelCard(reading: LevelReading?, reference: LevelReference, onCalibrate: () -> Unit, onReset: () -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(SENSOR_LEVEL_TAG), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.sensors_level_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.sensors_level_hint), style = MaterialTheme.typography.bodySmall)
            if (reading == null) {
                Text(stringResource(R.string.sensors_level_unavailable), style = MaterialTheme.typography.bodyMedium)
            } else {
                LevelBubble(reading)
                Text(stringResource(R.string.sensors_level_values, reading.x, reading.y), style = MaterialTheme.typography.bodyMedium)
                if (reference.isSet) Text(stringResource(R.string.sensors_level_reference, reference.xDegrees, reference.yDegrees), style = MaterialTheme.typography.bodySmall)
                if (reading.level) Text(stringResource(R.string.sensors_level_ok), color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedButton(onClick = onCalibrate, enabled = SensorDiagnostics.reference(reading) != null) { Text(stringResource(R.string.sensors_level_set)) }
                TextButton(onClick = onReset, enabled = reference.isSet) { Text(stringResource(R.string.sensors_level_reset)) }
            }
            Text(stringResource(R.string.sensors_level_separate), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LevelBubble(reading: LevelReading) {
    val ring = MaterialTheme.colorScheme.onSurfaceVariant
    val bubble = if (reading.level) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.42f
        drawCircle(ring, radius, c, style = Stroke(3f))
        drawLine(ring, Offset(c.x - radius, c.y), Offset(c.x + radius, c.y), 2f)
        drawLine(ring, Offset(c.x, c.y - radius), Offset(c.x, c.y + radius), 2f)
        val x = (reading.x / 15.0).coerceIn(-1.0, 1.0).toFloat() * radius * 0.8f
        val y = (reading.y / 15.0).coerceIn(-1.0, 1.0).toFloat() * radius * 0.8f
        drawCircle(bubble, radius * 0.13f, Offset(c.x + x, c.y + y))
    }
}

@Composable
private fun CompassCheck(expanded: Boolean, onToggle: () -> Unit, magnetometer: SensorStatus?, rotation: SensorStatus?) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.sensors_compass_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.sensors_compass_intro), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onToggle) { Text(stringResource(if (expanded) R.string.sensors_compass_hide else R.string.sensors_compass_start)) }
            if (expanded) {
                listOf(R.string.sensors_compass_step1, R.string.sensors_compass_step2, R.string.sensors_compass_step3).forEach {
                    Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.sensors_compass_quality, stringResource(statusName(magnetometer ?: SensorStatus.ABSENT)), stringResource(statusName(rotation ?: SensorStatus.ABSENT))), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun sensorName(kind: DiagnosticSensor): Int = when (kind) {
    DiagnosticSensor.PRESSURE -> R.string.sensors_pressure
    DiagnosticSensor.ACCELEROMETER -> R.string.sensors_accelerometer
    DiagnosticSensor.GYROSCOPE -> R.string.sensors_gyroscope
    DiagnosticSensor.MAGNETOMETER -> R.string.sensors_magnetometer
    DiagnosticSensor.ROTATION_VECTOR -> R.string.sensors_rotation
    DiagnosticSensor.STEP_COUNTER -> R.string.sensors_steps
    DiagnosticSensor.LOCATION -> R.string.sensors_location
}

private fun statusName(status: SensorStatus): Int = when (status) {
    SensorStatus.READY -> R.string.sensors_ready
    SensorStatus.WAITING -> R.string.sensors_waiting
    SensorStatus.STALE -> R.string.sensors_stale
    SensorStatus.LOW_ACCURACY -> R.string.sensors_low_accuracy
    SensorStatus.ABSENT -> R.string.sensors_absent
    SensorStatus.DENIED -> R.string.sensors_denied
    SensorStatus.DISABLED -> R.string.sensors_disabled
    SensorStatus.ERROR -> R.string.sensors_error
}

@Composable
private fun sensorValue(kind: DiagnosticSensor, reading: SensorReading): String = when (kind) {
    DiagnosticSensor.PRESSURE -> reading.values.firstOrNull()?.let { TrailTheme.units.pressure(it).toString() } ?: "--"
    DiagnosticSensor.STEP_COUNTER -> reading.values.firstOrNull()?.let { stringResource(R.string.sensors_steps_value, it.toLong()) } ?: "--"
    DiagnosticSensor.LOCATION -> if (reading.values.size >= 2) stringResource(R.string.sensors_location_value, reading.values[0], reading.values[1], reading.accuracyMeters?.let { String.format(Locale.getDefault(), "%.0f", it) } ?: "?") else "--"
    else -> {
        val unit = when (kind) {
            DiagnosticSensor.ACCELEROMETER -> "m/s²"
            DiagnosticSensor.GYROSCOPE -> "rad/s"
            DiagnosticSensor.MAGNETOMETER -> "µT"
            else -> ""
        }
        val values = reading.values.joinToString(" · ") { String.format(Locale.getDefault(), "%.2f", it) }
        if (unit.isBlank()) values else "$values ($unit)"
    }
}
