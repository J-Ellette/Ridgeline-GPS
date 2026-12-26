/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.CheckStatus
import com.jamesellette.trailmaster.core.model.Expedition
import com.jamesellette.trailmaster.core.model.ExpeditionCheck
import com.jamesellette.trailmaster.core.model.ExpeditionCheckKind
import com.jamesellette.trailmaster.core.model.ExpeditionJournal
import com.jamesellette.trailmaster.core.model.ExpeditionStatus
import com.jamesellette.trailmaster.core.model.FireStage
import com.jamesellette.trailmaster.core.model.JournalDay
import com.jamesellette.trailmaster.core.model.JournalKind
import com.jamesellette.trailmaster.core.model.Placement
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.ExpeditionDashboardCard
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.jamesellette.trailmaster.feature.map.R as MapR

const val EXPEDITION_SCREEN_TAG = "screen:expedition"
const val EXPEDITION_ENTRY_TAG = "expedition:entry"
const val EXPEDITION_START_TAG = "expedition:start"
const val EXPEDITION_JOURNAL_TAG = "expedition:journal"
fun expeditionCheckTag(kind: ExpeditionCheckKind) = "expedition:check:${kind.name}"

/**
 * The route page's expedition entry (Session E02): the route's expedition with its state, or planning one on
 * the route's days. Pro; an expedition already planned stays open to view its journal without Pro.
 */
@Composable
fun ExpeditionEntryCard(
    routeId: Long,
    dayCount: Int,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExpeditionEntryViewModel = hiltViewModel(),
) {
    androidx.compose.runtime.LaunchedEffect(routeId) { viewModel.load(routeId) }
    val tier by viewModel.tier.collectAsStateWithLifecycle()
    val expedition by viewModel.expedition.collectAsStateWithLifecycle()
    val creating by viewModel.creating.collectAsStateWithLifecycle()
    val e = expedition
    if (e == null && tier != AccessTier.PRO) {
        ProOnlyCard(stringResource(R.string.expedition_title), stringResource(R.string.expedition_pro), modifier)
        return
    }
    Card(modifier.fillMaxWidth().testTag(EXPEDITION_ENTRY_TAG), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.expedition_title), style = MaterialTheme.typography.titleMedium)
            when {
                e != null -> {
                    Text(statusLine(e), style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { onOpen(e.id) }) { Text(stringResource(R.string.expedition_open_page)) }
                }
                dayCount < 2 -> Text(stringResource(R.string.expedition_needs_days), style = MaterialTheme.typography.bodyMedium)
                else -> {
                    Text(stringResource(R.string.expedition_intro), style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton(onClick = { viewModel.create(onOpen) }, enabled = !creating) {
                        Text(stringResource(if (creating) R.string.expedition_creating else R.string.expedition_plan))
                    }
                }
            }
        }
    }
}

@Composable
private fun statusLine(e: Expedition): String {
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return when (e.status) {
        ExpeditionStatus.PLANNING -> stringResource(R.string.expedition_status_planning, e.dayCount, dates.format(e.startDate))
        ExpeditionStatus.ACTIVE -> stringResource(R.string.expedition_status_active, e.currentDay, e.dayCount)
        ExpeditionStatus.FINISHED -> stringResource(R.string.expedition_status_finished, dates.format(e.startDate))
    }
}

private enum class ExpeditionTab { PREPARE, TRAIL, JOURNAL }

/** One expedition (Session E02): Prepare, On trail and Journal. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpeditionScreen(
    onBack: () -> Unit,
    onStartHike: () -> Unit,
    onOpenRecording: (Long) -> Unit,
    onTripPlan: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ExpeditionViewModel = hiltViewModel(),
) {
    val expedition by viewModel.expedition.collectAsStateWithLifecycle()
    val missing by viewModel.missing.collectAsStateWithLifecycle()
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf<ExpeditionTab?>(null) }
    Scaffold(
        modifier = modifier.testTag(EXPEDITION_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(expedition?.name ?: stringResource(R.string.expedition_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.library_more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.expedition_delete)) }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val e = expedition
            when {
                missing && e == null -> Text(stringResource(R.string.expedition_missing), modifier = Modifier.align(Alignment.Center).padding(Spacing.l))
                e == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> {
                    val shown = tab ?: when (e.status) {
                        ExpeditionStatus.PLANNING -> ExpeditionTab.PREPARE
                        ExpeditionStatus.ACTIVE -> ExpeditionTab.TRAIL
                        ExpeditionStatus.FINISHED -> ExpeditionTab.JOURNAL
                    }
                    Column(Modifier.fillMaxSize()) {
                        PrimaryTabRow(selectedTabIndex = shown.ordinal) {
                            Tab(shown == ExpeditionTab.PREPARE, { tab = ExpeditionTab.PREPARE }, text = { Text(stringResource(R.string.expedition_tab_prepare)) })
                            Tab(shown == ExpeditionTab.TRAIL, { tab = ExpeditionTab.TRAIL }, text = { Text(stringResource(R.string.expedition_tab_trail)) })
                            Tab(shown == ExpeditionTab.JOURNAL, { tab = ExpeditionTab.JOURNAL }, text = { Text(stringResource(R.string.expedition_tab_journal)) })
                        }
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
                            verticalArrangement = Arrangement.spacedBy(Spacing.m),
                        ) {
                            // Personal records stay open after a subscription lapses: only planning and the panel are Pro.
                            if (!pro && shown != ExpeditionTab.JOURNAL) {
                                ProOnlyCard(stringResource(R.string.expedition_title), stringResource(R.string.expedition_pro_lapsed))
                            } else when (shown) {
                                ExpeditionTab.PREPARE -> PrepareTab(e, viewModel, onTripPlan)
                                ExpeditionTab.TRAIL -> TrailTab(e, viewModel, onStartHike)
                                ExpeditionTab.JOURNAL -> JournalTab(e, viewModel, onOpenRecording)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.expedition_delete_title)) },
            text = { Text(stringResource(R.string.expedition_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(onBack) }) { Text(stringResource(R.string.expedition_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

// --- Prepare ---

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PrepareTab(e: Expedition, viewModel: ExpeditionViewModel, onTripPlan: () -> Unit) {
    val prepare by viewModel.prepare.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val units = TrailTheme.units
    val dates = remember { DateTimeFormatter.ofPattern("EEE, MMM d, yyyy") }
    val times = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    var picking by rememberSaveable { mutableStateOf(false) }

    Heading(stringResource(R.string.expedition_when))
    OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.expedition_starts, dates.format(e.startDate))) }
    Text(stringResource(R.string.expedition_depart), style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        ExpeditionViewModel.DEPARTS.forEach { t ->
            FilterChip(selected = e.departTime == t, onClick = { viewModel.setDepart(t) }, label = { Text(times.format(t)) })
        }
    }
    if (prepare?.itineraryChanged == true) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.expedition_itinerary_changed), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = viewModel::useRouteDays, enabled = !busy) { Text(stringResource(R.string.expedition_use_route_days)) }
            }
        }
    }

    Heading(stringResource(R.string.expedition_days))
    e.days.forEach { d ->
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(stringResource(R.string.expedition_day_line, d.number, dates.format(e.dateOf(d.number)), d.name), style = MaterialTheme.typography.titleSmall)
            val time = d.movingTime?.let { units.duration(it.seconds) } ?: stringResource(R.string.expedition_time_unknown)
            Text(stringResource(R.string.expedition_day_stats, units.distance(d.lengthMeters).toString(), time), style = MaterialTheme.typography.bodyMedium)
            val last = d.number == e.days.maxOf { it.number }
            Text(
                if (last) stringResource(R.string.expedition_day_finish) else d.campName?.let { stringResource(R.string.expedition_day_camp, it) } ?: stringResource(R.string.expedition_day_no_camp),
                style = MaterialTheme.typography.bodySmall,
                color = if (!last && d.campName == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (d.delayDays > 0) Text(pluralStringResource(R.plurals.expedition_day_delayed, d.delayDays, d.delayDays), style = MaterialTheme.typography.bodySmall)
        }
    }

    Heading(stringResource(R.string.expedition_checks))
    val p = prepare
    if (p == null) {
        CircularProgressIndicator()
    } else {
        Text(
            if (p.unresolved == 0) stringResource(R.string.expedition_checks_clear) else pluralStringResource(R.plurals.expedition_checks_open, p.unresolved, p.unresolved),
            style = MaterialTheme.typography.bodyMedium,
            color = if (p.unresolved == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        p.checks.forEach { c -> CheckRow(e, c, onReviewed = { viewModel.setReviewed(c.kind, it) }) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (p.missingDownloads || p.checks.any { it.kind == ExpeditionCheckKind.FORECAST && it.status != CheckStatus.READY }) {
                Button(onClick = viewModel::downloadMissing, enabled = !busy) { Text(stringResource(R.string.expedition_download_missing)) }
            }
            OutlinedButton(onClick = viewModel::refreshFire, enabled = !busy) { Text(stringResource(R.string.expedition_refresh_fire)) }
            OutlinedButton(onClick = onTripPlan) { Text(stringResource(R.string.expedition_trip_plan)) }
        }
        Text(stringResource(R.string.expedition_checks_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (picking) {
        val state = rememberDatePickerState(initialSelectedDateMillis = e.startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { viewModel.setStartDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picking = false
                }) { Text(stringResource(R.string.expedition_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.library_cancel)) } },
        ) { DatePicker(state) }
    }
}

@Composable
private fun CheckRow(e: Expedition, c: ExpeditionCheck, onReviewed: (Boolean) -> Unit) {
    val units = TrailTheme.units
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    val ages = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(e.zone)
    val (label, color) = when {
        c.status == CheckStatus.READY -> stringResource(R.string.expedition_check_ready) to MaterialTheme.colorScheme.primary
        c.reviewed -> stringResource(R.string.expedition_check_reviewed) to MaterialTheme.colorScheme.onSurfaceVariant
        c.status == CheckStatus.WARNING -> stringResource(R.string.expedition_check_warning) to MaterialTheme.colorScheme.tertiary
        c.status == CheckStatus.MISSING -> stringResource(R.string.expedition_check_missing) to MaterialTheme.colorScheme.error
        else -> stringResource(R.string.expedition_check_unknown) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val days = c.days.joinToString(", ")
    val detail: String = when (c.kind) {
        ExpeditionCheckKind.MAPS, ExpeditionCheckKind.ELEVATION, ExpeditionCheckKind.ROUTING, ExpeditionCheckKind.POIS -> when (c.status) {
            CheckStatus.READY -> stringResource(R.string.expedition_detail_downloaded)
            CheckStatus.WARNING -> stringResource(R.string.expedition_detail_partial, Math.round((c.share ?: 0.0) * 100).toInt())
            CheckStatus.MISSING -> stringResource(R.string.expedition_detail_not_downloaded)
            CheckStatus.UNKNOWN -> stringResource(R.string.expedition_detail_checking)
        }
        ExpeditionCheckKind.FORECAST -> c.at?.let { stringResource(R.string.expedition_detail_fetched, ages.format(it)) } ?: stringResource(R.string.expedition_detail_forecast_none)
        ExpeditionCheckKind.FIRE -> when (c.status) {
            CheckStatus.READY -> stringResource(R.string.expedition_detail_fire_none, c.at?.let { ages.format(it) } ?: "–")
            CheckStatus.WARNING -> stringResource(
                if (c.fireStage == FireStage.CLOSURE) R.string.expedition_detail_fire_closure else if (c.campfireBan) R.string.expedition_detail_fire_ban else R.string.expedition_detail_fire_order,
                c.at?.let { ages.format(it) } ?: "–",
            )
            else -> stringResource(R.string.expedition_detail_fire_unknown)
        }
        ExpeditionCheckKind.WATER -> when (c.status) {
            CheckStatus.UNKNOWN -> stringResource(R.string.expedition_detail_water_unknown)
            CheckStatus.MISSING -> stringResource(R.string.expedition_detail_water_none)
            else -> if (c.days.isEmpty()) stringResource(R.string.expedition_detail_water, units.distance(c.meters ?: 0.0).toString())
            else stringResource(R.string.expedition_detail_water_dry, units.distance(c.meters ?: 0.0).toString(), days)
        }
        ExpeditionCheckKind.CAMPS -> if (c.days.isEmpty()) stringResource(R.string.expedition_detail_camps) else stringResource(R.string.expedition_detail_camps_missing, days)
        ExpeditionCheckKind.DAYLIGHT -> when {
            c.status == CheckStatus.READY -> stringResource(R.string.expedition_detail_daylight)
            c.days.isNotEmpty() -> stringResource(R.string.expedition_detail_daylight_late, days)
            else -> stringResource(R.string.expedition_detail_daylight_unknown)
        }
        ExpeditionCheckKind.CONTACT -> when (c.status) {
            CheckStatus.READY -> stringResource(R.string.expedition_detail_contact)
            CheckStatus.WARNING -> stringResource(R.string.expedition_detail_contact_no_email)
            else -> stringResource(R.string.expedition_detail_contact_none)
        }
        ExpeditionCheckKind.TRIP_PLAN -> when (c.status) {
            CheckStatus.READY -> stringResource(R.string.expedition_detail_plan)
            CheckStatus.WARNING -> stringResource(R.string.expedition_detail_plan_late, c.date?.let { dates.format(it) } ?: "–")
            else -> stringResource(R.string.expedition_detail_plan_none)
        }
        ExpeditionCheckKind.RETURN -> when (c.status) {
            CheckStatus.READY -> stringResource(R.string.expedition_detail_return, c.date?.let { dates.format(it) } ?: "–")
            CheckStatus.WARNING -> stringResource(R.string.expedition_detail_return_early, c.date?.let { dates.format(it) } ?: "–", dates.format(e.lastDate))
            else -> stringResource(R.string.expedition_detail_return_none, dates.format(e.lastDate))
        }
    }
    Column(Modifier.fillMaxWidth().testTag(expeditionCheckTag(c.kind)), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(checkTitle(c.kind), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(label, style = MaterialTheme.typography.labelLarge, color = color)
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium)
        if (c.status != CheckStatus.READY) {
            TextButton(onClick = { onReviewed(!c.reviewed) }) {
                Text(stringResource(if (c.reviewed) R.string.expedition_unreview else R.string.expedition_review))
            }
        }
    }
}

@Composable
private fun checkTitle(kind: ExpeditionCheckKind): String = stringResource(
    when (kind) {
        ExpeditionCheckKind.MAPS -> R.string.expedition_check_maps
        ExpeditionCheckKind.ELEVATION -> R.string.expedition_check_elevation
        ExpeditionCheckKind.ROUTING -> R.string.expedition_check_routing
        ExpeditionCheckKind.POIS -> R.string.expedition_check_pois
        ExpeditionCheckKind.FORECAST -> R.string.expedition_check_forecast
        ExpeditionCheckKind.FIRE -> R.string.expedition_check_fire
        ExpeditionCheckKind.WATER -> R.string.expedition_check_water
        ExpeditionCheckKind.CAMPS -> R.string.expedition_check_camps
        ExpeditionCheckKind.DAYLIGHT -> R.string.expedition_check_daylight
        ExpeditionCheckKind.CONTACT -> R.string.expedition_check_contact
        ExpeditionCheckKind.TRIP_PLAN -> R.string.expedition_check_trip_plan
        ExpeditionCheckKind.RETURN -> R.string.expedition_check_return
    },
)

// --- On trail ---

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrailTab(e: Expedition, viewModel: ExpeditionViewModel, onStartHike: () -> Unit) {
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    var day by rememberSaveable(e.id, e.currentDay) { mutableStateOf(e.currentDay) }
    var confirmFinish by rememberSaveable { mutableStateOf(false) }
    when (e.status) {
        ExpeditionStatus.ACTIVE -> {
            ExpeditionDashboardCard(showOpen = false)
            Button(onClick = onStartHike, modifier = Modifier.fillMaxWidth().testTag(EXPEDITION_START_TAG)) { Text(stringResource(R.string.expedition_record)) }
            Heading(stringResource(R.string.expedition_which_day))
            Text(stringResource(R.string.expedition_which_day_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DayChips(e, e.currentDay) { viewModel.setCurrentDay(it) }
            OutlinedButton(onClick = { confirmFinish = true }, enabled = !busy) { Text(stringResource(R.string.expedition_finish_trip)) }
        }
        ExpeditionStatus.PLANNING, ExpeditionStatus.FINISHED -> {
            if (e.status == ExpeditionStatus.FINISHED) {
                Text(stringResource(R.string.expedition_finished_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = viewModel::reopen) { Text(stringResource(R.string.expedition_reopen)) }
            } else {
                Text(stringResource(R.string.expedition_start_body), style = MaterialTheme.typography.bodyMedium)
                DayChips(e, day) { day = it }
                Button(
                    onClick = { viewModel.start(day, onStartHike) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag(EXPEDITION_START_TAG),
                ) { Text(stringResource(R.string.expedition_start_day, day)) }
            }
        }
    }
    if (confirmFinish) {
        AlertDialog(
            onDismissRequest = { confirmFinish = false },
            title = { Text(stringResource(R.string.expedition_finish_title)) },
            text = { Text(stringResource(R.string.expedition_finish_body)) },
            confirmButton = { TextButton(onClick = { confirmFinish = false; viewModel.finish() }) { Text(stringResource(R.string.expedition_finish_trip)) } },
            dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayChips(e: Expedition, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        e.days.forEach { d ->
            FilterChip(selected = selected == d.number, onClick = { onSelect(d.number) }, label = { Text(stringResource(R.string.expedition_day_chip, d.number)) })
        }
    }
}

// --- Journal ---

@Composable
private fun JournalTab(e: Expedition, viewModel: ExpeditionViewModel, onOpenRecording: (Long) -> Unit) {
    val journal by viewModel.journal.collectAsStateWithLifecycle()
    val j: ExpeditionJournal = journal ?: run { CircularProgressIndicator(); return }
    val units = TrailTheme.units
    Column(Modifier.testTag(EXPEDITION_JOURNAL_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(stringResource(R.string.expedition_journal_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val totalMeters = j.days.sumOf { it.recordedMeters }
        val totalMoving = j.days.sumOf { it.movingMillis }
        Text(
            stringResource(R.string.expedition_journal_total, units.distance(totalMeters).toString(), units.duration(totalMoving / 1000), units.elevation(j.days.sumOf { it.ascentMeters }).toString()),
            style = MaterialTheme.typography.bodyMedium,
        )
        j.days.forEach { d -> JournalDayCard(e, d, viewModel, onOpenRecording) }
        if (j.unplaced.isNotEmpty()) {
            Heading(stringResource(R.string.expedition_unplaced))
            Text(stringResource(R.string.expedition_unplaced_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            j.unplaced.forEach { t ->
                ItemRow(
                    title = t.name,
                    subtitle = stringResource(R.string.expedition_recording_stats, units.distance(t.distanceMeters).toString(), units.duration(t.movingTimeMillis / 1000)),
                    e = e,
                    corrected = false,
                    onMove = { viewModel.move(JournalKind.RECORDING, t.id, it) },
                    onAutomatic = null,
                    onOpen = { onOpenRecording(t.id) },
                )
            }
        }
        if (j.leftOut.isNotEmpty() || j.leftOutPoints.isNotEmpty()) {
            Heading(stringResource(R.string.expedition_left_out))
            j.leftOut.forEach { t ->
                ItemRow(t.name, stringResource(R.string.expedition_recording_stats, units.distance(t.distanceMeters).toString(), units.duration(t.movingTimeMillis / 1000)), e, true,
                    onMove = { viewModel.move(JournalKind.RECORDING, t.id, it) }, onAutomatic = { viewModel.automatic(JournalKind.RECORDING, t.id) }, onOpen = { onOpenRecording(t.id) })
            }
            j.leftOutPoints.forEach { p ->
                ItemRow(pointTitle(p.kind, p.label), timeText(e, p.time), e, true,
                    onMove = { viewModel.move(p.kind, p.id, it) }, onAutomatic = { viewModel.automatic(p.kind, p.id) }, onOpen = null)
            }
        }
    }
}

@Composable
private fun JournalDayCard(e: Expedition, d: JournalDay, viewModel: ExpeditionViewModel, onOpenRecording: (Long) -> Unit) {
    val units = TrailTheme.units
    val dates = DateTimeFormatter.ofPattern("EEE, MMM d")
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.expedition_day_line, d.day.number, dates.format(d.date), d.day.name), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(R.string.expedition_journal_day, units.distance(d.recordedMeters).toString(), units.distance(d.day.lengthMeters).toString()),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (d.recordings.isEmpty()) Text(stringResource(R.string.expedition_journal_no_recording), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.recordings.forEach { r ->
                ItemRow(
                    title = r.item.name,
                    subtitle = stringResource(R.string.expedition_recording_stats, units.distance(r.item.distanceMeters).toString(), units.duration(r.item.movingTimeMillis / 1000)) +
                        " · " + placementText(r.placement),
                    e = e,
                    corrected = r.placement == Placement.CORRECTED,
                    onMove = { viewModel.move(JournalKind.RECORDING, r.item.id, it) },
                    onAutomatic = { viewModel.automatic(JournalKind.RECORDING, r.item.id) },
                    onOpen = { onOpenRecording(r.item.id) },
                )
            }
            (d.markers + d.photos).sortedBy { it.item.time }.forEach { p ->
                ItemRow(
                    title = pointTitle(p.item.kind, p.item.label),
                    subtitle = timeText(e, p.item.time) + if (p.placement == Placement.CORRECTED) " · " + placementText(p.placement) else "",
                    e = e,
                    corrected = p.placement == Placement.CORRECTED,
                    onMove = { viewModel.move(p.item.kind, p.item.id, it) },
                    onAutomatic = { viewModel.automatic(p.item.kind, p.item.id) },
                    onOpen = null,
                )
            }
        }
    }
}

/** A journal item with Open and a Move menu: a day, left out, or back to automatic. */
@Composable
private fun ItemRow(title: String, subtitle: String, e: Expedition, corrected: Boolean, onMove: (Int?) -> Unit, onAutomatic: (() -> Unit)?, onOpen: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        onOpen?.let { TextButton(onClick = it) { Text(stringResource(R.string.expedition_item_open)) } }
        Box {
            TextButton(onClick = { menu = true }) { Text(stringResource(R.string.expedition_item_move)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                e.days.forEach { d ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.expedition_day_chip, d.number)) }, onClick = { menu = false; onMove(d.number) })
                }
                DropdownMenuItem(text = { Text(stringResource(R.string.expedition_item_leave_out)) }, onClick = { menu = false; onMove(null) })
                if (corrected && onAutomatic != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.expedition_item_automatic)) }, onClick = { menu = false; onAutomatic() })
                }
            }
        }
    }
}

@Composable
private fun pointTitle(kind: JournalKind, label: String): String =
    if (kind == JournalKind.PHOTO) stringResource(R.string.expedition_photo) else stringResource(R.string.expedition_marker, label)

@Composable
private fun placementText(p: Placement): String = stringResource(
    when (p) {
        Placement.ROUTE -> R.string.expedition_placed_route
        Placement.DATE -> R.string.expedition_placed_date
        Placement.RECORDING -> R.string.expedition_placed_recording
        Placement.CORRECTED -> R.string.expedition_placed_corrected
    },
)

private fun timeText(e: Expedition, t: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(e.zone).format(t)

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
