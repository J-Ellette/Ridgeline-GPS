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
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.HikeTotals
import kotlin.math.roundToInt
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
const val SETTINGS_BUTTON_TAG = "profile:settings"
const val PROFILE_THIS_YEAR_TAG = "profile:this-year"
const val PROFILE_ALL_TIME_TAG = "profile:all-time"

/**
 * The Profile tab (Session 23C4): the hiker, not the settings. The account, what this year's and all
 * hikes add up to, and shortcuts to their hikes and journeys; every setting is behind the gear icon.
 */
@Composable
fun ProfileScreen(
    modifier: Modifier = Modifier,
    onSettings: () -> Unit = {},
    onAccount: () -> Unit = {},
    onYourHikes: () -> Unit = {},
    /** Session 23D: the Plan tab's saved trails and collections. */
    onSavedTrails: () -> Unit = {},
    onCollections: () -> Unit = {},
    onHistoric: () -> Unit = {},
    onTripPlan: () -> Unit = {},
    onGroupHike: () -> Unit = {},
    /** Session 23G: every hike as a heatmap, and trails not hiked yet. */
    onYourMap: () -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(PROFILE_SCREEN_TAG)
            .verticalScroll(rememberScrollState())
            .padding(vertical = Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Row(Modifier.padding(start = Spacing.l, end = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.profile_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onSettings, modifier = Modifier.testTag(SETTINGS_BUTTON_TAG)) {
                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title))
            }
        }
        // Session 22B: the account's picture, name and plan, or an invitation to sign in.
        ProfileHeader(onOpen = onAccount)
        TotalsCard(stringResource(R.string.profile_this_year, state.year), state.thisYear, Modifier.testTag(PROFILE_THIS_YEAR_TAG))
        TotalsCard(stringResource(R.string.profile_all_time), state.allTime, Modifier.testTag(PROFILE_ALL_TIME_TAG))
        SectionHeader(stringResource(R.string.profile_shortcuts))
        Column {
            LinkRow(R.drawable.ic_hiking, stringResource(R.string.profile_your_hikes), stringResource(R.string.profile_your_hikes_summary), onYourHikes)
            LinkRow(R.drawable.ic_heart, stringResource(R.string.profile_saved_trails), stringResource(R.string.profile_saved_trails_summary), onSavedTrails)
            LinkRow(R.drawable.ic_map, stringResource(R.string.profile_collections), stringResource(R.string.profile_collections_summary), onCollections)
        LinkRow(R.drawable.ic_navigation, stringResource(R.string.profile_your_map), stringResource(R.string.profile_your_map_summary), onYourMap, tag = YOUR_MAP_ROW_TAG)
            LinkRow(R.drawable.ic_book, stringResource(R.string.profile_historic), stringResource(R.string.profile_historic_summary), onHistoric)
            LinkRow(R.drawable.ic_trip, stringResource(R.string.trip_plan_row_title), stringResource(R.string.trip_plan_row_summary), onTripPlan, tag = TRIP_PLAN_ROW_TAG)
            com.jamesellette.trailmaster.core.ui.SosContacts()
            LinkRow(R.drawable.ic_group, stringResource(R.string.group_row_title), stringResource(R.string.group_row_summary), onGroupHike, tag = GROUP_HIKE_ROW_TAG)
        }
    }
}

/** A year's (or all) hikes: how many, how far, how much climb and how long on the move. */
@Composable
private fun TotalsCard(title: String, totals: HikeTotals, modifier: Modifier = Modifier) {
    val units = TrailTheme.units
    Card(
        modifier.padding(horizontal = Spacing.l).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                StatTile(stringResource(R.string.profile_hikes), Measurement(totals.hikes.toString(), ""), Modifier.weight(1f))
                StatTile(stringResource(R.string.profile_distance), units.distance(totals.distanceMeters), Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                StatTile(stringResource(R.string.profile_climb), units.elevation(totals.climbMeters), Modifier.weight(1f))
                val hours = totals.movingMillis / 3_600_000.0
                StatTile(
                    stringResource(R.string.profile_hours),
                    Measurement(if (hours < 10) "%.1f".format(hours) else hours.roundToInt().toString(), stringResource(R.string.profile_hours_unit)),
                    Modifier.weight(1f),
                )
            }
        }
    }
}

/** A row that opens something: an icon, a title and a line about it (Session 23C4's look for lists). */
@Composable
internal fun LinkRow(icon: Int, title: String, summary: String?, onClick: () -> Unit, tag: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .clickable(onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

const val CONNECTED_APPS_ROW_TAG = "profile:connected-apps"
const val TRIP_PLAN_ROW_TAG = "profile:trip-plan"
const val GROUP_HIKE_ROW_TAG = "profile:group-hike"

@Composable
internal fun SectionHeader(text: String) {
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
internal fun OptionRow(label: String, selected: Boolean, detail: String? = null, tag: String? = null, onClick: () -> Unit) {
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
internal const val KG_PER_LB = 0.45359237

/** Body weight in the user's units; blank clears it. */
@Composable
internal fun WeightDialog(kg: Double?, imperial: Boolean, onSave: (Double?) -> Unit, onDismiss: () -> Unit) {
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
internal fun MaxHeartRateDialog(bpm: Int?, age: Int?, onSave: (Int?) -> Unit, onDismiss: () -> Unit) {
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
internal val COORDINATE_EXAMPLE = GeoPoint(39.99862, -105.28156)

const val YOUR_MAP_ROW_TAG = "profile:your-map"
