/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.FixQuality
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.HikeStat
import com.jamesellette.trailmaster.core.model.SheetHeight
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingMode
import com.jamesellette.trailmaster.core.ui.component.CoordinateText
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.RecordingMap
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

const val RECORD_SCREEN_TAG = "screen:record"
const val RECORD_START_TAG = "record:start"
const val RECORD_PAUSE_TAG = "record:pause"
const val RECORD_STOP_TAG = "record:stop"
const val RECORD_RESUME_UNFINISHED_TAG = "record:resume-unfinished"
const val RECORD_STATS_TAG = "record:stats"
const val RECORD_MARKER_TAG = "record:marker"
const val RECORD_COMPASS_TAG = "record:compass"
const val RECORD_SENSORS_TAG = "record:sensors"
const val RECORD_FIRST_AID_TAG = "record:first-aid"
const val RECORD_POSITION_TAG = "record:position"
const val FOLLOW_READY_TAG = "record:follow-ready"
const val RECORD_PEEK_STATS_TAG = "record:peek-stats"
const val RECORD_PEEK_CHOOSE_TAG = "record:peek-choose"
const val RECORD_MAP_ONLY_TAG = "record:map-only"
fun peekStatTag(stat: HikeStat) = "record:peek:${stat.name}"
fun markerKindTag(kind: MarkerKind) = "record:marker:${kind.name}"
fun recordModeTag(mode: RecordingMode) = "record:mode:${mode.name}"

/** The Record tab (Session 18A). */
@Composable
fun RecordScreen(
    onOpenRecording: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onOpenCompass: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    /** First aid (Session 23B), one tap from recording. */
    onOpenFirstAid: () -> Unit = {},
    /** Start was tapped on the home-screen widget or the quick-settings tile (Session 18B). */
    startRequested: Boolean = false,
    onStartHandled: () -> Unit = {},
    /** An expedition's page (Session E02), from its panel. */
    onOpenExpedition: (Long) -> Unit = {},
    viewModel: RecordViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val finished by viewModel.finished.collectAsStateWithLifecycle()
    val environmentalPaired by viewModel.environmentalPaired.collectAsStateWithLifecycle()
    DisposableEffect(environmentalPaired) {
        viewModel.showEnvironmental(environmentalPaired != null)
        onDispose { viewModel.showEnvironmental(false) }
    }
    LaunchedEffect(finished) {
        finished?.let {
            viewModel.consumeFinished()
            // Stopped from the widget or the notification and started again from the widget: carry on
            // to the new recording rather than showing the last one's page.
            if (!startRequested && state !is RecorderState.Active) onOpenRecording(it)
        }
    }
    Box(modifier.fillMaxSize().testTag(RECORD_SCREEN_TAG)) {
        when (val s = state) {
            RecorderState.Idle -> IdlePanel(viewModel, onOpenCompass, onOpenDiagnostics, onOpenFirstAid, startRequested, onStartHandled, onOpenExpedition)
            is RecorderState.Active -> {
                if (startRequested) LaunchedEffect(Unit) { onStartHandled() }
                ActivePanel(s, viewModel, onOpenCompass, onOpenDiagnostics, onOpenFirstAid, onOpenExpedition)
            }
        }
    }
}

@Composable
private fun IdlePanel(viewModel: RecordViewModel, onOpenCompass: () -> Unit, onOpenDiagnostics: () -> Unit, onOpenFirstAid: () -> Unit, startRequested: Boolean, onStartHandled: () -> Unit, onOpenExpedition: (Long) -> Unit) {
    val context = LocalContext.current
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val unfinished by viewModel.unfinished.collectAsStateWithLifecycle()
    val batteryPromptShown by viewModel.batteryPromptShown.collectAsStateWithLifecycle()
    val following by viewModel.following.collectAsStateWithLifecycle()
    var denied by rememberSaveable { mutableStateOf(false) }
    var batteryPrompt by rememberSaveable { mutableStateOf(false) }
    // Shown this time: the saved flag takes a moment to come back, so don't ask twice.
    var batteryAsked by rememberSaveable { mutableStateOf(false) }
    // What to do once the permissions are settled: start, or resume an interrupted recording.
    var pending by rememberSaveable { mutableStateOf<Long?>(null) } // 0: a new recording; else the ID to resume

    fun go() {
        val id = pending ?: return
        pending = null
        if (id == 0L) viewModel.start() else unfinished?.let(viewModel::resumeUnfinished)
    }

    // Notifications (Android 13+) are asked for after location; recording works without them, but the
    // notification with Pause and Stop wouldn't show.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { go() }
    fun afterLocation() {
        if (!batteryPromptShown && !batteryAsked && !ignoresBatteryOptimisation(context)) {
            batteryAsked = true
            batteryPrompt = true
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            go()
        }
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true || result[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            denied = false
            afterLocation()
        } else {
            denied = true
            pending = null
        }
    }
    fun begin(id: Long) {
        pending = id
        if (hasLocation(context)) afterLocation()
        else location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // From the widget or the tile: the same as pressing Start, permissions and all.
    LaunchedEffect(startRequested) {
        if (startRequested) {
            onStartHandled()
            begin(0L)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Text(stringResource(R.string.record_title), style = MaterialTheme.typography.headlineSmall)
        unfinished?.let { rec -> UnfinishedCard(rec, onResume = { begin(rec.id) }, onFinish = { viewModel.finishUnfinished(rec) }) }
        // Session E02: an expedition on the trail, between days or after a restart.
        com.jamesellette.trailmaster.feature.map.ExpeditionDashboardCard(onOpen = onOpenExpedition)
        // "Start hike" from a trail or route page (Session 20A), waiting for the recording to start.
        following?.let { t ->
            Card(Modifier.fillMaxWidth().testTag(FOLLOW_READY_TAG)) {
                Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(R.string.follow_ready, t.name), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.follow_ready_body), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = viewModel::stopFollowing) { Text(stringResource(R.string.follow_ready_clear)) }
                }
            }
        }
        Text(stringResource(R.string.record_mode_title), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FilterChip(
                selected = mode == RecordingMode.HIGH_ACCURACY,
                onClick = { viewModel.setMode(RecordingMode.HIGH_ACCURACY) },
                label = { Text(stringResource(R.string.record_mode_accurate)) },
                modifier = Modifier.testTag(recordModeTag(RecordingMode.HIGH_ACCURACY)),
            )
            FilterChip(
                selected = mode == RecordingMode.BATTERY_SAVER,
                onClick = { viewModel.setMode(RecordingMode.BATTERY_SAVER) },
                label = { Text(stringResource(R.string.record_mode_saver)) },
                modifier = Modifier.testTag(recordModeTag(RecordingMode.BATTERY_SAVER)),
            )
        }
        Text(
            stringResource(if (mode == RecordingMode.HIGH_ACCURACY) R.string.record_mode_accurate_hint else R.string.record_mode_saver_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = { begin(0L) }, modifier = Modifier.fillMaxWidth().height(64.dp).testTag(RECORD_START_TAG)) {
            Text(stringResource(R.string.record_start), style = MaterialTheme.typography.titleMedium)
        }
        if (denied) Text(stringResource(R.string.record_location_needed), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.record_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = onOpenCompass, modifier = Modifier.testTag(RECORD_COMPASS_TAG)) { Text(stringResource(R.string.record_compass)) }
            SharePositionButton(viewModel)
        }
        TextButton(onClick = onOpenDiagnostics, modifier = Modifier.testTag(RECORD_SENSORS_TAG)) { Text(stringResource(R.string.sensors_open)) }
        FirstAidButton(onOpenFirstAid)
        val environmental by viewModel.environmentalState.collectAsStateWithLifecycle()
        EnvironmentalLive(environmental)
    }

    if (batteryPrompt) {
        AlertDialog(
            onDismissRequest = { batteryPrompt = false; viewModel.batteryPromptDone(); afterLocation() },
            title = { Text(stringResource(R.string.record_battery_title)) },
            text = { Text(stringResource(R.string.record_battery_body)) },
            confirmButton = {
                TextButton(onClick = {
                    batteryPrompt = false
                    viewModel.batteryPromptDone()
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    pending = null // they come back and press Start again
                }) { Text(stringResource(R.string.record_battery_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { batteryPrompt = false; viewModel.batteryPromptDone(); afterLocation() }) { Text(stringResource(R.string.record_battery_later)) }
            },
        )
    }
}

@Composable
private fun UnfinishedCard(rec: Recording, onResume: () -> Unit, onFinish: () -> Unit) {
    val units = TrailTheme.units
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.record_unfinished_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.record_unfinished_body,
                    rec.name,
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(rec.startedAt),
                    units.distance(rec.distanceMeters).toString(),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Button(onClick = onResume, modifier = Modifier.testTag(RECORD_RESUME_UNFINISHED_TAG)) { Text(stringResource(R.string.record_unfinished_resume)) }
                OutlinedButton(onClick = onFinish) { Text(stringResource(R.string.record_unfinished_finish)) }
            }
        }
    }
}

@Composable
private fun ActivePanel(s: RecorderState.Active, viewModel: RecordViewModel, onOpenCompass: () -> Unit, onOpenDiagnostics: () -> Unit, onOpenFirstAid: () -> Unit, onOpenExpedition: (Long) -> Unit) {
    val segments by viewModel.segments.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val markers by viewModel.markers.collectAsStateWithLifecycle()
    val north by viewModel.north.collectAsStateWithLifecycle()
    val physicalSetup by viewModel.physicalSetup.collectAsStateWithLifecycle()
    val followLine by viewModel.followLine.collectAsStateWithLifecycle()
    val guidance by viewModel.guidance.collectAsStateWithLifecycle()
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    var markerSheet by rememberSaveable { mutableStateOf(false) }
    val navigation by viewModel.navigation.collectAsStateWithLifecycle()
    // Session 20B: following a line, the screen stays on; with the battery-saving screen, only near a cue,
    // a difficult section or an off-route alert (the phone wakes it for those), and it times out between.
    val g = guidance
    KeepScreenOn(g != null && !s.paused && !g.arrived && (!navigation.batterySavingScreen || g.attention))
    // Session 23C2: the map above a sheet the hiker drags between Map only, Peek and Full.
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val peekStats by viewModel.peekStats.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    HikeSheetLayout(
        level = sheet ?: SheetHeight.PEEK,
        onLevel = viewModel::setSheet,
        map = { m ->
            RecordingMap(
                segments = segments,
                position = s.stats.position,
                quality = s.quality,
                layers = layers,
                follow = true,
                modifier = m,
                markers = markers.map { it.point to it.label },
                followLine = followLine?.points.orEmpty(),
                followGaps = followLine?.gaps.orEmpty(),
                // Off route: a dashed line back to the nearest point; heading for a point: straight to it.
                wayTo = guidance?.let { g -> if (g.offRoute || g.target.kind == FollowKind.POINT) g.nearest else null },
                target = followLine?.takeIf { it.target.kind == FollowKind.POINT }?.target?.let { t -> t.point?.let { it to t.name } },
            )
        },
    ) { shown ->
        when (shown) {
            SheetHeight.MAP_ONLY -> MapOnlyBar(s, viewModel, north, onOpen = { viewModel.setSheet(SheetHeight.PEEK) })
            SheetHeight.PEEK -> Column(
                Modifier.fillMaxSize().padding(horizontal = Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                StatusLine(s)
                FollowCue(viewModel, north, oneLine = false)
                Row(Modifier.fillMaxWidth().testTag(RECORD_PEEK_STATS_TAG)) {
                    peekStats.forEach { stat -> HikeStatCell(stat, s.stats, Modifier.weight(1f)) }
                }
                PauseStop(s, viewModel, height = 48, onStop = { confirmStop = true })
            }
            SheetHeight.FULL -> Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = Spacing.l, end = Spacing.l, bottom = Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                StatusLine(s)
                Stats(s.stats)
                TextButton(onClick = { choosing = true }, modifier = Modifier.testTag(RECORD_PEEK_CHOOSE_TAG)) { Text(stringResource(R.string.peek_choose)) }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    FilledTonalButton(
                        onClick = { markerSheet = true },
                        enabled = s.stats.position != null,
                        modifier = Modifier.weight(1f).testTag(RECORD_MARKER_TAG),
                    ) { Text(stringResource(R.string.record_marker)) }
                    OutlinedButton(onClick = onOpenCompass, modifier = Modifier.weight(1f).testTag(RECORD_COMPASS_TAG)) { Text(stringResource(R.string.record_compass)) }
                }
                // Session 23G: a photo for the hike's journal, placed on the track where it was taken.
                TakePhotoButton(viewModel)
                Navigation(s.stats, north) { FollowSection(s, viewModel, north) }
                // Session E02: the expedition's day, water, camp, daylight and battery.
                com.jamesellette.trailmaster.feature.map.ExpeditionDashboardCard(onOpen = onOpenExpedition)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    SharePositionButton(viewModel)
                    FirstAidButton(onOpenFirstAid)
                }
                TextButton(onClick = onOpenDiagnostics, modifier = Modifier.testTag(RECORD_SENSORS_TAG)) { Text(stringResource(R.string.sensors_open)) }
                Physical(s.stats, s.physical, physicalSetup, onStepsAllowed = viewModel::stepsAllowed)
                val pressure by viewModel.pressure.collectAsStateWithLifecycle()
                val environmental by viewModel.environmentalState.collectAsStateWithLifecycle()
                Environment(s.stats, pressure, viewModel.weather, environmental)
                PauseStop(s, viewModel, height = 56, onStop = { confirmStop = true })
            }
        }
    }
    if (choosing) PeekChooser(peekStats, onToggle = viewModel::togglePeekStat, onDone = { choosing = false })
    if (markerSheet) {
        MarkerSheet(
            onDrop = { kind, label -> viewModel.dropMarker(kind, label) },
            onDismiss = { markerSheet = false },
        )
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.record_stop_title)) },
            text = { Text(stringResource(R.string.record_stop_body)) },
            confirmButton = { TextButton(onClick = { confirmStop = false; viewModel.stop() }) { Text(stringResource(R.string.record_stop_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.record_stop_keep)) } },
        )
    }
}

/** Pause or resume, and Stop (which asks first). */
@Composable
private fun PauseStop(s: RecorderState.Active, viewModel: RecordViewModel, height: Int, onStop: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        FilledTonalButton(
            onClick = { if (s.paused) viewModel.resume() else viewModel.pause() },
            modifier = Modifier.weight(1f).height(height.dp).testTag(RECORD_PAUSE_TAG),
        ) { Text(stringResource(if (s.paused) R.string.record_resume else R.string.record_pause)) }
        Button(
            onClick = onStop,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.weight(1f).height(height.dp).testTag(RECORD_STOP_TAG),
        ) { Text(stringResource(R.string.record_stop)) }
    }
}

/** The Map only bar (Session 23C2): time and distance, and the next cue while following. */
@Composable
private fun MapOnlyBar(s: RecorderState.Active, viewModel: RecordViewModel, north: NorthReference, onOpen: () -> Unit) {
    val units = TrailTheme.units
    Column(Modifier.fillMaxSize().clickable(onClick = onOpen).padding(horizontal = Spacing.l).testTag(RECORD_MAP_ONLY_TAG)) {
        Text(
            stringResource(R.string.sheet_bar, clock(s.stats.elapsedMillis), units.distance(s.stats.distanceMeters).toString()) +
                if (s.paused) " · " + stringResource(R.string.record_status_paused) else "",
            style = MaterialTheme.typography.titleMedium,
            color = if (s.paused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        FollowCue(viewModel, north, oneLine = true)
    }
}

/** One of the hiker's chosen stats, for Peek. */
@Composable
private fun HikeStatCell(stat: HikeStat, stats: LiveStats, modifier: Modifier) {
    val units = TrailTheme.units
    val value = when (stat) {
        HikeStat.ELAPSED -> clock(stats.elapsedMillis)
        HikeStat.MOVING -> clock(stats.movingMillis)
        HikeStat.DISTANCE -> units.distance(stats.distanceMeters).toString()
        HikeStat.PACE -> stats.paceSecondsPerKm?.let { units.pace(1000.0 / it).toString() } ?: "--"
        HikeStat.CLIMB -> units.elevation(stats.ascentMeters).toString()
        HikeStat.DESCENT -> units.elevation(stats.descentMeters).toString()
        HikeStat.ALTITUDE -> stats.altitudeMeters?.let { units.elevation(it).toString() } ?: "--"
        HikeStat.GRADE -> stats.gradePercent?.let { "${if (it > 0) "+" else ""}${it.roundToInt()}%" } ?: "--"
    }
    Stat(stringResource(statLabel(stat)), value, modifier)
}

private fun statLabel(stat: HikeStat): Int = when (stat) {
    HikeStat.ELAPSED -> R.string.record_stat_elapsed
    HikeStat.MOVING -> R.string.record_stat_moving
    HikeStat.DISTANCE -> R.string.record_stat_distance
    HikeStat.PACE -> R.string.record_stat_pace
    HikeStat.CLIMB -> R.string.record_stat_climb
    HikeStat.DESCENT -> R.string.record_stat_descent
    HikeStat.ALTITUDE -> R.string.record_stat_altitude
    HikeStat.GRADE -> R.string.record_stat_grade
}

/** Pick up to four stats for Peek, numbered in the order picked (Session 23C2). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeekChooser(picked: List<HikeStat>, onToggle: (HikeStat) -> Unit, onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.peek_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.peek_body), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    HikeStat.entries.forEach { stat ->
                        val at = picked.indexOf(stat)
                        val name = stringResource(statLabel(stat))
                        FilterChip(
                            selected = at >= 0,
                            onClick = { onToggle(stat) },
                            enabled = at >= 0 || picked.size < HikeStat.MAX_PEEK,
                            label = { Text(if (at >= 0) "${at + 1}. $name" else name) },
                            modifier = Modifier.testTag(peekStatTag(stat)),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.peek_done)) } },
    )
}

/** Recording / paused / auto-paused, and a plain warning when the GPS is poor or gone. */
@Composable
private fun StatusLine(s: RecorderState.Active) {
    val text = when {
        s.paused -> stringResource(R.string.record_status_paused)
        s.stats.autoPaused -> stringResource(R.string.record_status_still)
        else -> stringResource(R.string.record_status_recording)
    }
    Text(text, style = MaterialTheme.typography.titleMedium, color = if (s.paused) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
    when (s.quality) {
        FixQuality.GOOD -> Unit
        FixQuality.POOR -> Text(
            stringResource(R.string.record_gps_poor, (s.stats.accuracyMeters ?: 0f).roundToInt()),
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodyMedium,
        )
        FixQuality.NONE -> if (!s.paused) Text(stringResource(R.string.record_gps_none), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Stats(stats: LiveStats) {
    val units = TrailTheme.units
    FlowRow(Modifier.testTag(RECORD_STATS_TAG), horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Stat(stringResource(R.string.record_stat_distance), units.distance(stats.distanceMeters).toString())
        Stat(stringResource(R.string.record_stat_moving), clock(stats.movingMillis))
        Stat(stringResource(R.string.record_stat_elapsed), clock(stats.elapsedMillis))
        Stat(stringResource(R.string.record_stat_pace), stats.paceSecondsPerKm?.let { units.pace(1000.0 / it).toString() } ?: "--")
        Stat(stringResource(R.string.record_stat_climb), units.elevation(stats.ascentMeters).toString())
        Stat(stringResource(R.string.record_stat_descent), units.elevation(stats.descentMeters).toString())
    }
}

/** The Navigation panel: where you are and which way you're going. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Navigation(stats: LiveStats, north: NorthReference, follow: @Composable () -> Unit = {}) {
    val units = TrailTheme.units
    // GPS headings are true; magnetic needs the declination where you are (World Magnetic Model).
    val declination = remember(stats.position?.latitude?.roundToInt(), stats.position?.longitude?.roundToInt()) { stats.position?.let { declinationAt(it) } }
    val northMark = stringResource(if (north == NorthReference.MAGNETIC && declination != null) R.string.record_heading_magnetic else R.string.record_heading_true)
    Text(stringResource(R.string.record_navigation), style = MaterialTheme.typography.titleSmall)
    follow()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Stat(stringResource(R.string.record_stat_altitude), stats.altitudeMeters?.let { units.elevation(it).toString() } ?: "--")
        Stat(stringResource(R.string.record_stat_grade), stats.gradePercent?.let { "${if (it > 0) "+" else ""}${it.roundToInt()}%" } ?: "--")
        Stat(
            stringResource(R.string.record_stat_heading),
            stats.headingDegrees?.let { Compass.shown(it, north, declination) }?.let { "${it.roundToInt() % 360}°$northMark ${Compass.point(it)}" } ?: "--",
        )
        Stat(stringResource(R.string.record_stat_accuracy), stats.accuracyMeters?.let { "±${units.distance(it.toDouble())}" } ?: "--")
        Column(Modifier.width(260.dp).testTag(RECORD_POSITION_TAG)) {
            Text(stringResource(R.string.record_stat_position), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            stats.position?.let { CoordinateText(it, style = MaterialTheme.typography.titleMedium) } ?: Text("--", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier.width(96.dp)) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private fun clock(millis: Long): String {
    val s = millis / 1000
    return "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
}


private fun hasLocation(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun ignoresBatteryOptimisation(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

/** Holds the screen on while [on]; lets it time out again otherwise. */
@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** First aid (Session 23B): in the error colours so it's easy to find in a hurry. */
@Composable
private fun FirstAidButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.testTag(RECORD_FIRST_AID_TAG),
    ) { Text(stringResource(R.string.record_first_aid)) }
}

const val RECORD_PHOTO_TAG = "record:photo"

/** Opens the phone's camera app; the photo goes straight to the hike's private folder (Session 23G). */
@Composable
private fun TakePhotoButton(viewModel: RecordViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val count by viewModel.photoCount.collectAsStateWithLifecycle()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { saved ->
        pending?.let { viewModel.photoTaken(java.io.File(it), saved) }
        pending = null
    }
    val noCamera = stringResource(R.string.record_photo_no_camera)
    OutlinedButton(
        onClick = {
            val file = viewModel.newPhotoFile() ?: return@OutlinedButton
            pending = file.path
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            try {
                camera.launch(uri)
            } catch (e: android.content.ActivityNotFoundException) {
                pending = null
                file.delete()
                android.widget.Toast.makeText(context, noCamera, android.widget.Toast.LENGTH_SHORT).show()
            }
        },
        modifier = Modifier.fillMaxWidth().testTag(RECORD_PHOTO_TAG),
    ) {
        Text(if (count == 0) stringResource(R.string.record_photo) else stringResource(R.string.record_photo_count, count))
    }
}