/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.WaterAnalysis
import com.jamesellette.trailmaster.core.model.WaterEndpoint
import com.jamesellette.trailmaster.core.model.WaterGap
import com.jamesellette.trailmaster.core.model.WaterIntelligence
import com.jamesellette.trailmaster.core.model.WaterKind
import com.jamesellette.trailmaster.core.model.WaterReport
import com.jamesellette.trailmaster.core.model.WaterReports
import com.jamesellette.trailmaster.core.model.WaterRoute
import com.jamesellette.trailmaster.core.model.WaterStage
import com.jamesellette.trailmaster.core.model.WaterStatus
import com.jamesellette.trailmaster.core.model.WaterStop
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val WATER_INTELLIGENCE_TAG = "water_intelligence"

data class WaterIntelligenceData(
    val route: WaterRoute,
    val pois: List<Poi> = emptyList(),
    val reports: List<WaterReport> = emptyList(),
    val gauges: Map<String, GaugeReading> = emptyMap(),
)

data class WaterIntelligenceUiState(
    val data: WaterIntelligenceData? = null,
    val refreshingReports: Boolean = false,
    val reportError: Boolean = false,
    val refreshingGauges: Set<String> = emptySet(),
    val gaugeErrors: Set<String> = emptySet(),
    val gaugeEmpty: Set<String> = emptySet(),
    val dataError: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WaterIntelligenceViewModel @Inject constructor(
    private val pois: PoiRepository,
    private val reports: WaterReportRepository,
    entitlements: EntitlementRepository,
    private val clock: Clock,
) : ViewModel() {
    val tier = entitlements.tier
    val reportsAvailable = reports.available
    private val _state = MutableStateFlow(WaterIntelligenceUiState())
    val state: StateFlow<WaterIntelligenceUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var route: WaterRoute? = null

    fun now(): Instant = clock.instant()

    fun load(route: WaterRoute) {
        if (this.route == route) return
        this.route = route
        job?.cancel()
        _state.value = WaterIntelligenceUiState()
        job = viewModelScope.launch {
            try {
                val boxes = withContext(Dispatchers.Default) { WaterIntelligence.boxes(route) }
                if (boxes.isEmpty()) {
                    _state.value = WaterIntelligenceUiState(WaterIntelligenceData(route))
                    return@launch
                }
                val poiFlows = boxes.map { b -> pois.poisInArea(b, WaterReports.SOURCES + PoiCategory.STREAM_CROSSING, limit = 20_000) }
                val reportFlows = boxes.map { reports.reports(it) }
                val allPois = combine(poiFlows) { lists -> lists.flatMap { it }.distinctBy { it.id } }
                val allReports = combine(reportFlows) { lists -> lists.flatMap { it }.distinctBy { it.id } }
                combine(allPois, allReports) { p, r -> p to r }.flatMapLatest { (p, r) ->
                    val crossings = withContext(Dispatchers.Default) { WaterIntelligence.nearCrossings(route, p) }
                    val gaugeFlows = crossings.map { crossing -> pois.observeGauge(crossing.id).map { crossing.id to it } }
                    val gauges = if (gaugeFlows.isEmpty()) flowOf(emptyMap()) else combine(gaugeFlows) { values ->
                        values.mapNotNull { (id, reading) -> reading?.let { id to it } }.toMap()
                    }
                    gauges.map { WaterIntelligenceData(route, p, r, it) }
                }.collect { data -> _state.update { it.copy(data = data) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(dataError = true) }
            }
        }
    }

    fun retry() {
        val current = route ?: return
        route = null
        load(current)
    }

    fun refreshReports() {
        val route = route ?: return
        if (!reportsAvailable || _state.value.refreshingReports) return
        _state.update { it.copy(refreshingReports = true, reportError = false) }
        viewModelScope.launch {
            try {
                for (box in withContext(Dispatchers.Default) { WaterIntelligence.boxes(route) }) reports.refreshArea(box)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(reportError = true) }
            } finally {
                _state.update { it.copy(refreshingReports = false) }
            }
        }
    }

    fun refreshGauge(poi: Poi) {
        if (poi.id in _state.value.refreshingGauges) return
        _state.update { it.copy(refreshingGauges = it.refreshingGauges + poi.id, gaugeErrors = it.gaugeErrors - poi.id, gaugeEmpty = it.gaugeEmpty - poi.id) }
        viewModelScope.launch {
            try {
                if (!pois.refreshGauge(poi)) _state.update { it.copy(gaugeEmpty = it.gaugeEmpty + poi.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(gaugeErrors = it.gaugeErrors + poi.id) }
            } finally {
                _state.update { it.copy(refreshingGauges = it.refreshingGauges - poi.id) }
            }
        }
    }
}

@Composable
fun WaterIntelligenceCard(
    route: WaterRoute,
    modifier: Modifier = Modifier,
    profile: ElevationProfile? = null,
    stages: List<WaterStage> = emptyList(),
    viewModel: WaterIntelligenceViewModel = hiltViewModel(),
) {
    if (route.parts.isEmpty() || (route.hasGeometry && route.lengthMeters <= 0)) return
    val tier by viewModel.tier.collectAsStateWithLifecycle()
    if (tier != AccessTier.PRO) {
        ProOnlyCard(stringResource(R.string.water_intelligence_title), stringResource(R.string.water_intelligence_pro), modifier)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val now = viewModel.now()
    LaunchedEffect(route) { if (route.hasGeometry) viewModel.load(route) }
    val data = state.data?.takeIf { it.route == route }
    val analysisState = remember { mutableStateOf<Pair<WaterRoute, WaterAnalysis>?>(null) }
    LaunchedEffect(route, data, profile, stages, today) {
        if (data != null) {
            val result = withContext(Dispatchers.Default) { WaterIntelligence.analyze(route, data.pois, data.reports, data.gauges, profile, stages, now) }
            analysisState.value = route to result
        }
    }
    val analysis = analysisState.value?.takeIf { it.first == route }?.second
    Card(modifier.fillMaxWidth().testTag(WATER_INTELLIGENCE_TAG), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.water_intelligence_title), style = MaterialTheme.typography.titleMedium)
            if (!route.hasGeometry) {
                Text(stringResource(R.string.water_intelligence_no_geometry), style = MaterialTheme.typography.bodyMedium)
            } else if (state.dataError) {
                Text(stringResource(R.string.water_intelligence_data_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = viewModel::retry) { Text(stringResource(R.string.water_intelligence_retry)) }
            } else if (analysis == null) {
                Text(stringResource(R.string.water_intelligence_loading), style = MaterialTheme.typography.bodyMedium)
            } else {
                WaterAnalysisUi(analysis, state, viewModel, profile != null, now)
            }
            if (viewModel.reportsAvailable && route.hasGeometry && !state.dataError) {
                TextButton(onClick = viewModel::refreshReports, enabled = !state.refreshingReports) {
                    Text(stringResource(if (state.refreshingReports) R.string.water_intelligence_refreshing else R.string.water_intelligence_refresh))
                }
            } else if (!viewModel.reportsAvailable && route.hasGeometry) {
                Text(stringResource(R.string.water_intelligence_reports_unavailable), style = MaterialTheme.typography.bodySmall)
            }
            if (state.reportError) Text(stringResource(R.string.water_intelligence_report_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.water_intelligence_disclaimer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun WaterAnalysisUi(analysis: WaterAnalysis, state: WaterIntelligenceUiState, viewModel: WaterIntelligenceViewModel, hasProfile: Boolean, now: Instant) {
    if (!analysis.hasMappedSources) {
        Text(stringResource(R.string.water_intelligence_no_sources), style = MaterialTheme.typography.bodyMedium)
    } else {
        Text(stringResource(R.string.water_intelligence_mapped, analysis.stops.map { it.poi.id }.distinct().size), style = MaterialTheme.typography.bodySmall)
        analysis.longest?.let { gap ->
            Text(stringResource(R.string.water_intelligence_longest), style = MaterialTheme.typography.titleSmall)
            GapText(gap, analysis.lengthMeters)
        }
        if (!hasProfile) Text(stringResource(R.string.water_intelligence_no_profile), style = MaterialTheme.typography.bodySmall)
        if (analysis.stages.isNotEmpty()) {
            Text(stringResource(R.string.water_intelligence_stages), style = MaterialTheme.typography.titleSmall)
            analysis.stages.forEach { stage ->
                Text(stage.stage.name, style = MaterialTheme.typography.titleSmall)
                stage.longest?.let { GapText(it, analysis.lengthMeters) }
                    ?: Text(stringResource(R.string.water_intelligence_stage_no_sources), style = MaterialTheme.typography.bodySmall)
                if (stage.longest != null && !stage.hasMappedSources) Text(stringResource(R.string.water_intelligence_stage_no_sources), style = MaterialTheme.typography.bodySmall)
            }
        }
        var allGaps by remember(analysis) { mutableStateOf(false) }
        if (analysis.gaps.size > 1) {
            TextButton(onClick = { allGaps = !allGaps }) {
                Text(stringResource(if (allGaps) R.string.water_intelligence_hide_gaps else R.string.water_intelligence_show_gaps, analysis.gaps.size))
            }
            if (allGaps) analysis.gaps.forEach { GapText(it, analysis.lengthMeters) }
        }
    }
    if (analysis.stops.isNotEmpty()) {
        Text(stringResource(R.string.water_intelligence_stops), style = MaterialTheme.typography.titleSmall)
        var allStops by remember(analysis) { mutableStateOf(false) }
        val stops = if (allStops) analysis.stops else analysis.stops.take(8)
        stops.forEach { StopText(it, now) }
        if (analysis.stops.size > stops.size || allStops) {
            TextButton(onClick = { allStops = !allStops }) {
                Text(stringResource(if (allStops) R.string.water_intelligence_hide_stops else R.string.water_intelligence_show_stops, analysis.stops.size))
            }
        }
    }
    if (analysis.crossings.isNotEmpty()) {
        Text(stringResource(R.string.water_intelligence_crossings), style = MaterialTheme.typography.titleSmall)
        var allCrossings by remember(analysis) { mutableStateOf(false) }
        val crossings = if (allCrossings) analysis.crossings else analysis.crossings.take(6)
        crossings.forEach { crossing ->
            StopText(crossing, now)
            TextButton(onClick = { viewModel.refreshGauge(crossing.poi) }, enabled = crossing.poi.id !in state.refreshingGauges) {
                Text(stringResource(when {
                    crossing.poi.id in state.refreshingGauges -> R.string.water_intelligence_refreshing
                    crossing.gauge == null -> R.string.water_intelligence_gauge_refresh
                    else -> R.string.water_intelligence_gauge_update
                }))
            }
            if (crossing.poi.id in state.gaugeErrors) Text(stringResource(R.string.water_intelligence_gauge_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (crossing.poi.id in state.gaugeEmpty) Text(stringResource(R.string.water_intelligence_gauge_empty), style = MaterialTheme.typography.bodySmall)
        }
        if (analysis.crossings.size > crossings.size || allCrossings) {
            TextButton(onClick = { allCrossings = !allCrossings }) {
                Text(stringResource(if (allCrossings) R.string.water_intelligence_hide_crossings else R.string.water_intelligence_show_crossings, analysis.crossings.size))
            }
        }
    }
}

@Composable
private fun GapText(gap: WaterGap, length: Double) {
    val units = TrailTheme.units
    val climb = gap.ascentMeters?.let { stringResource(R.string.water_intelligence_climb, units.elevation(it).toString()) }
        ?: stringResource(R.string.water_intelligence_climb_unknown)
    Text(
        stringResource(R.string.water_intelligence_gap, endpoint(gap.from, length), endpoint(gap.to, length), units.distance(gap.distanceMeters).toString(), climb),
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun endpoint(endpoint: WaterEndpoint, length: Double): String {
    val units = TrailTheme.units
    val name = endpoint.name ?: when (endpoint.kind) {
        WaterKind.TAP -> stringResource(R.string.water_intelligence_tap)
        WaterKind.SPRING -> stringResource(R.string.water_intelligence_spring)
        else -> when {
            endpoint.alongMeters <= 0.01 -> stringResource(R.string.water_intelligence_start)
            endpoint.alongMeters >= length - 0.01 -> stringResource(R.string.water_intelligence_finish)
            else -> stringResource(R.string.water_intelligence_boundary)
        }
    }
    return stringResource(R.string.water_intelligence_endpoint, name, units.distance(endpoint.alongMeters).toString())
}

@Composable
private fun StopText(stop: WaterStop, now: Instant) {
    val units = TrailTheme.units
    val name = stop.poi.name.takeIf { it.isNotBlank() } ?: stringResource(when (stop.kind) {
        WaterKind.TAP -> R.string.water_intelligence_tap
        WaterKind.SPRING -> R.string.water_intelligence_spring
        WaterKind.CROSSING -> R.string.water_intelligence_crossing
        WaterKind.GAUGE -> R.string.water_intelligence_crossing
    })
    val type = stringResource(when (stop.kind) {
        WaterKind.TAP -> R.string.water_intelligence_tap
        WaterKind.SPRING -> R.string.water_intelligence_spring
        WaterKind.CROSSING -> R.string.water_intelligence_crossing
        WaterKind.GAUGE -> R.string.water_intelligence_crossing_gauge
    })
    Text(stringResource(R.string.water_intelligence_stop, name, type, units.distance(stop.alongMeters).toString(), units.distance(stop.offMeters).toString()), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.water_intelligence_map_date, date(stop.poi.updatedAt)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    stop.poi.seasonalNotes?.takeIf { it.isNotBlank() }?.let {
        Text(stringResource(R.string.water_intelligence_mapped_seasonal, it), style = MaterialTheme.typography.bodySmall)
    }
    if (stop.kind == WaterKind.TAP || stop.kind == WaterKind.SPRING) {
        val latest = stop.reports.firstOrNull()
        if (latest == null) {
            Text(stringResource(R.string.water_intelligence_no_reports), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(stringResource(R.string.water_intelligence_report, stringResource(when (latest.status) {
                WaterStatus.FLOWING -> R.string.water_intelligence_flowing
                WaterStatus.LOW -> R.string.water_intelligence_low
                WaterStatus.DRY -> R.string.water_intelligence_dry
            }), observed(latest.observedAt, now)), style = MaterialTheme.typography.bodySmall)
            if (stop.reports.size > 1) {
                Text(stringResource(R.string.water_intelligence_recent, stop.reports.count { it.status == WaterStatus.DRY }, stop.reports.count { it.status == WaterStatus.FLOWING }, stop.reports.count { it.status == WaterStatus.LOW }), style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(stringResource(R.string.water_intelligence_no_seasonal), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        val gauge = stop.gauge
        if (gauge == null) {
            Text(stringResource(R.string.water_intelligence_no_gauge), style = MaterialTheme.typography.bodySmall)
        } else {
            val flow = gauge.dischargeCfs?.let { stringResource(R.string.water_intelligence_gauge_flow, it) }
            val height = gauge.gaugeHeightFeet?.let { stringResource(R.string.water_intelligence_gauge_height, it) }
            Text(stringResource(R.string.water_intelligence_gauge_reading, gauge.siteName, listOfNotNull(flow, height).joinToString(" · ").ifBlank { stringResource(R.string.water_intelligence_gauge_no_value) }, observed(gauge.observedAt, now)), style = MaterialTheme.typography.bodySmall)
            if (gauge.isStale(now)) Text(stringResource(R.string.water_intelligence_gauge_stale), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun date(at: Instant): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(at)

@Composable
private fun observed(at: Instant, now: Instant): String {
    val days = java.time.Duration.between(at, now).toDays().coerceAtLeast(0)
    val age = if (days == 0L) stringResource(R.string.water_intelligence_today) else stringResource(R.string.water_intelligence_days_ago, days)
    return stringResource(R.string.water_intelligence_observed, date(at), age)
}
