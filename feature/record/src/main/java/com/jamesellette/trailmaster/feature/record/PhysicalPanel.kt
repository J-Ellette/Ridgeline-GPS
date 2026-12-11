/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.sensors.StrapState
import com.jamesellette.trailmaster.core.model.Exertion
import com.jamesellette.trailmaster.core.model.HeartRateZones
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.PhysicalStats
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import kotlin.math.roundToInt

const val RECORD_PHYSICAL_TAG = "record:physical"
const val RECORD_HEART_RATE_TAG = "record:heart-rate"

/** What the Physical panel needs besides the recorder's numbers. */
data class PhysicalSetup(
    val strap: StrapState = StrapState.Off,
    val strapPaired: Boolean = false,
    val maxHeartRate: Int? = null,
    val weightSet: Boolean = false,
    /** The watch app's latest reading (Session 24), shown when no strap has one. */
    val watchBpm: Int? = null,
)

/**
 * The Record tab's Physical panel (Session 19B): live heart rate and zone from a strap, average and
 * maximum, calories, steps and cadence from the phone, moving and resting time, and how hard it is.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Physical(stats: LiveStats, physical: PhysicalStats, setup: PhysicalSetup, onStepsAllowed: () -> Unit) {
    val context = LocalContext.current
    val bpm = (setup.strap as? StrapState.Connected)?.bpm ?: setup.watchBpm
    val max = setup.maxHeartRate
    val zone = if (bpm != null && max != null) HeartRateZones.zone(bpm, max) else null
    val exertion = (if (bpm != null && max != null) Exertion.fromHeartRate(bpm, max) else null)
        ?: physical.mets?.takeIf { !stats.autoPaused }?.let(Exertion::fromMets)
    var stepsAllowed by remember { mutableStateOf(canCountSteps(context)) }
    val askSteps = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        stepsAllowed = granted
        if (granted) onStepsAllowed()
    }

    Text(stringResource(R.string.record_physical), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.testTag(RECORD_PHYSICAL_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Column(Modifier.width(96.dp).testTag(RECORD_HEART_RATE_TAG)) {
                Text(stringResource(R.string.record_stat_heart_rate), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(bpm?.let { stringResource(R.string.record_bpm, it) } ?: "--", style = MaterialTheme.typography.titleMedium)
            }
            PhysicalStat(stringResource(R.string.record_stat_zone), zone?.let { if (it == 0) stringResource(R.string.record_zone_below) else stringResource(R.string.record_zone, it) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_avg_hr), physical.averageHeartRate?.let { stringResource(R.string.record_bpm, it) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_max_hr), physical.maxHeartRate?.let { stringResource(R.string.record_bpm, it) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_calories), physical.caloriesKcal?.let { stringResource(R.string.record_kcal, it.roundToInt()) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_steps), physical.steps?.let { "%,d".format(it) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_cadence), physical.cadence?.let { stringResource(R.string.record_spm, it) } ?: "--")
            PhysicalStat(stringResource(R.string.record_stat_resting), clockText((stats.elapsedMillis - stats.movingMillis).coerceAtLeast(0)))
            PhysicalStat(stringResource(R.string.record_stat_exertion), exertion?.let { stringResource(it.label) } ?: "--")
        }
        if (zone != null) ZoneBar(zone)
        // What would fill the blanks, said once, plainly.
        when {
            (setup.strap as? StrapState.Connected)?.skinContact == false ->
                Hint(stringResource(R.string.record_strap_no_contact))
            setup.strap is StrapState.Lost || (setup.strapPaired && setup.strap is StrapState.Connecting) ->
                Hint(stringResource(R.string.record_strap_lost))
            !setup.strapPaired && bpm == null -> Hint(stringResource(R.string.record_hint_strap))
            max == null -> Hint(stringResource(R.string.record_hint_max_hr))
        }
        if (!setup.weightSet) Hint(stringResource(R.string.record_hint_weight))
        if (!stepsAllowed && hasStepCounter(context)) {
            TextButton(onClick = { askSteps.launch(Manifest.permission.ACTIVITY_RECOGNITION) }) { Text(stringResource(R.string.record_count_steps)) }
        }
    }
}

/** Five blocks, the current zone filled. */
@Composable
private fun ZoneBar(zone: Int) {
    val description = if (zone == 0) stringResource(R.string.record_zone_below) else stringResource(R.string.record_zone, zone)
    Row(Modifier.semantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (1..5).forEach { z ->
            Box(
                Modifier
                    .width(40.dp)
                    .height(8.dp)
                    .background(
                        if (z == zone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(4.dp),
                    ),
            )
        }
    }
}

@Composable
private fun PhysicalStat(label: String, value: String) {
    Column(Modifier.width(96.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val Exertion.label: Int
    get() = when (this) {
        Exertion.EASY -> R.string.record_exertion_easy
        Exertion.MODERATE -> R.string.record_exertion_moderate
        Exertion.HARD -> R.string.record_exertion_hard
        Exertion.VERY_HARD -> R.string.record_exertion_very_hard
    }

private fun clockText(millis: Long): String {
    val s = millis / 1000
    return "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
}

private fun hasStepCounter(context: Context) =
    context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

private fun canCountSteps(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
