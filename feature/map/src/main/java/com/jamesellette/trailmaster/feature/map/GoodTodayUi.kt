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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.data.hazards.ParkAlertsRepository
import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.integration.locator.HazardReportRepository
import com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.ConditionsSummary
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GoodToday
import com.jamesellette.trailmaster.core.model.HazardNear
import com.jamesellette.trailmaster.core.model.HazardReports
import com.jamesellette.trailmaster.core.model.ReasonTone
import com.jamesellette.trailmaster.core.model.SummaryLine
import com.jamesellette.trailmaster.core.model.TodayCheck
import com.jamesellette.trailmaster.core.model.TodayReason
import com.jamesellette.trailmaster.core.model.TodayVerdict
import com.jamesellette.trailmaster.core.model.WaterNear
import com.jamesellette.trailmaster.core.model.WaterReports
import com.jamesellette.trailmaster.core.model.alongLine
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

const val GOOD_TODAY_CARD_TAG = "good_today"
const val PRO_ONLY_TAG = "pro_only"

/**
 * Works out "Good today" for a line (Session 23H) from what's saved on the phone: the conditions summary's
 * feeds, hiker reports along it, the forecast and the air. With [refresh], first fetches what's out of date
 * (the line's fire, snow and air, its forecast, and the hiker reports near it), as far as the signal allows.
 */
@Singleton
class TodayChecks @Inject constructor(
    private val hazards: HazardsRepository,
    private val weather: WeatherRepository,
    private val parks: ParkAlertsRepository,
    private val hazardStore: HazardRepository,
    private val hazardReports: HazardReportRepository,
    private val waterReports: WaterReportRepository,
    private val pois: PoiRepository,
    private val tides: com.jamesellette.trailmaster.core.data.hazards.TideRepository,
    private val clock: Clock,
) {
    suspend fun check(
        line: List<GeoPoint>,
        difficulty: Difficulty?,
        hardest: Difficulty?,
        highestMeters: Double? = null,
        inNationalPark: Boolean = false,
        refresh: Boolean = false,
        /** A trail's other pieces, for its tide-limited sections (Session D01). */
        branches: List<List<GeoPoint>> = emptyList(),
        /** An overnight trip: a campfire ban is worth a note (Session X6). */
        overnight: Boolean = false,
    ): TodayCheck? {
        if (line.size < 2) return null
        val area = area(line) ?: return null
        if (refresh) {
            runCatching { hazards.refresh(line) }
            runCatching { weather.refreshIfOlder(line) }
            runCatching { hazardReports.refreshArea(area) }
            runCatching { waterReports.refreshArea(area) }
        }
        val saved = saved(line, inNationalPark) ?: return null
        val report = saved.weather
        val zone = report?.timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        if (refresh) runCatching { tides.refresh() }
        // Session D01: each tide-limited section on the line, with today's daylight windows at its station.
        val sectionTides = runCatching {
            val stations = tides.stations()
            val today = clock.instant().atZone(zone).toLocalDate()
            if (stations == null) {
                tides.refreshInBackground()
                emptyList()
            } else {
                com.jamesellette.trailmaster.core.model.TideSections.onParts(tides.sections, listOf(line) + branches)
                    .mapNotNull { com.jamesellette.trailmaster.core.model.TideSections.day(stations, it.section, today) }
            }
        }.getOrDefault(emptyList())
        return GoodToday.of(clock.instant(), zone, saved.summary, saved.conditions, report, difficulty, hardest, highestMeters, sectionTides, overnight)
    }

    /** What's saved about a line, with no fetching: the conditions summary (23F) and what it was made from. */
    data class Saved(
        val summary: List<SummaryLine>,
        val conditions: com.jamesellette.trailmaster.core.model.RouteConditions?,
        val weather: com.jamesellette.trailmaster.core.model.WeatherReport?,
    )

    suspend fun saved(line: List<GeoPoint>, inNationalPark: Boolean = false): Saved? {
        if (line.size < 2) return null
        val start = line.first()
        val area = area(line) ?: return null
        val now = clock.instant()
        val near: List<HazardNear> = runCatching { HazardReports.along(line, hazardStore.activeHazards(area).first(), now) }.getOrDefault(emptyList())
        val water: List<WaterNear> = runCatching {
            val sources = pois.poisInArea(area, WaterReports.SOURCES).first()
            val latest = WaterReports.latest(sources, waterReports.reports(area).first(), now)
            sources.mapNotNull { poi ->
                val report = latest[poi.id] ?: return@mapNotNull null
                val at = alongLine(line, poi.point)?.takeIf { it.offMeters <= 300.0 } ?: return@mapNotNull null
                WaterNear(poi, at.alongMeters, report)
            }
        }.getOrDefault(emptyList())
        val conditions = runCatching { hazards.conditions(line) }.getOrNull()
        val report = runCatching { weather.cached(start) }.getOrNull()
        val park = if (inNationalPark) runCatching { parks.saved(start) }.getOrNull() else null
        return Saved(ConditionsSummary.of(now, near, water, conditions, report?.alerts, report?.alertsCheckedAt, park), conditions, report)
    }

    private fun area(line: List<GeoPoint>): BoundingBox? {
        val b = BoundingBox.of(line) ?: return null
        val pad = 0.004
        return BoundingBox(b.south - pad, b.west - pad, b.north + pad, b.east + pad)
    }
}

/** The hardest trails the hiker wants called good. */
@HiltViewModel
class GoodTodayViewModel @Inject constructor(
    preferences: UserPreferencesRepository,
    val checks: TodayChecks,
) : ViewModel() {
    val hardest: StateFlow<Difficulty?> = preferences.preferences.map { it.hardestDifficulty }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/**
 * "Good today" on a trail page (Session 23H): the verdict, its reasons and their age, worked out from the saved
 * data first and again after a refresh. Free (owner, Dec 12): the reasons to check conditions belong in one
 * place on every trail. The list across saved and nearby trails, for finding the best one today, is Pro.
 */
@Composable
fun GoodTodayCard(
    line: List<GeoPoint>,
    difficulty: Difficulty?,
    modifier: Modifier = Modifier,
    highestMeters: Double? = null,
    inNationalPark: Boolean = false,
    branches: List<List<GeoPoint>> = emptyList(),
    overnight: Boolean = false,
    viewModel: GoodTodayViewModel = hiltViewModel(),
) {
    if (line.size < 2) return
    val hardest by viewModel.hardest.collectAsStateWithLifecycle()
    var check by remember(line) { mutableStateOf<TodayCheck?>(null) }
    LaunchedEffect(line, difficulty, hardest, highestMeters) {
        check = viewModel.checks.check(line, difficulty, hardest, highestMeters, inNationalPark, branches = branches, overnight = overnight)
        check = viewModel.checks.check(line, difficulty, hardest, highestMeters, inNationalPark, refresh = true, branches = branches, overnight = overnight) ?: check
    }
    Card(
        modifier = modifier.fillMaxWidth().testTag(GOOD_TODAY_CARD_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.good_today_title), style = MaterialTheme.typography.titleMedium)
            val c = check
            if (c == null) {
                Text(stringResource(R.string.good_today_working), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                TodayVerdictText(c)
                c.reasons.forEach { r -> ReasonText(r) }
                TodayAge(c)
            }
            Text(stringResource(R.string.good_today_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Looks good today", "Check first" or "Not enough data yet", in its colour. */
@Composable
fun TodayVerdictText(check: TodayCheck, modifier: Modifier = Modifier) {
    val (text, color) = when (check.verdict) {
        TodayVerdict.LOOKS_GOOD -> stringResource(R.string.good_today_good) to GOOD_GREEN
        TodayVerdict.CHECK_FIRST -> stringResource(R.string.good_today_check) to MaterialTheme.colorScheme.error
        TodayVerdict.NOT_ENOUGH -> stringResource(R.string.good_today_not_enough) to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color, modifier = modifier)
}

/** How old the data behind a verdict is. */
@Composable
fun TodayAge(check: TodayCheck) {
    val now = rememberNow()
    check.asOf?.let { Text(stringResource(R.string.good_today_as_of, ago(it, now)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun ReasonText(reason: TodayReason) {
    val color = when (reason.tone) {
        ReasonTone.BAD -> MaterialTheme.colorScheme.error
        ReasonTone.NOTE -> MaterialTheme.colorScheme.onSurface
        ReasonTone.GOOD -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text("• " + reasonText(reason), style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = if (reason.tone == ReasonTone.BAD) FontWeight.SemiBold else null)
}

/** The reasons as one short line: "snow-free, no closures reported, dry and 62°F, air quality good". */
@Composable
fun reasonsLine(check: TodayCheck, max: Int = 4): String = check.reasons.take(max).map { reasonText(it) }.joinToString(", ") { it.replaceFirstChar(Char::lowercaseChar) }

/** One reason in words. */
@Composable
fun reasonText(reason: TodayReason): String {
    val units = TrailTheme.units
    return when (reason) {
        is TodayReason.Closed -> if (reason.park.isNotEmpty()) stringResource(R.string.today_closed_park, reason.park.joinToString("; ")) else stringResource(R.string.today_closed_hikers)
        TodayReason.NoClosures -> stringResource(R.string.today_no_closures)
        is TodayReason.Reports -> pluralStringResource(R.plurals.today_reports, reason.count, reason.count)
        is TodayReason.Snow -> {
            val from = reason.fromFeet?.let { units.elevation(it / 3.28084).toString() }
            when {
                reason.aboveTrail && from != null -> stringResource(R.string.today_snow_above, from)
                from != null -> stringResource(R.string.today_snow_from, from, reason.inches)
                else -> stringResource(R.string.today_snow, reason.inches)
            }
        }
        TodayReason.SnowFree -> stringResource(R.string.today_snow_free)
        is TodayReason.SnowOnTrail -> stringResource(R.string.today_snow_on_trail, units.distance(reason.snowMeters).toString(), reason.inches)
        TodayReason.SnowFreeAlong -> stringResource(R.string.today_snow_free_along)
        is TodayReason.RecentBurn -> if (reason.name.isBlank()) {
            stringResource(R.string.today_recent_burn_unnamed, reason.year, units.distance(reason.meters).toString())
        } else {
            stringResource(R.string.today_recent_burn, reason.year, reason.name, units.distance(reason.meters).toString())
        }
        is TodayReason.Fire -> stringResource(R.string.today_fire, reason.name, units.distance(reason.meters).toString())
        is TodayReason.NoFire -> stringResource(R.string.today_no_fire, units.distance(reason.withinMeters).toString())
        is TodayReason.Air -> stringResource(R.string.today_air, stringResource(aqiLabel(reason.category)).lowercase())
        is TodayReason.Alerts -> stringResource(R.string.today_alerts, reason.titles.joinToString(", "))
        is TodayReason.Avalanche -> stringResource(R.string.today_avalanche, reason.danger.name.lowercase(), reason.zone)
        is TodayReason.ParkWarnings -> stringResource(R.string.today_park, reason.park, reason.titles.joinToString("; "))
        is TodayReason.DryWater -> pluralStringResource(R.plurals.today_dry_water, reason.count, reason.count)
        is TodayReason.Thunder -> stringResource(R.string.today_thunder)
        is TodayReason.Rain -> stringResource(R.string.today_rain, reason.chance)
        is TodayReason.Heat -> stringResource(R.string.today_heat, units.temperature(reason.highC))
        is TodayReason.Cold -> stringResource(R.string.today_cold, units.temperature(reason.feelsLikeC))
        is TodayReason.Wind -> stringResource(R.string.today_wind, units.windSpeed(reason.kmh).toString())
        is TodayReason.Fair -> stringResource(R.string.today_fair, units.temperature(reason.highC))
        is TodayReason.TideLimited -> {
            val height = heightText(reason.belowFeet, units.unitSystem)
            if (reason.windows.isEmpty()) stringResource(R.string.today_tide_none, reason.section, height)
            else stringResource(R.string.today_tide_window, reason.section, height, reason.windows.joinToString(", ") { windowText(it, reason.zone) })
        }
        is TodayReason.FireClosure -> stringResource(R.string.today_fire_closure, reason.unit)
        is TodayReason.CampfireBan -> stringResource(R.string.today_campfire_ban, stringResource(stageName(reason.stage)), reason.unit)
        is TodayReason.Harder -> stringResource(R.string.today_harder, stringResource(reason.difficulty.labelRes).lowercase(), stringResource(reason.hardest.labelRes).lowercase())
    }
}

private fun aqiLabel(c: AqiCategory) = when (c) {
    AqiCategory.GOOD -> R.string.today_aqi_good
    AqiCategory.MODERATE -> R.string.today_aqi_moderate
    AqiCategory.SENSITIVE -> R.string.today_aqi_sensitive
    AqiCategory.UNHEALTHY -> R.string.today_aqi_unhealthy
    AqiCategory.VERY_UNHEALTHY -> R.string.today_aqi_very_unhealthy
    AqiCategory.HAZARDOUS -> R.string.today_aqi_hazardous
}

/** A Pro feature on a Free account: what it does, and that it comes with Pro. Buying arrives in Session 27. */
@Composable
fun ProOnlyCard(title: String, text: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().testTag(PRO_ONLY_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.pro_only_title, title), style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.pro_only_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val GOOD_GREEN = Color(0xFF2E7D32)

/** Whether a summary line warns, for pages that count them. */
fun SummaryLine.warns(): Boolean = com.jamesellette.trailmaster.core.model.RouteComparison.warns(this)
