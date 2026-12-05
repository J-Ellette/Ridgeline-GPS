/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.model.AlertsStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.PressureReading
import com.jamesellette.trailmaster.core.model.PressureTendency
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
internal fun Environment(stats: LiveStats, pressure: PressureReading?, weather: WeatherRepository) {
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
            r?.hourAt(now)?.let { NowRow(it) }
            WeatherAge(r, outcome, now)
            LocalTimeNote(zoneOf(r), now)
            if (r != null || outcome != WeatherRepository.Outcome.NOT_COVERED) {
                AlertsBlock(r?.alertsStatus(now) ?: AlertsStatus.Unavailable(null), now, zoneOf(r))
            }
            SunRow(position, now, zoneOf(r))
        }
        Barometer(pressure)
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
            !hasSensor -> Text(stringResource(R.string.record_barometer_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            pressure == null -> Text(stringResource(R.string.record_barometer_building), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                Text(stringResource(R.string.record_barometer, units.pressure(pressure.seaLevelHpa).toString()), style = MaterialTheme.typography.bodyMedium)
                val change = pressure.change3hHpa
                val tendency = pressure.tendency
                if (change == null || tendency == null) {
                    Text(stringResource(R.string.record_barometer_building), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (tendency == PressureTendency.FALLING_FAST) {
                    Text(
                        stringResource(R.string.record_barometer_warning, units.pressureChange(change).toString()),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        stringResource(R.string.record_barometer_trend, stringResource(tendencyName(tendency)), units.pressureChange(change).toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun tendencyName(t: PressureTendency): Int = when (t) {
    PressureTendency.RISING -> R.string.record_pressure_rising
    PressureTendency.STEADY -> R.string.record_pressure_steady
    PressureTendency.FALLING -> R.string.record_pressure_falling
    PressureTendency.FALLING_FAST -> R.string.record_pressure_falling_fast
}
