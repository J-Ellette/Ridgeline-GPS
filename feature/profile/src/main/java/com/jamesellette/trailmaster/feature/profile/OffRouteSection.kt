/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.jamesellette.trailmaster.core.model.OffRouteSettings
import com.jamesellette.trailmaster.core.model.UnitSystem
import kotlin.math.roundToInt
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

const val OFF_ROUTE_ROW_TAG = "profile:off-route"
fun offRouteDistanceTag(m: Int) = "profile:off-route:distance:$m"
fun offRouteDelayTag(s: Int) = "profile:off-route:delay:$s"

/** The Profile row for off-route alerts (Session 20A), with what they're set to. */
@Composable
internal fun OffRouteRow(settings: OffRouteSettings, onClick: () -> Unit) {
    val units = TrailTheme.units
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .clickable(onClick = onClick)
            .testTag(OFF_ROUTE_ROW_TAG)
            .padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_off_route), style = MaterialTheme.typography.bodyLarge)
            Text(
                if (!settings.enabled) stringResource(R.string.settings_off_route_off)
                else stringResource(R.string.settings_off_route_summary, corridor(settings.distanceMeters, units.unitSystem), settings.delaySeconds),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OffRouteDialog(settings: OffRouteSettings, onSave: (OffRouteSettings) -> Unit, onDismiss: () -> Unit) {
    val units = TrailTheme.units
    var s by remember { mutableStateOf(settings) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_off_route)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SwitchLine(stringResource(R.string.settings_off_route_on), s.enabled) { s = s.copy(enabled = it) }
                Text(stringResource(R.string.settings_off_route_distance), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    OffRouteSettings.DISTANCES.forEach { m ->
                        FilterChip(
                            selected = s.distanceMeters == m,
                            onClick = { s = s.copy(distanceMeters = m) },
                            enabled = s.enabled,
                            label = { Text(corridor(m, units.unitSystem)) },
                            modifier = Modifier.testTag(offRouteDistanceTag(m)),
                        )
                    }
                }
                Text(stringResource(R.string.settings_off_route_delay), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    OffRouteSettings.DELAYS.forEach { sec ->
                        FilterChip(
                            selected = s.delaySeconds == sec,
                            onClick = { s = s.copy(delaySeconds = sec) },
                            enabled = s.enabled,
                            label = { Text(if (sec < 60) stringResource(R.string.settings_seconds, sec) else stringResource(R.string.settings_minutes, sec / 60)) },
                            modifier = Modifier.testTag(offRouteDelayTag(sec)),
                        )
                    }
                }
                SwitchLine(stringResource(R.string.settings_off_route_sound), s.sound && s.enabled, enabled = s.enabled) { s = s.copy(sound = it) }
                SwitchLine(stringResource(R.string.settings_off_route_vibrate), s.vibrate && s.enabled, enabled = s.enabled) { s = s.copy(vibrate = it) }
                Text(stringResource(R.string.settings_off_route_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(s); onDismiss() }) { Text(stringResource(R.string.settings_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun SwitchLine(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget.large).toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** The alert distance as set: metres, or feet rounded to 10 (25 m shows as 80 ft, not 82 ft). */
internal fun corridor(meters: Int, units: UnitSystem): String =
    if (units == UnitSystem.METRIC) "$meters m" else "${(meters / 0.3048 / 10).roundToInt() * 10} ft"
