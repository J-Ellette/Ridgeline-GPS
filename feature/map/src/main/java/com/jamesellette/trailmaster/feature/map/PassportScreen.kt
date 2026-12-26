/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.story.PassportRepository
import com.jamesellette.trailmaster.core.data.story.TrailProgressRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.AccomplishmentSource
import com.jamesellette.trailmaster.core.model.LinePassport
import com.jamesellette.trailmaster.core.model.Passport
import com.jamesellette.trailmaster.core.model.PassportReport
import com.jamesellette.trailmaster.core.model.TrailPassport
import com.jamesellette.trailmaster.core.model.YearPassport
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val PASSPORT_TAG = "screen:passport"
const val PASSPORT_UNIQUE_TAG = "passport:unique"
const val PASSPORT_EXPORT_MAP_TAG = "passport:export-map"
fun passportShareYearTag(year: Int) = "passport:share-year:$year"

/** The passport screen's state: the report (null until the first is built) and whether it's being worked out. */
data class PassportState(val report: PassportReport? = null, val working: Boolean = true)

/**
 * The Personal Trail Passport (Session E03). Pro; a lapsed subscriber still reads and exports what was worked
 * out, and new hikes are added again with Pro. Rebuilt whenever a hike is added, edited, replaced or deleted.
 */
@HiltViewModel
class PassportViewModel @Inject constructor(
    private val passport: PassportRepository,
    private val progress: TrailProgressRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    val tier: StateFlow<AccessTier> = entitlements.tier

    private val _state = MutableStateFlow(PassportState())
    val state: StateFlow<PassportState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            passport.changes().collectLatest {
                _state.value = _state.value.copy(working = true)
                runCatching { passport.refresh() }
                val report = runCatching { passport.report() }.getOrNull()
                _state.value = PassportState(report ?: _state.value.report, working = false)
            }
        }
    }

    /** The exploration map as GeoJSON: every hike's line, and each trail visited with how much was walked. */
    suspend fun explorationMap(): String = withContext(Dispatchers.Default) {
        val lines = runCatching { progress.allHikeLines() }.getOrDefault(emptyList())
        val report = _state.value.report
        buildString {
            append("""{"type":"FeatureCollection","features":[""")
            var first = true
            fun sep() { if (!first) append(','); first = false }
            for (l in lines) for (seg in l.segments) {
                if (seg.size < 2) continue
                sep()
                append("""{"type":"Feature","properties":{"kind":"hike"},"geometry":{"type":"LineString","coordinates":[""")
                seg.forEachIndexed { i, p -> if (i > 0) append(','); append('[').append(p.longitude).append(',').append(p.latitude).append(']') }
                append("]}}")
            }
            for (t in report?.visitedTrails.orEmpty()) {
                if (t.trail.samples.size < 2) continue
                sep()
                append("""{"type":"Feature","properties":{"kind":"trail","name":""").append(jsonString(t.trail.name))
                append(""","walked":""").append((t.share * 100).roundToInt()).append(""","visits":""").append(t.visits.size)
                append(""","done":""").append(t.done).append("""},"geometry":{"type":"LineString","coordinates":[""")
                t.trail.samples.forEachIndexed { i, p -> if (i > 0) append(','); append('[').append(p.longitude).append(',').append(p.latitude).append(']') }
                append("]}}")
            }
            append("]}")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PassportScreen(onBack: () -> Unit, onOpenTrail: (String) -> Unit, onYourMap: () -> Unit, viewModel: PassportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tier by viewModel.tier.collectAsStateWithLifecycle()
    val units = TrailTheme.units
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(zone)
    val labels = Passport.SummaryLabels(
        title = stringResource(R.string.passport_summary_title),
        hikes = stringResource(R.string.passport_summary_hikes),
        distance = stringResource(R.string.passport_summary_distance),
        newGround = stringResource(R.string.passport_summary_new),
        trails = stringResource(R.string.passport_summary_trails),
        summits = stringResource(R.string.passport_summary_summits),
        states = stringResource(R.string.passport_summary_states),
        parks = stringResource(R.string.passport_summary_parks),
        footer = stringResource(R.string.passport_summary_footer),
    )
    val report = state.report
    val hasRecords = report != null && (report.hikes > 0 && report.visitedTrails.isNotEmpty() || report.summits.isNotEmpty())
    Scaffold(
        modifier = Modifier.testTag(PASSPORT_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.passport_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.passport_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            if (tier != AccessTier.PRO) {
                // Pro only, but a lapsed subscriber's passport stays to read and export.
                if (!hasRecords) {
                    if (!state.working) item { ProOnlyCard(stringResource(R.string.passport_pro_title), stringResource(R.string.passport_pro_text)) }
                    else item { CircularProgressIndicator() }
                    return@LazyColumn
                }
                item { Note(stringResource(R.string.passport_lapsed)) }
            }
            if (report == null) {
                item { Column { CircularProgressIndicator(); Note(stringResource(R.string.passport_working)) } }
                return@LazyColumn
            }
            if (state.working) item { Note(stringResource(R.string.passport_working)) }
            if (report.hikes == 0) {
                item { Text(stringResource(R.string.passport_empty)) }
                return@LazyColumn
            }
            item {
                Column(Modifier.testTag(PASSPORT_UNIQUE_TAG)) {
                    Text(stringResource(R.string.passport_unique), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(units.distance(report.uniqueMeters).toString(), style = MaterialTheme.typography.headlineMedium)
                    Note(stringResource(R.string.passport_unique_hint))
                    if (report.uncertainMeters >= 10) Note(stringResource(R.string.passport_uncertain, units.distance(report.uncertainMeters).toString()))
                }
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    PassportFigure(stringResource(R.string.passport_hikes), "${report.hikes}", stringResource(R.string.passport_hikes_split, report.recordedHikes, report.importedHikes))
                    PassportFigure(stringResource(R.string.passport_trails_visited), "${report.trails.count { it.visits.isNotEmpty() }}")
                    PassportFigure(stringResource(R.string.passport_trails_done), "${report.trails.count { it.done }}")
                    PassportFigure(stringResource(R.string.passport_summits), "${report.summits.size}")
                }
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    OutlinedButton(onClick = onYourMap) { Text(stringResource(R.string.passport_your_map)) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val json = viewModel.explorationMap()
                                val file = withContext(Dispatchers.IO) {
                                    File(context.cacheDir, "exports").apply { mkdirs() }.resolve("exploration-map.geojson").also { it.writeText(json) }
                                }
                                shareFile(context, file, "application/geo+json")
                            }
                        },
                        modifier = Modifier.testTag(PASSPORT_EXPORT_MAP_TAG),
                    ) { Text(stringResource(R.string.passport_export_map)) }
                }
            }
            if (report.years.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_years)) }
                items(report.years.sortedByDescending { it.year }, key = { "y${it.year}" }) { y ->
                    YearRow(y, onShare = { shareText(context, Passport.summaryText(y, units, labels)) })
                }
            }
            if (report.states.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_states)) }
                items(report.states, key = { "s${it.code}" }) { a ->
                    Column {
                        Text(a.name, style = MaterialTheme.typography.bodyLarge)
                        Note(stringResource(R.string.passport_area_row, a.trailsVisited, a.trailsTotal, a.trailsDone, units.distance(a.uniqueMeters).toString()))
                        a.firstVisit?.let { Note(stringResource(R.string.passport_area_first, dates.format(it))) }
                    }
                }
            }
            if (report.parks.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_parks)) }
                items(report.parks, key = { "p${it.code}" }) { a ->
                    Column {
                        Text(a.name, style = MaterialTheme.typography.bodyLarge)
                        Note(stringResource(R.string.passport_park_row, a.trailsVisited, a.trailsDone, units.distance(a.uniqueMeters).toString()))
                        a.firstVisit?.let { Note(stringResource(R.string.passport_area_first, dates.format(it))) }
                    }
                }
            }
            if (report.scenicTrails.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_scenic)) }
                items(report.scenicTrails, key = { "n${it.id}" }) { LineRow(it) }
            }
            if (report.journeys.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_journeys)) }
                items(report.journeys, key = { "j${it.id}" }) { LineRow(it) }
            }
            if (report.summits.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_summits)) }
                items(report.summits, key = { "m${it.poi.id}" }) { s ->
                    Column {
                        Text(s.poi.name, style = MaterialTheme.typography.bodyLarge)
                        val first = s.first?.let { stringResource(R.string.passport_summit_row, dates.format(it.at)) }.orEmpty()
                        Note(listOf(first, pluralStringResource(R.plurals.passport_summit_times, s.visits.size, s.visits.size)).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }
            }
            val trails = report.visitedTrails
            if (trails.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.passport_trails)) }
                items(trails, key = { "t${it.trail.id}" }) { t -> TrailRow(t, dates, onOpenTrail) }
            }
            item { Note(stringResource(R.string.passport_private), Modifier.padding(top = Spacing.m)) }
        }
    }
}

@Composable
private fun YearRow(y: YearPassport, onShare: () -> Unit) {
    val units = TrailTheme.units
    Column {
        Text("${y.year}", style = MaterialTheme.typography.titleMedium)
        Note(stringResource(R.string.passport_year_row, y.hikes, units.distance(y.distanceMeters).toString(), units.distance(y.newTrailMeters).toString()))
        Note(stringResource(R.string.passport_year_detail, y.trailsFirstVisited, y.repeatVisits, y.trailsDone, y.summitsFirst))
        TextButton(onClick = onShare, modifier = Modifier.testTag(passportShareYearTag(y.year))) { Text(stringResource(R.string.passport_share_year, y.year)) }
    }
}

@Composable
private fun LineRow(line: LinePassport) {
    val units = TrailTheme.units
    Column {
        Text(line.name, style = MaterialTheme.typography.bodyLarge)
        Note(stringResource(R.string.passport_line_row, units.distance(line.progress.walkedMeters).toString(), units.distance(line.progress.totalMeters).toString(), (line.progress.share * 100).roundToInt()))
    }
}

@Composable
private fun TrailRow(t: TrailPassport, dates: DateTimeFormatter, onOpenTrail: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onOpenTrail(t.trail.id) }.padding(vertical = Spacing.xs)) {
        Text(t.trail.name.ifBlank { stringResource(R.string.passport_unnamed) }, style = MaterialTheme.typography.bodyLarge)
        val parts = buildList {
            t.firstVisit?.let { add(stringResource(R.string.passport_trail_row, (t.share * 100).roundToInt(), dates.format(it.at))) }
            if (t.visits.isNotEmpty()) add(pluralStringResource(R.plurals.passport_visits, t.visits.size, t.visits.size))
            t.source?.let { add(sourceLabel(it)) }
        }
        Note(parts.joinToString(" · "))
        if (t.ambiguousShare >= 0.05) Note(stringResource(R.string.passport_ambiguous, (t.ambiguousShare * 100).roundToInt()))
        if (t.rerouted) Note(stringResource(R.string.passport_rerouted))
    }
}

@Composable
private fun sourceLabel(source: AccomplishmentSource): String = stringResource(
    when (source) {
        AccomplishmentSource.RECORDED -> R.string.passport_source_recorded
        AccomplishmentSource.IMPORTED -> R.string.passport_source_imported
        AccomplishmentSource.MANUAL -> R.string.passport_source_manual
    },
)

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.m).semantics { heading() })
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

@Composable
private fun PassportFigure(label: String, value: String, detail: String? = null) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
        detail?.let { Note(it) }
    }
}

/** Shares the annual summary as plain text. */
private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.export_failed, Toast.LENGTH_SHORT).show()
    }
}

