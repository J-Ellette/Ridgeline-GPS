/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.guardian

import com.jamesellette.trailmaster.core.ui.SectionHeader
import com.jamesellette.trailmaster.core.model.GeoPoint
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.guardian.GuardianApp
import com.jamesellette.trailmaster.core.guardian.GuardianStatus
import com.jamesellette.trailmaster.core.guardian.localResources
import com.jamesellette.trailmaster.core.guardian.GuardianWatch
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianSettings as Settings_
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val GUARDIAN_SWITCH_TAG = "guardian:switch"
const val GUARDIAN_CHECK_TAG = "guardian:check"
const val GUARDIAN_UPGRADE_TAG = "guardian:upgrade"
fun guardianRadiusTag(miles: Int) = "guardian:radius:$miles"
fun guardianKindTag(kind: GuardianKind) = "guardian:kind:${kind.name}"

@HiltViewModel
class GuardianSettingsViewModel @Inject constructor(
    val watch: GuardianWatch,
    preferences: UserPreferencesRepository,
) : ViewModel() {
    val units: StateFlow<UnitSystem> = preferences.preferences.map { it.unitSystem }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnitSystem.IMPERIAL)

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    fun setOn(on: Boolean) {
        watch.setOn(on)
        if (on) checkNow()
    }

    fun readItem(key: String, version: Long) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { watch.markRead(key, version) }
    }

    fun checkNow() {
        if (_checking.value) return
        _checking.value = true
        viewModelScope.launch {
            try {
                runCatching { watch.check() }
            } finally {
                _checking.value = false
            }
        }
    }
}

/**
 * Settings → Guardian (Session D03): Guardian Lite on or off, the area, which reports, and what's active near
 * you now. Turning it on asks for notifications and location, then for location all the time, with the reason
 * first; without that, Guardian watches the last place the app knew.
 */
@Composable
fun GuardianSettingsPage(
    viewModel: GuardianSettingsViewModel = hiltViewModel(),
    placeContext: @Composable (GeoPoint) -> Unit = {},
) {
    val context = LocalContext.current
    val settings by viewModel.watch.settings.collectAsStateWithLifecycle()
    val status by viewModel.watch.status.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    // Re-read the permissions when coming back from the system's settings.
    var permissionsSeen by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permissionsSeen++ }
    val background = remember(permissionsSeen) { backgroundAllowed(context) }
    val foreground = remember(permissionsSeen) { locationAllowed(context) }
    var explainBackground by rememberSaveable { mutableStateOf(false) }
    var askedAt by remember { mutableStateOf(0L) }

    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionsSeen++
        // Refused at once, with nothing shown: Android won't ask again, so the app's settings page is the way.
        if (!granted && System.currentTimeMillis() - askedAt < QUIET_REFUSAL_MS) openAppSettings(context)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionsSeen++
        if (result.values.any { it } && Build.VERSION.SDK_INT >= 29 && !backgroundAllowed(context)) explainBackground = true
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!locationAllowed(context)) {
            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else if (Build.VERSION.SDK_INT >= 29 && !backgroundAllowed(context)) {
            explainBackground = true
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Card(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.guardian_about), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.guardian_not_official_screen), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = TouchTarget.large).padding(horizontal = Spacing.l).testTag(GUARDIAN_SWITCH_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = Spacing.s)) {
                Text(stringResource(R.string.guardian_lite), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.guardian_lite_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = settings.on, onCheckedChange = { turnOn ->
                viewModel.setOn(turnOn)
                if (!turnOn) return@Switch
                if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed(context)) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else if (!locationAllowed(context)) {
                    askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                } else if (Build.VERSION.SDK_INT >= 29 && !backgroundAllowed(context)) {
                    explainBackground = true
                }
            })
        }
        // Session D03: shown only once the stand-alone Guardian app exists.
        if (GuardianApp.UPGRADE_LINK) {
            TextButton(onClick = { }, modifier = Modifier.padding(horizontal = Spacing.s).testTag(GUARDIAN_UPGRADE_TAG)) {
                Text(stringResource(R.string.guardian_upgrade))
            }
        }
        SectionHeader(stringResource(R.string.guardian_near_you))
        if (!settings.on) {
            Text(stringResource(R.string.inbox_off), modifier = Modifier.padding(horizontal = Spacing.l))
        } else {
            NearYou(status, settings.radiusMeters, checking, units, viewModel::readItem, onCheck = viewModel::checkNow, placeContext = placeContext)
            if (viewModel.watch.pushAvailable && GuardianKind.WARNINGS in settings.kinds) {
                val enabled by viewModel.watch.pushEnabled.collectAsStateWithLifecycle()
                Row(Modifier.padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (com.jamesellette.trailmaster.core.guardian.BuildConfig.DEBUG) R.string.guardian_pilot else R.string.guardian_push), Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = {
                        viewModel.watch.setPush(it)
                        if (it) viewModel.checkNow()
                    })
                }
            }
            if (!foreground || !background) {
                Text(
                    stringResource(if (!foreground) R.string.guardian_location_none else R.string.guardian_location_open_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = Spacing.l),
                )
                OutlinedButton(
                    onClick = {
                        if (!foreground) askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        else explainBackground = true
                    },
                    modifier = Modifier.padding(horizontal = Spacing.l),
                ) { Text(stringResource(if (!foreground) R.string.guardian_location_allow else R.string.guardian_location_allow_always)) }
            }
            HorizontalDivider(Modifier.padding(horizontal = Spacing.l))
            SectionHeader(stringResource(R.string.guardian_area))
            Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Settings_.RADII_MILES.forEach { miles ->
                    FilterChip(
                        selected = settings.radiusMiles == miles,
                        onClick = { viewModel.watch.setRadius(miles) },
                        label = { Text(radiusLabel(miles, units)) },
                        modifier = Modifier.testTag(guardianRadiusTag(miles)),
                    )
                }
            }
            SectionHeader(stringResource(R.string.guardian_kinds))
            GuardianKind.entries.forEach { kind ->
                KindRow(kind, kind in settings.kinds) { viewModel.watch.setKind(kind, it) }
            }
            HorizontalDivider(Modifier.padding(horizontal = Spacing.l))

        }
    }

    if (explainBackground) {
        AlertDialog(
            onDismissRequest = { explainBackground = false },
            title = { Text(stringResource(R.string.guardian_background_title)) },
            text = { Text(stringResource(R.string.guardian_background_text)) },
            confirmButton = {
                TextButton(onClick = {
                    explainBackground = false
                    if (Build.VERSION.SDK_INT >= 29) {
                        askedAt = System.currentTimeMillis()
                        askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                }) { Text(stringResource(R.string.guardian_background_continue)) }
            },
            dismissButton = { TextButton(onClick = { explainBackground = false }) { Text(stringResource(R.string.guardian_background_not_now)) } },
        )
    }
}

@Composable
private fun KindRow(kind: GuardianKind, on: Boolean, onChange: (Boolean) -> Unit) {
    val (title, summary) = when (kind) {
        GuardianKind.WARNINGS -> R.string.guardian_kind_warnings to R.string.guardian_kind_warnings_summary
        GuardianKind.FIRES -> R.string.guardian_kind_fires to R.string.guardian_kind_fires_summary
        GuardianKind.HOTSPOTS -> R.string.guardian_kind_hotspots to R.string.guardian_kind_hotspots_summary
        GuardianKind.AIR -> R.string.guardian_kind_air to R.string.guardian_kind_air_summary
        GuardianKind.EARTHQUAKES -> R.string.guardian_kind_quakes to R.string.guardian_kind_quakes_summary
        GuardianKind.FLOODS -> R.string.guardian_kind_floods to R.string.guardian_kind_floods_summary
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget.large).padding(horizontal = Spacing.l).testTag(guardianKindTag(kind)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Spacing.xs)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = onChange)
    }
}

/** What's active near you now, from the last check, with when and for where. */
@Composable
private fun NearYou(status: GuardianStatus, radiusMeters: Double, checking: Boolean, units: UnitSystem, onRead: (String, Long) -> Unit, onCheck: () -> Unit, placeContext: @Composable (GeoPoint) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val browser = androidx.compose.ui.platform.LocalUriHandler.current
        val checked = status.checkedAt
        Text(
            when {
                checked == null -> stringResource(R.string.guardian_not_checked)
                status.noPlace -> stringResource(R.string.guardian_no_place)
                else -> stringResource(R.string.guardian_checked, when_(checked), status.placeAt?.let(::when_) ?: when_(checked))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val missing = status.missed.map { kindName(context, it) } + status.missedSources
        if (missing.isNotEmpty()) {
            Text(stringResource(R.string.guardian_missed, missing.joinToString()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        if (checked != null && !status.noPlace && status.items.isEmpty() && status.history.isEmpty() && missing.isEmpty()) {
            Text(stringResource(R.string.guardian_nothing))
        }
        GuardianInboxPanel(status, units, onRead)
        if (checked != null && !status.noPlace) {
            val links = remember(status.place, radiusMeters) { status.localResources(radiusMeters) }
            if (links.isNotEmpty()) {
                Text(stringResource(R.string.guardian_manual_help), style = MaterialTheme.typography.bodySmall)
                for (link in links) {
                    TextButton(onClick = {
                        try {
                            browser.openUri(link.url)
                        } catch (_: IllegalArgumentException) {
                            android.widget.Toast.makeText(context, R.string.guardian_manual_error, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(link.label) }
                }
            }
        }
        if (checked != null && !status.noPlace) {
            val national = status.nationalLevel
            val region = status.region
            val level = status.regionalLevel
            Text(if (national == null) stringResource(R.string.guardian_pl_missed)
                else stringResource(R.string.guardian_pl, national))
            if (region != null && level != null) Text(stringResource(R.string.guardian_pl_region, region, level))
        }
        TextButton(onClick = { browser.openUri("https://www.nifc.gov/nicc") }) {
            Text(stringResource(R.string.guardian_nicc))
        }
        // Session X6: fire restrictions where Guardian last placed you, from the agencies' own orders.
        status.place?.takeIf { !status.noPlace }?.let { placeContext(it) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = onCheck, enabled = !checking, modifier = Modifier.testTag(GUARDIAN_CHECK_TAG)) {
                Text(stringResource(R.string.guardian_check_now))
            }
            if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        if (!status.noPlace && status.warningChecks.isNotEmpty()) {
            var showChecks by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showChecks = !showChecks }) {
                Text(stringResource(if (showChecks) R.string.guardian_sources_hide else R.string.guardian_sources_show))
            }
            if (showChecks) {
                for ((name, check) in status.warningChecks) {
                    val matches = check.matches
                    val outcome = when {
                        matches == null -> stringResource(R.string.guardian_source_failed)
                        check.incomplete -> stringResource(R.string.guardian_source_partial, matches)
                        matches == 0 -> stringResource(R.string.guardian_source_empty)
                        else -> stringResource(R.string.guardian_source_matched, matches)
                    }
                    val last = check.lastComplete?.let(::when_) ?: stringResource(R.string.guardian_source_unknown)
                    Text(stringResource(R.string.guardian_source_result, name, outcome, last),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (status.regionalChecks.isNotEmpty()) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.guardian_compare_hide else R.string.guardian_compare_show))
            }
            if (expanded) {
                Text(stringResource(R.string.guardian_compare_help), style = MaterialTheme.typography.bodySmall)
                for ((source, checks) in status.regionalChecks) {
                    Text(stringResource(R.string.guardian_compare_counts, source, checks.regionalOnly,
                        checks.nwsOnly, checks.both, checks.neither, checks.possibleOverlap), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (status.day == LocalDate.now().toString() && status.checksToday > 0) {
            Text(
                context.resources.getQuantityString(R.plurals.guardian_today, status.checksToday, status.checksToday, Formatter.formatShortFileSize(context, status.bytesToday)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A refusal this quick came without a question: the permission was refused for good. */
private const val QUIET_REFUSAL_MS = 400L

internal fun when_(millis: Long): String {
    val t = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val style = if (t.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) else DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    return t.format(style)
}

internal fun kindName(context: Context, kind: GuardianKind): String = context.getString(
    when (kind) {
        GuardianKind.WARNINGS -> R.string.guardian_kind_warnings
        GuardianKind.FIRES -> R.string.guardian_kind_fires
        GuardianKind.HOTSPOTS -> R.string.guardian_kind_hotspots
        GuardianKind.AIR -> R.string.guardian_kind_air
        GuardianKind.EARTHQUAKES -> R.string.guardian_kind_quakes
        GuardianKind.FLOODS -> R.string.guardian_kind_floods
    },
)

@Composable
private fun radiusLabel(miles: Int, units: UnitSystem): String =
    if (units == UnitSystem.METRIC) stringResource(R.string.guardian_radius_km, (miles * Settings_.METERS_PER_MILE / 1000).roundToInt())
    else stringResource(R.string.guardian_radius_miles, miles)

private fun notificationsAllowed(context: Context) =
    Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun locationAllowed(context: Context) =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

private fun backgroundAllowed(context: Context) =
    locationAllowed(context) && (Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
