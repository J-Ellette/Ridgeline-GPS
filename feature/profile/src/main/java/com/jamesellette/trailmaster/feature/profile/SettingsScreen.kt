/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import com.jamesellette.trailmaster.core.ui.SectionHeader
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.HikeStat
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.ShareLinks
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget

const val SETTINGS_SCREEN_TAG = "screen:settings"
fun settingsGroupTag(group: SettingsGroup) = "settings:${group.name.lowercase()}"
fun peekChipTag(stat: HikeStat) = "settings:peek:${stat.name}"
const val SHOW_PANELS_TAG = "settings:show-panels"
const val FEEDBACK_TAG = "settings:feedback"
const val MESSAGES_TAG = "settings:messages"
const val WATCH_MAP_PICTURE_TAG = "settings:watch-map-picture"

/** Settings, in groups (Session 23C4); each group is its own page. */
enum class SettingsGroup(val title: Int, val summary: Int, val icon: Int) {
    CUSTOMIZE(R.string.settings_customize, R.string.settings_customize_summary, R.drawable.ic_tune),
    BODY(R.string.body_section, R.string.settings_body_summary, R.drawable.ic_heart),
    NAVIGATION(R.string.settings_navigation, R.string.settings_navigation_summary, R.drawable.ic_navigation),
    GUARDIAN(R.string.settings_guardian, R.string.settings_guardian_summary, R.drawable.ic_shield),
    MAPS(R.string.settings_maps, R.string.settings_maps_summary, R.drawable.ic_map),
    BACKUP(R.string.settings_backup, R.string.settings_backup_summary, R.drawable.ic_backup),
    ACCOUNT(R.string.settings_account, R.string.settings_account_summary, R.drawable.ic_account),
    PRIVACY(R.string.settings_privacy, R.string.settings_privacy_summary, R.drawable.ic_lock),
    HELP(R.string.settings_help, R.string.settings_help_summary, R.drawable.ic_help),
    ABOUT(R.string.settings_about, R.string.settings_about_summary, R.drawable.ic_info),
    ;

    companion object {
        fun of(name: String?): SettingsGroup? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Settings (Session 23C4): with no [group], the list of groups; with one, that group's settings. Every
 * setting lives here and nowhere else; the Profile tab is the hiker's own page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    group: SettingsGroup?,
    onBack: () -> Unit,
    onOpenGroup: (SettingsGroup) -> Unit,
    modifier: Modifier = Modifier,
    onAccount: () -> Unit = {},
    onConnectedApps: () -> Unit = {},
    onTripPlan: () -> Unit = {},
    onGroupHike: () -> Unit = {},
    onDownloads: () -> Unit = {},
    onSwitchingGuide: () -> Unit = {},
    onFirstAid: () -> Unit = {},
    onSurvivalGuide: () -> Unit = {},
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showNotices by rememberSaveable { mutableStateOf(false) }
    if (showNotices) ThirdPartyNoticesSheet(onDismiss = { showNotices = false })
    Scaffold(
        modifier = modifier.testTag(SETTINGS_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(group?.title ?: R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.settings_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            when (group) {
                null -> SettingsGroup.entries.forEach { g ->
                    LinkRow(g.icon, stringResource(g.title), stringResource(g.summary), onClick = { onOpenGroup(g) }, tag = settingsGroupTag(g))
                }
                SettingsGroup.CUSTOMIZE -> CustomizeSettings(state, viewModel)
                SettingsGroup.BODY -> BodySettings(state, viewModel)
                SettingsGroup.NAVIGATION -> NavigationSettings(state, viewModel)
                SettingsGroup.GUARDIAN -> com.jamesellette.trailmaster.feature.guardian.GuardianSettingsPage { point ->
                    com.jamesellette.trailmaster.feature.map.FireRulesAt(point)
                }
                SettingsGroup.MAPS -> {
                    LinkRow(R.drawable.ic_map, stringResource(R.string.settings_downloads), stringResource(R.string.settings_downloads_summary), onDownloads)
                    HorizontalDivider(Modifier.padding(horizontal = Spacing.l))
                    Note(stringResource(R.string.settings_panels_note))
                    OutlinedButton(onClick = viewModel::showAllPanels, modifier = Modifier.padding(horizontal = Spacing.l).testTag(SHOW_PANELS_TAG)) {
                        Text(stringResource(R.string.settings_panels_show))
                    }
                    HorizontalDivider(Modifier.padding(horizontal = Spacing.l))
                    // Session 24F: the Outdoors map on the watch.
                    SwitchRow(
                        stringResource(R.string.settings_watch_map),
                        stringResource(R.string.settings_watch_map_summary),
                        state.preferences.watchMapPicture,
                        WATCH_MAP_PICTURE_TAG,
                        viewModel::setWatchMapPicture,
                    )
                }
                SettingsGroup.BACKUP -> BackupSettings(onAccount = onAccount)
                SettingsGroup.ACCOUNT -> {
                    LinkRow(R.drawable.ic_account, stringResource(R.string.settings_account_row), stringResource(R.string.settings_account_row_summary), onAccount)
                    LinkRow(R.drawable.ic_link, stringResource(R.string.connected_apps_title), stringResource(R.string.connected_apps_summary), onConnectedApps, tag = CONNECTED_APPS_ROW_TAG)
                    LinkRow(R.drawable.ic_trip, stringResource(R.string.trip_plan_row_title), stringResource(R.string.trip_plan_row_summary), onTripPlan)
                    LinkRow(R.drawable.ic_group, stringResource(R.string.group_row_title), stringResource(R.string.group_row_summary), onGroupHike)
                    // Session W5B: messages between members, in the browser.
                    val uriHandler = LocalUriHandler.current
                    LinkRow(
                        R.drawable.ic_link,
                        stringResource(R.string.settings_messages),
                        stringResource(R.string.settings_messages_summary),
                        onClick = { runCatching { uriHandler.openUri(ShareLinks.MESSAGES) } },
                        tag = MESSAGES_TAG,
                    )
                }
                SettingsGroup.PRIVACY -> {
                    Note(stringResource(R.string.settings_privacy_phone))
                    Note(stringResource(R.string.settings_privacy_shared))
                    Note(stringResource(R.string.settings_privacy_services))
                    Note(stringResource(R.string.settings_privacy_delete))
                }
                SettingsGroup.HELP -> {
                    LinkRow(R.drawable.ic_help, stringResource(R.string.settings_switching), stringResource(R.string.settings_switching_summary), onSwitchingGuide)
                    LinkRow(R.drawable.ic_heart, stringResource(R.string.settings_first_aid), stringResource(R.string.settings_first_aid_summary), onFirstAid)
                    LinkRow(R.drawable.ic_book, stringResource(R.string.settings_survival), stringResource(R.string.settings_survival_summary), onSurvivalGuide)
                    // Session W5A: the community board, in the browser.
                    val uriHandler = LocalUriHandler.current
                    val version = appVersion()
                    LinkRow(
                        R.drawable.ic_link,
                        stringResource(R.string.settings_feedback),
                        stringResource(R.string.settings_feedback_summary),
                        onClick = { runCatching { uriHandler.openUri(ShareLinks.feedback(version)) } },
                        tag = FEEDBACK_TAG,
                    )
                }
                SettingsGroup.ABOUT -> {
                    Note(stringResource(R.string.settings_version, appVersion()))
                    Note(stringResource(R.string.settings_map_credits))
                    LinkRow(R.drawable.ic_info, stringResource(R.string.notices_title), stringResource(R.string.notices_summary), onClick = { showNotices = true }, tag = THIRD_PARTY_NOTICES_ROW_TAG)
                    Note(stringResource(R.string.settings_copyright))
                }
            }
        }
    }
}

@Composable
private fun appVersion(): String {
    val context = LocalContext.current
    return remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.l),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomizeSettings(state: ProfileUiState, viewModel: ProfileViewModel) {
    SectionHeader(stringResource(R.string.settings_units))
    Column(Modifier.selectableGroup()) {
        OptionRow(stringResource(R.string.settings_units_imperial), state.preferences.unitSystem == UnitSystem.IMPERIAL) { viewModel.setUnitSystem(UnitSystem.IMPERIAL) }
        OptionRow(stringResource(R.string.settings_units_metric), state.preferences.unitSystem == UnitSystem.METRIC) { viewModel.setUnitSystem(UnitSystem.METRIC) }
    }
    HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

    SectionHeader(stringResource(R.string.settings_theme))
    Column(Modifier.selectableGroup()) {
        OptionRow(stringResource(R.string.settings_theme_system), state.preferences.themeMode == ThemeMode.SYSTEM) { viewModel.setThemeMode(ThemeMode.SYSTEM) }
        OptionRow(stringResource(R.string.settings_theme_light), state.preferences.themeMode == ThemeMode.LIGHT) { viewModel.setThemeMode(ThemeMode.LIGHT) }
        OptionRow(stringResource(R.string.settings_theme_dark), state.preferences.themeMode == ThemeMode.DARK) { viewModel.setThemeMode(ThemeMode.DARK) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .toggleable(value = state.preferences.highContrast, role = Role.Switch, onValueChange = viewModel::setHighContrast)
            .padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_high_contrast), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.settings_high_contrast_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = state.preferences.highContrast, onCheckedChange = null)
    }
    HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

    // Session 23C2's Peek stats, also chosen from the hiking screen.
    SectionHeader(stringResource(R.string.settings_peek))
    Note(stringResource(R.string.settings_peek_note))
    val picked = state.preferences.peekStats
    FlowRow(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        HikeStat.entries.forEach { stat ->
            val at = picked.indexOf(stat)
            val name = stringResource(peekLabel(stat))
            FilterChip(
                selected = at >= 0,
                onClick = { viewModel.togglePeekStat(stat) },
                enabled = at >= 0 || picked.size < HikeStat.MAX_PEEK,
                label = { Text(if (at >= 0) "${at + 1}. $name" else name) },
                modifier = Modifier.testTag(peekChipTag(stat)),
            )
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
            ) { viewModel.setCoordinateFormat(format) }
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

    SectionHeader(stringResource(R.string.settings_north))
    Column(Modifier.selectableGroup()) {
        OptionRow(stringResource(R.string.settings_north_true), state.preferences.northReference == NorthReference.TRUE) { viewModel.setNorthReference(NorthReference.TRUE) }
        OptionRow(
            stringResource(R.string.settings_north_magnetic),
            state.preferences.northReference == NorthReference.MAGNETIC,
            detail = stringResource(R.string.settings_north_magnetic_detail),
        ) { viewModel.setNorthReference(NorthReference.MAGNETIC) }
    }
}

private fun peekLabel(stat: HikeStat): Int = when (stat) {
    HikeStat.ELAPSED -> R.string.peek_elapsed
    HikeStat.MOVING -> R.string.peek_moving
    HikeStat.DISTANCE -> R.string.peek_distance
    HikeStat.PACE -> R.string.peek_pace
    HikeStat.CLIMB -> R.string.peek_climb
    HikeStat.DESCENT -> R.string.peek_descent
    HikeStat.ALTITUDE -> R.string.peek_altitude
    HikeStat.GRADE -> R.string.peek_grade
}

/** Body stats (Session 22B), weight (19A) and max heart rate (19B): kept on the phone. */
@Composable
private fun BodySettings(state: ProfileUiState, viewModel: ProfileViewModel) {
    var editingWeight by rememberSaveable { mutableStateOf(false) }
    var editingMaxHr by rememberSaveable { mutableStateOf(false) }
    val imperial = state.preferences.unitSystem == UnitSystem.IMPERIAL
    BodyStatsRows(state.preferences, imperial, viewModel::setBirthYear, viewModel::setSex, viewModel::setHeight)
    val weightText = state.preferences.bodyWeightKg?.let { kg ->
        if (imperial) stringResource(R.string.settings_weight_lb, Math.round(kg / KG_PER_LB).toInt()) else stringResource(R.string.settings_weight_kg, Math.round(kg).toInt())
    } ?: stringResource(R.string.settings_weight_none)
    ValueRow(stringResource(R.string.settings_weight), weightText, BODY_WEIGHT_TAG) { editingWeight = true }
    ValueRow(
        stringResource(R.string.settings_max_hr),
        state.preferences.maxHeartRate?.let { stringResource(R.string.settings_max_hr_value, it) } ?: stringResource(R.string.settings_max_hr_none),
        MAX_HEART_RATE_TAG,
    ) { editingMaxHr = true }
    if (editingWeight) {
        WeightDialog(kg = state.preferences.bodyWeightKg, imperial = imperial, onSave = viewModel::setBodyWeight, onDismiss = { editingWeight = false })
    }
    if (editingMaxHr) {
        MaxHeartRateDialog(
            bpm = state.preferences.maxHeartRate,
            age = state.preferences.bodyStats.age(java.time.Year.now().value),
            onSave = viewModel::setMaxHeartRate,
            onDismiss = { editingMaxHr = false },
        )
    }
}

/** Follow mode's alerts (Session 20A), junction and spoken cues (20B). */
@Composable
private fun NavigationSettings(state: ProfileUiState, viewModel: ProfileViewModel) {
    var editingOffRoute by rememberSaveable { mutableStateOf(false) }
    OffRouteRow(state.preferences.offRoute, onClick = { editingOffRoute = true })
    NavigationSettingsRows(state.preferences.navigation, onChange = viewModel::setNavigation)
    // Session 23F: hazards on Wishlist trails and ahead on the followed line.
    HazardNoticeSettings()
    if (editingOffRoute) {
        OffRouteDialog(state.preferences.offRoute, onSave = viewModel::setOffRoute, onDismiss = { editingOffRoute = false })
    }
}

@Composable
private fun SwitchRow(title: String, summary: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .testTag(tag)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun ValueRow(title: String, value: String, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.large)
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
