/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import com.jamesellette.trailmaster.core.model.OffRouteSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.Measurement
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.account.ProfileHeader

const val PROFILE_SCREEN_TAG = "screen:profile"

@Composable
fun ProfileScreen(
    modifier: Modifier = Modifier,
    onConnectedApps: () -> Unit = {},
    onTripPlan: () -> Unit = {},
    onAccount: () -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ProfileContent(
        state = state,
        onUnitSystem = viewModel::setUnitSystem,
        onThemeMode = viewModel::setThemeMode,
        onHighContrast = viewModel::setHighContrast,
        onCoordinateFormat = viewModel::setCoordinateFormat,
        onNorthReference = viewModel::setNorthReference,
        onBodyWeight = viewModel::setBodyWeight,
        onMaxHeartRate = viewModel::setMaxHeartRate,
        onBirthYear = viewModel::setBirthYear,
        onSex = viewModel::setSex,
        onHeight = viewModel::setHeight,
        onOffRoute = viewModel::setOffRoute,
        onNavigation = viewModel::setNavigation,
        onConnectedApps = onConnectedApps,
        onTripPlan = onTripPlan,
        modifier = modifier,
        header = { ProfileHeader(onOpen = onAccount) },
    )
}

@Composable
internal fun ProfileContent(
    state: ProfileUiState,
    onUnitSystem: (UnitSystem) -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onHighContrast: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onCoordinateFormat: (CoordinateFormat) -> Unit = {},
    onNorthReference: (NorthReference) -> Unit = {},
    onBodyWeight: (Double?) -> Unit = {},
    onMaxHeartRate: (Int?) -> Unit = {},
    onBirthYear: (Int?) -> Unit = {},
    onSex: (com.jamesellette.trailmaster.core.model.Sex?) -> Unit = {},
    onHeight: (Double?) -> Unit = {},
    onOffRoute: (OffRouteSettings) -> Unit = {},
    onNavigation: (com.jamesellette.trailmaster.core.model.NavigationSettings) -> Unit = {},
    onConnectedApps: () -> Unit = {},
    onTripPlan: () -> Unit = {},
    header: @Composable () -> Unit = {},
) {
    var editingOffRoute by rememberSaveable { mutableStateOf(false) }
    var editingWeight by rememberSaveable { mutableStateOf(false) }
    var editingMaxHr by rememberSaveable { mutableStateOf(false) }
    val units = TrailTheme.units
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(PROFILE_SCREEN_TAG)
            .verticalScroll(rememberScrollState())
            .padding(vertical = Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(
            stringResource(R.string.profile_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier
                .padding(horizontal = Spacing.l)
                .semantics { heading() },
        )
        // Session 22B: the account's picture, name and plan, or an invitation to sign in.
        header()
        Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            StatTile(
                label = stringResource(R.string.profile_finished_hikes),
                value = Measurement(state.finishedHikes.toString(), ""),
                modifier = Modifier.weight(1f),
            )
            StatTile(
                label = stringResource(R.string.profile_total_distance),
                value = units.distance(state.totalDistanceMeters),
                modifier = Modifier.weight(1f),
            )
        }

        SectionHeader(stringResource(R.string.settings_units))
        Column(Modifier.selectableGroup()) {
            OptionRow(stringResource(R.string.settings_units_imperial), state.preferences.unitSystem == UnitSystem.IMPERIAL) {
                onUnitSystem(UnitSystem.IMPERIAL)
            }
            OptionRow(stringResource(R.string.settings_units_metric), state.preferences.unitSystem == UnitSystem.METRIC) {
                onUnitSystem(UnitSystem.METRIC)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        // Session 18B: how coordinates are shown and copied, with an example of each.
        SectionHeader(stringResource(R.string.settings_coordinates))
        Column(Modifier.selectableGroup()) {
            CoordinateFormat.entries.forEach { format ->
                OptionRow(
                    stringResource(format.labelRes),
                    state.preferences.coordinateFormat == format,
                    detail = Coordinates.format(COORDINATE_EXAMPLE, format),
                    tag = "$COORDINATE_FORMAT_TAG:${format.name}",
                ) { onCoordinateFormat(format) }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        SectionHeader(stringResource(R.string.settings_north))
        Column(Modifier.selectableGroup()) {
            OptionRow(stringResource(R.string.settings_north_true), state.preferences.northReference == NorthReference.TRUE) {
                onNorthReference(NorthReference.TRUE)
            }
            OptionRow(
                stringResource(R.string.settings_north_magnetic),
                state.preferences.northReference == NorthReference.MAGNETIC,
                detail = stringResource(R.string.settings_north_magnetic_detail),
            ) { onNorthReference(NorthReference.MAGNETIC) }
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        // Session 22B: body stats, kept on the phone (copied to the account only if the hiker turns that on).
        SectionHeader(stringResource(R.string.body_section))
        val imperial = state.preferences.unitSystem == UnitSystem.IMPERIAL
        BodyStatsRows(state.preferences, imperial, onBirthYear, onSex, onHeight)
        // Session 19A: for calorie estimates.
        val weightText = state.preferences.bodyWeightKg?.let { kg ->
            if (imperial) stringResource(R.string.settings_weight_lb, Math.round(kg / KG_PER_LB).toInt()) else stringResource(R.string.settings_weight_kg, Math.round(kg).toInt())
        } ?: stringResource(R.string.settings_weight_none)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget.large)
                .clickable { editingWeight = true }
                .testTag(BODY_WEIGHT_TAG)
                .padding(horizontal = Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_weight), style = MaterialTheme.typography.bodyLarge)
                Text(weightText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Session 19B: for heart-rate zones.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget.large)
                .clickable { editingMaxHr = true }
                .testTag(MAX_HEART_RATE_TAG)
                .padding(horizontal = Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_max_hr), style = MaterialTheme.typography.bodyLarge)
                Text(
                    state.preferences.maxHeartRate?.let { stringResource(R.string.settings_max_hr_value, it) } ?: stringResource(R.string.settings_max_hr_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        // Session 20A: follow mode's alerts.
        OffRouteRow(state.preferences.offRoute, onClick = { editingOffRoute = true })
        NavigationSettingsRows(state.preferences.navigation, onChange = onNavigation)
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        SectionHeader(stringResource(R.string.settings_theme))
        Column(Modifier.selectableGroup()) {
            OptionRow(stringResource(R.string.settings_theme_system), state.preferences.themeMode == ThemeMode.SYSTEM) {
                onThemeMode(ThemeMode.SYSTEM)
            }
            OptionRow(stringResource(R.string.settings_theme_light), state.preferences.themeMode == ThemeMode.LIGHT) {
                onThemeMode(ThemeMode.LIGHT)
            }
            OptionRow(stringResource(R.string.settings_theme_dark), state.preferences.themeMode == ThemeMode.DARK) {
                onThemeMode(ThemeMode.DARK)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget.large)
                .toggleable(value = state.preferences.highContrast, role = Role.Switch, onValueChange = onHighContrast)
                .padding(horizontal = Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_high_contrast), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.settings_high_contrast_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = state.preferences.highContrast, onCheckedChange = null)
        }
        HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        SectionHeader(stringResource(R.string.profile_accounts))
        // Session 22: trip plan, check-in and the live track.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget.large)
                .clickable(onClick = onTripPlan)
                .testTag(TRIP_PLAN_ROW_TAG)
                .padding(horizontal = Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.trip_plan_row_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.trip_plan_row_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget.large)
                .clickable(onClick = onConnectedApps)
                .testTag(CONNECTED_APPS_ROW_TAG)
                .padding(horizontal = Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.connected_apps_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.connected_apps_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (editingWeight) {
        WeightDialog(
            kg = state.preferences.bodyWeightKg,
            imperial = state.preferences.unitSystem == UnitSystem.IMPERIAL,
            onSave = onBodyWeight,
            onDismiss = { editingWeight = false },
        )
    }
    if (editingOffRoute) {
        OffRouteDialog(state.preferences.offRoute, onSave = onOffRoute, onDismiss = { editingOffRoute = false })
    }
    if (editingMaxHr) {
        MaxHeartRateDialog(
            bpm = state.preferences.maxHeartRate,
            age = state.preferences.bodyStats.age(java.time.Year.now().value),
            onSave = onMaxHeartRate,
            onDismiss = { editingMaxHr = false },
        )
    }
}

const val CONNECTED_APPS_ROW_TAG = "profile:connected-apps"
const val TRIP_PLAN_ROW_TAG = "profile:trip-plan"

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(horizontal = Spacing.l)
            .padding(top = Spacing.m)
            .semantics { heading() },
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, detail: String? = null, tag: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

const val COORDINATE_FORMAT_TAG = "profile:coordinates"
const val BODY_WEIGHT_TAG = "profile:weight"
const val MAX_HEART_RATE_TAG = "profile:max-hr"
private const val KG_PER_LB = 0.45359237

/** Body weight in the user's units; blank clears it. */
@Composable
private fun WeightDialog(kg: Double?, imperial: Boolean, onSave: (Double?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(kg?.let { (if (imperial) Math.round(it / KG_PER_LB) else Math.round(it)).toString() }.orEmpty()) }
    val value = text.trim().replace(',', '.').toDoubleOrNull()
    val valid = text.isBlank() || (value != null && value in (if (imperial) 50.0..700.0 else 20.0..320.0))
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_weight)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.settings_weight_why), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(6) },
                    singleLine = true,
                    suffix = { Text(if (imperial) "lb" else "kg") },
                    isError = !valid,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = valid, onClick = {
                onSave(value?.let { if (imperial) it * KG_PER_LB else it })
                onDismiss()
            }) { Text(stringResource(R.string.settings_weight_save)) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_weight_cancel)) } },
    )
}

/** Maximum heart rate, for zones; blank clears it. */
@Composable
private fun MaxHeartRateDialog(bpm: Int?, age: Int?, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(bpm?.toString().orEmpty()) }
    val value = text.trim().toIntOrNull()
    val valid = text.isBlank() || (value != null && value in 100..230)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_max_hr)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.settings_max_hr_why), style = MaterialTheme.typography.bodyMedium)
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    suffix = { Text(stringResource(R.string.settings_max_hr_unit)) },
                    isError = !valid,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                // Session 22B: with a birth year, the rough guide worked out.
                age?.let { 220 - it }?.takeIf { it in 100..230 }?.let { guide ->
                    androidx.compose.material3.TextButton(onClick = { text = guide.toString() }) {
                        Text(stringResource(R.string.settings_max_hr_guide, guide))
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = valid, onClick = {
                onSave(value)
                onDismiss()
            }) { Text(stringResource(R.string.settings_weight_save)) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_weight_cancel)) } },
    )
}

/** Boulder's Chautauqua trailhead, to show what each format looks like. */
private val COORDINATE_EXAMPLE = GeoPoint(39.99862, -105.28156)
