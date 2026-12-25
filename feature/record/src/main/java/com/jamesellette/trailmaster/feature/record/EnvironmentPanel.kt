/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensorState
import com.jamesellette.trailmaster.core.model.AlertsStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.PressureReading
import com.jamesellette.trailmaster.core.model.PressureOutlook
import com.jamesellette.trailmaster.core.model.PressureReliability
import com.jamesellette.trailmaster.core.model.PressureTendency
import com.jamesellette.trailmaster.core.model.PressureTrend
import com.jamesellette.trailmaster.core.model.WeatherReport
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.AlertsBlock
import com.jamesellette.trailmaster.feature.map.LocalTimeNote
import com.jamesellette.trailmaster.feature.map.NowRow
import com.jamesellette.trailmaster.feature.map.SunRow
import com.jamesellette.trailmaster.feature.map.UvRow
import com.jamesellette.trailmaster.feature.map.WeatherAge
import com.jamesellette.trailmaster.feature.map.rememberNow
import com.jamesellette.trailmaster.feature.map.uvFor
import com.jamesellette.trailmaster.feature.map.zoneOf
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

const val RECORD_ENVIRONMENT_TAG = "record:environment"
const val RECORD_BAROMETER_TAG = "record:barometer"

/**
 * The Record tab's Environment panel (Session 21A): the weather and alerts where the hiker is (updated
 * every half hour while there's signal, else the saved copy with its age), sunset and the daylight left,
 * the barometer's 3-hour trend with a warning when it falls fast, and the UV index.
 */
@Composable
internal fun Environment(stats: LiveStats, pressure: PressureReading?, weather: WeatherRepository, environmental: EnvironmentalSensorState) {
    val position = stats.position
    // About 5 km squares, so walking doesn't refetch every step.
    val place = position?.let { GeoPoint((it.latitude * 20).roundToInt() / 20.0, (it.longitude * 20).roundToInt() / 20.0) }
    // Where the hiker was on entering the square: what's fetched and shown, so the two agree.
    val anchor = remember(place) { position }
    val report by produceState<WeatherReport?>(null, anchor) {
        value = null
        if (anchor != null) weather.observe(anchor).collect { value = it }
    }
    var outcome by remember(place) { mutableStateOf<WeatherRepository.Outcome?>(null) }
    LaunchedEffect(anchor) {
        val here = anchor ?: return@LaunchedEffect
        while (true) {
            runCatching { weather.refreshIfOlder(listOf(here)) }.getOrNull()?.let { outcome = it }
            delay(WeatherRepository.REFRESH_AGE.toMillis())
        }
    }
    val now = rememberNow()
    Column(Modifier.testTag(RECORD_ENVIRONMENT_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.record_environment), style = MaterialTheme.typography.titleSmall)
        if (position == null) {
            Text(stringResource(R.string.record_environment_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val r = report
            Text(stringResource(R.string.record_environment_official), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            r?.hourAt(now)?.let { NowRow(it) }
            WeatherAge(r, outcome, now)
            LocalTimeNote(zoneOf(r), now)
            if (r != null || outcome != WeatherRepository.Outcome.NOT_COVERED) {
                AlertsBlock(r?.alertsStatus(now) ?: AlertsStatus.Unavailable(null), now, zoneOf(r))
            }
            SunRow(position, now, zoneOf(r))
        }
        Barometer(pressure)
        EnvironmentalLive(environmental)
        if (position != null) UvRow(uvFor(report, position, LocalDate.now(zoneOf(report)), stats.altitudeMeters))
    }
}

/** Sea-level pressure and where it's heading; a plain warning when it falls fast (a front coming). */
@Composable
private fun Barometer(pressure: PressureReading?) {
    val context = LocalContext.current
    val hasSensor = remember { context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null }
    val units = TrailTheme.units
    Column(Modifier.testTag(RECORD_BAROMETER_TAG)) {
        when {
            !hasSensor && pressure == null -> Text(stringResource(R.string.record_barometer_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            pressure == null -> Text(stringResource(R.string.record_barometer_building), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                if (pressure.external) Text(stringResource(R.string.record_barometer_external), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                pressure.seaLevelHpa?.let { Text(stringResource(R.string.record_barometer, units.pressure(it).toString()), style = MaterialTheme.typography.bodyMedium) }
                if (pressure.seaLevelHpa == null) pressure.stationHpa?.let {
                    Text(stringResource(R.string.record_barometer_station, units.pressure(it).toString()), style = MaterialTheme.typography.bodyMedium)
                }

                val outlook = pressure.outlook
                if (outlook != null) {
                    outlook.latestAtMillis?.let { Text(stringResource(R.string.record_barometer_observed, java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))), style = MaterialTheme.typography.bodySmall) }
                    if (outlook.samples.isNotEmpty()) {
                        Text(stringResource(R.string.record_barometer_period, (outlook.observationMillis / 60_000).coerceAtLeast(1), outlook.sampleCount), style = MaterialTheme.typography.bodySmall)
                        PressureGraph(outlook)
                    }
                    if (outlook.status != PressureReliability.READY) {
                        Text(stringResource(reliabilityName(outlook.status)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val change = outlook?.change3hHpa ?: pressure.change3hHpa.takeIf { outlook == null }
                val tendency = outlook?.tendency ?: pressure.tendency.takeIf { outlook == null }
                if (change == null || tendency == null) {
                    if (outlook == null) Text(stringResource(R.string.record_barometer_building), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (tendency == PressureTendency.FALLING_FAST) {
                    Text(stringResource(R.string.record_barometer_warning, units.pressureChange(change).toString()), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(stringResource(if (outlook != null && outlook.observationMillis < 3 * 3_600_000L) R.string.record_barometer_rate else R.string.record_barometer_trend, stringResource(tendencyName(tendency)), units.pressureChange(change).toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(outlookName(tendency)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(R.string.record_barometer_local_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun EnvironmentalLive(state: EnvironmentalSensorState) {
    if (state == EnvironmentalSensorState.Off) return
    val units = TrailTheme.units
    Column(Modifier.testTag("record:environmental"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.record_environmental_title), style = MaterialTheme.typography.titleSmall)
        when (state) {
            is EnvironmentalSensorState.Connected -> {
                val now = maxOf(rememberNow().toEpochMilli(), System.currentTimeMillis())
                val reading = state.reading?.fresh(now)
                if (reading == null || !reading.hasValues) Text(stringResource(R.string.record_environmental_stale), style = MaterialTheme.typography.bodySmall)
                else {
                    reading.temperatureC?.let { Text(stringResource(R.string.record_environmental_temperature, units.temperaturePrecise(it)), style = MaterialTheme.typography.bodyMedium) }
                    reading.humidityPercent?.let { Text(stringResource(R.string.record_environmental_humidity, it), style = MaterialTheme.typography.bodyMedium) }
                    reading.pressureHpa?.let { Text(stringResource(R.string.record_environmental_pressure, units.pressurePrecise(it).toString()), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            is EnvironmentalSensorState.Connecting -> Text(stringResource(R.string.record_environmental_connecting), style = MaterialTheme.typography.bodySmall)
            is EnvironmentalSensorState.Lost -> Text(stringResource(R.string.record_environmental_lost), style = MaterialTheme.typography.bodySmall)
            is EnvironmentalSensorState.Unsupported -> Text(stringResource(R.string.record_environmental_unsupported), style = MaterialTheme.typography.bodySmall)
            EnvironmentalSensorState.Off -> Unit
        }
    }
}

@Composable
private fun PressureGraph(outlook: PressureOutlook) {
    val points = outlook.samples.mapNotNull { it.seaLevelHpa }
    if (points.isEmpty()) return
    val units = TrailTheme.units
    val min = points.min()
    val max = points.max()
    val low = min - 0.5
    val high = max + 0.5
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.onSurfaceVariant
    val description = stringResource(R.string.record_barometer_graph, points.size, units.pressure(min).toString(), units.pressure(max).toString())
    Canvas(Modifier.fillMaxWidth().height(100.dp).semantics { contentDescription = description }) {
        val w = size.width
        val h = size.height
        val end = outlook.latestAtMillis ?: return@Canvas
        val start = end - 3 * 3_600_000L
        fun x(at: Long) = ((at - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f) * w
        fun y(value: Double) = h - ((value - low) / (high - low)).toFloat().coerceIn(0f, 1f) * h
        drawLine(grid, Offset(0f, h / 2), Offset(w, h / 2), 1f)
        var previous: com.jamesellette.trailmaster.core.model.PressureSample? = null
        for (sample in outlook.samples) {
            val value = sample.seaLevelHpa
            if (value == null) { previous = null; continue }
            val at = Offset(x(sample.atMillis), y(value))
            val prev = previous
            val prevSea = prev?.seaLevelHpa
            if (prev != null && prevSea != null && sample.atMillis - prev.atMillis <= PressureTrend.MAX_GAP_MILLIS) {
                drawLine(line, Offset(x(prev.atMillis), y(prevSea)), at, 4f)
            } else {
                drawCircle(line, 3f, at)
            }
            previous = sample
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.record_barometer_graph_start), style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.record_barometer_graph_range, units.pressure(min).toString(), units.pressure(max).toString()), style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.record_barometer_graph_end), style = MaterialTheme.typography.labelSmall)
    }
}

private fun reliabilityName(status: PressureReliability): Int = when (status) {
    PressureReliability.WAITING, PressureReliability.BUILDING -> R.string.record_barometer_building
    PressureReliability.STALE -> R.string.record_barometer_stale
    PressureReliability.GAP -> R.string.record_barometer_gap
    PressureReliability.ALTITUDE_MISSING -> R.string.record_barometer_altitude_missing
    PressureReliability.ALTITUDE_POOR -> R.string.record_barometer_altitude_poor
    PressureReliability.ALTITUDE_STALE -> R.string.record_barometer_altitude_stale
    PressureReliability.ELEVATION_CHANGE -> R.string.record_barometer_elevation_change
    PressureReliability.READY -> R.string.record_barometer_ready
}

private fun outlookName(t: PressureTendency): Int = when (t) {
    PressureTendency.RISING -> R.string.record_pressure_outlook_rising
    PressureTendency.STEADY -> R.string.record_pressure_outlook_steady
    PressureTendency.FALLING -> R.string.record_pressure_outlook_falling
    PressureTendency.FALLING_FAST -> R.string.record_pressure_outlook_falling
}

private fun tendencyName(t: PressureTendency): Int = when (t) {
    PressureTendency.RISING -> R.string.record_pressure_rising
    PressureTendency.STEADY -> R.string.record_pressure_steady
    PressureTendency.FALLING -> R.string.record_pressure_falling
    PressureTendency.FALLING_FAST -> R.string.record_pressure_falling_fast
}
