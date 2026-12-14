/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.data.hazards.ParkAlertsRepository
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.model.ConditionSource
import com.jamesellette.trailmaster.core.model.ConditionsSummary
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HazardNear
import com.jamesellette.trailmaster.core.model.ParkAlerts
import com.jamesellette.trailmaster.core.model.RouteComparison
import com.jamesellette.trailmaster.core.model.RouteConditions
import com.jamesellette.trailmaster.core.model.SummaryLine
import com.jamesellette.trailmaster.core.model.WaterNear
import com.jamesellette.trailmaster.core.model.WeatherReport
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject

const val SUMMARY_CARD_TAG = "conditions_summary"

/** Where the summary card gets what the app already knows. */
@HiltViewModel
class ConditionsSummaryViewModel @Inject constructor(
    val hazards: HazardsRepository,
    val weather: WeatherRepository,
    val parks: ParkAlertsRepository,
    private val hazardStore: com.jamesellette.trailmaster.core.data.repository.HazardRepository,
    private val hazardReports: com.jamesellette.trailmaster.core.integration.locator.HazardReportRepository,
    private val waterReports: com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository,
    private val pois: com.jamesellette.trailmaster.core.data.repository.PoiRepository,
) : ViewModel() {
    /** Hiker reports along [line] (for pages that don't already list them), read from the server once. */
    fun along(line: List<GeoPoint>): kotlinx.coroutines.flow.Flow<Pair<List<HazardNear>, List<WaterNear>>> {
        val box = com.jamesellette.trailmaster.core.model.BoundingBox.of(line) ?: return kotlinx.coroutines.flow.flowOf(emptyList<HazardNear>() to emptyList())
        val pad = 0.004
        val area = com.jamesellette.trailmaster.core.model.BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad)
        viewModelScope.launch {
            runCatching { hazardReports.refreshArea(area) }
            runCatching { waterReports.refreshArea(area) }
        }
        return kotlinx.coroutines.flow.combine(
            hazardStore.activeHazards(area),
            pois.poisInArea(area, com.jamesellette.trailmaster.core.model.WaterReports.SOURCES),
            waterReports.reports(area),
        ) { hazards, sources, water ->
            val now = Instant.now()
            val near = com.jamesellette.trailmaster.core.model.HazardReports.along(line, hazards, now)
            val latest = com.jamesellette.trailmaster.core.model.WaterReports.latest(sources, water, now)
            val waterNear = sources.mapNotNull { poi ->
                val report = latest[poi.id] ?: return@mapNotNull null
                val at = com.jamesellette.trailmaster.core.model.alongLine(line, poi.point)?.takeIf { it.offMeters <= 300.0 } ?: return@mapNotNull null
                WaterNear(poi, at.alongMeters, report)
            }.sortedBy { it.alongMeters }
            near to waterNear
        }
    }
}

/** The summary card for a page that doesn't list hazards and water itself (routes, hikes). */
@Composable
fun ConditionsSummaryCard(line: List<GeoPoint>, onDetail: (SummaryDetail) -> Unit, modifier: Modifier = Modifier, viewModel: ConditionsSummaryViewModel = hiltViewModel()) {
    if (line.size < 2) return
    val along by remember(line) { viewModel.along(line) }.collectAsState(initial = emptyList<HazardNear>() to emptyList())
    ConditionsSummaryCard(line, false, along.first, along.second, onDetail, modifier, viewModel)
}

/** What a tapped summary line leads to. */
sealed interface SummaryDetail {
    data class Hazard(val id: String) : SummaryDetail
    /** The fire, snow and water card below. */
    data object Conditions : SummaryDetail
    /** The weather card below. */
    data object Weather : SummaryDetail
    data class Link(val url: String) : SummaryDetail
}

/**
 * The trail conditions summary (Session 23F): one card near the top of trail and route pages that sums up
 * hazards, water, snow, fire, weather alerts and (in national parks) park alerts. Each line names its source
 * and age; tapping one opens its details. Nothing checked says "none reported", never "none".
 */
@Composable
fun ConditionsSummaryCard(
    line: List<GeoPoint>,
    inNationalPark: Boolean,
    hazardsAlong: List<HazardNear>,
    waterAlong: List<WaterNear>,
    onDetail: (SummaryDetail) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConditionsSummaryViewModel = hiltViewModel(),
) {
    if (line.isEmpty()) return
    val start = line.first()
    val hazardChanges by viewModel.hazards.changes.collectAsState()
    val weatherChanges by viewModel.weather.changes.collectAsState()
    var conditions by remember(line) { mutableStateOf<RouteConditions?>(null) }
    var weather by remember(line) { mutableStateOf<WeatherReport?>(null) }
    var park by remember(line) { mutableStateOf<ParkAlerts?>(null) }
    LaunchedEffect(line, hazardChanges) { conditions = runCatching { viewModel.hazards.conditions(line) }.getOrNull() }
    LaunchedEffect(line, weatherChanges) { weather = runCatching { viewModel.weather.cached(start) }.getOrNull() }
    LaunchedEffect(line, inNationalPark) {
        if (!inNationalPark) return@LaunchedEffect
        park = viewModel.parks.saved(start)
        park = runCatching { viewModel.parks.refresh(start) }.getOrNull() ?: park
    }
    val now = rememberNow()
    val lines = remember(now, hazardsAlong, waterAlong, conditions, weather, park) {
        ConditionsSummary.of(now, hazardsAlong, waterAlong, conditions, weather?.alerts, weather?.alertsCheckedAt, park)
    }
    Card(
        modifier = modifier.fillMaxWidth().testTag(SUMMARY_CARD_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.summary_title), style = MaterialTheme.typography.titleMedium)
            lines.forEach { l -> SummaryRow(l, now, onDetail) }
            Text(stringResource(R.string.summary_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One line of the summary, in words, with its source and age (public for Compare routes, Session 23H). */
@Composable
fun SummaryRow(line: SummaryLine, now: Instant, onDetail: (SummaryDetail) -> Unit) {
    val units = TrailTheme.units
    val uri = LocalUriHandler.current
    val text: String
    var warn = false
    var detail: SummaryDetail? = null
    when (line) {
        is SummaryLine.Closures -> {
            warn = true
            val parts = line.hazards.map { stringResource(R.string.summary_closure_hiker) } + line.park.map { it.title }
            text = stringResource(R.string.summary_closures, parts.distinct().joinToString("; "))
            detail = line.hazards.firstOrNull()?.let { SummaryDetail.Hazard(it.id) } ?: line.park.firstNotNullOfOrNull { it.url }?.let { SummaryDetail.Link(it) }
        }
        is SummaryLine.NoClosuresReported -> text = stringResource(if (line.parkChecked) R.string.summary_no_closures_park else R.string.summary_no_closures)
        is SummaryLine.Reported -> {
            warn = true
            val counts = line.counts.entries.map { (type, n) -> pluralStringResource(R.plurals.summary_hazard_count, n, n, stringResource(hazardLabel(type)).lowercase()) }.joinToString(", ")
            val older = if (line.older > 0) pluralStringResource(R.plurals.summary_older, line.older, line.older) else ""
            text = stringResource(R.string.summary_reported, counts) + older
            detail = SummaryDetail.Hazard(line.firstId)
        }
        is SummaryLine.NoneReported -> text = stringResource(R.string.summary_none_reported, line.days)
        is SummaryLine.Water -> {
            warn = line.dry.isNotEmpty()
            val parts = buildList {
                if (line.dry.isNotEmpty()) add(stringResource(R.string.summary_water_dry, names(line.dry)))
                if (line.low.isNotEmpty()) add(stringResource(R.string.summary_water_low, names(line.low)))
                if (line.flowing.isNotEmpty()) add(stringResource(R.string.summary_water_flowing, names(line.flowing)))
            }
            text = parts.joinToString("; ")
        }
        is SummaryLine.Snow -> {
            warn = true
            val lowest = line.lowestFeet
            text = if (lowest != null) {
                stringResource(R.string.summary_snow_from, units.elevation(lowest / 3.28084).toString(), line.deepestInches.toInt())
            } else {
                stringResource(R.string.summary_snow, line.deepestInches.toInt())
            }
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.SnowAlong -> {
            val on = line.snow
            warn = RouteComparison.warns(line)
            text = if (on.snowFree) {
                stringResource(R.string.summary_snow_along_free)
            } else {
                stringResource(
                    R.string.summary_snow_along,
                    units.distance(on.snowMeters).toString(),
                    units.distance(on.lengthMeters).toString(),
                    on.deepestInches,
                    units.distance(on.deepestAlongMeters ?: 0.0).toString(),
                )
            }
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.NoSnow -> {
            text = pluralStringResource(R.plurals.summary_no_snow, line.stations, line.stations)
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.Burns -> {
            val year = java.time.LocalDate.now().year
            val longest = line.burns.crossings.first()
            warn = line.burns.recent(year).isNotEmpty()
            val miles = units.distance(longest.meters).toString()
            val first = if (longest.burn.name.isBlank()) {
                stringResource(R.string.summary_burn_unnamed, longest.burn.year, miles)
            } else {
                stringResource(R.string.summary_burn, longest.burn.year, longest.burn.name, miles)
            }
            val others = line.burns.crossings.size - 1
            text = first + (if (others > 0) " " + pluralStringResource(R.plurals.summary_burns_more, others, others) else "") +
                " " + stringResource(R.string.summary_burn_means)
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.Fire -> {
            warn = line.distanceMeters <= RouteConditions.FIRE_WARN_METERS
            text = if (line.distanceMeters < 1.0) stringResource(R.string.summary_fire_on, line.name)
            else stringResource(R.string.summary_fire_near, line.name, units.distance(line.distanceMeters).toString())
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.NoFire -> {
            text = stringResource(R.string.summary_no_fire, units.distance(line.withinMeters).toString())
            detail = SummaryDetail.Conditions
        }
        is SummaryLine.WeatherAlerts -> {
            warn = true
            text = stringResource(R.string.summary_weather_alerts, line.titles.joinToString(", "))
            detail = SummaryDetail.Weather
        }
        is SummaryLine.NoWeatherAlerts -> {
            text = stringResource(R.string.summary_no_weather_alerts)
            detail = SummaryDetail.Weather
        }
        is SummaryLine.ParkWarnings -> {
            warn = true
            text = stringResource(R.string.summary_park_alerts, line.parkName, line.alerts.joinToString("; ") { it.title })
            detail = line.alerts.firstNotNullOfOrNull { it.url }?.let { SummaryDetail.Link(it) }
        }
        is SummaryLine.NoParkAlerts -> text = stringResource(R.string.summary_no_park_alerts, line.parkName)
    }
    val source = stringResource(sourceLabel(line.source)) + (line.at?.let { " · " + ago(it, now) } ?: "")
    Column(
        Modifier.fillMaxWidth().let { m ->
            val d = detail ?: return@let m
            m.clickable { if (d is SummaryDetail.Link) uri.openUri(d.url) else onDetail(d) }
        },
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (warn) FontWeight.SemiBold else null,
            color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun names(items: List<WaterNear>): String {
    val shown = items.take(2).map { it.poi.name.ifBlank { stringResource(it.poi.category.label) } }
    val more = items.size - shown.size
    return shown.joinToString(", ") + if (more > 0) pluralStringResource(R.plurals.summary_more, more, more) else ""
}

private fun sourceLabel(s: ConditionSource) = when (s) {
    ConditionSource.HIKERS -> R.string.summary_source_hikers
    ConditionSource.NPS -> R.string.summary_source_nps
    ConditionSource.NWS -> R.string.summary_source_nws
    ConditionSource.SNOTEL -> R.string.summary_source_snotel
    ConditionSource.SNODAS -> R.string.summary_source_snodas
    ConditionSource.NIFC -> R.string.summary_source_nifc
    ConditionSource.MTBS -> R.string.summary_source_mtbs
}
