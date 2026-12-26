/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.expedition.ExpeditionRepository
import com.jamesellette.trailmaster.core.data.navigation.LastPosition
import com.jamesellette.trailmaster.core.data.navigation.RouteFollower
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.integration.locator.TripPlanRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BatteryState
import com.jamesellette.trailmaster.core.model.DashboardItem
import com.jamesellette.trailmaster.core.model.Expedition
import com.jamesellette.trailmaster.core.model.ExpeditionDashboard
import com.jamesellette.trailmaster.core.model.ExpeditionPosition
import com.jamesellette.trailmaster.core.model.Expeditions
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.ScheduleState
import com.jamesellette.trailmaster.core.model.SunTimes
import com.jamesellette.trailmaster.core.model.TripPlanStatus
import com.jamesellette.trailmaster.core.model.WaterIntelligence
import com.jamesellette.trailmaster.core.model.WaterRoute
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val EXPEDITION_DASHBOARD_TAG = "expedition:dashboard"
const val EXPEDITION_FOLLOW_TAG = "expedition:follow"
const val EXPEDITION_SHIFT_TAG = "expedition:shift"

/** The on-trail panel's state: the expedition, its panel, and whether its route is being followed now. */
data class ExpeditionDashboardUi(
    val expedition: Expedition,
    val dashboard: ExpeditionDashboard?,
    /** Following the expedition's route now; otherwise the panel shows the last known place. */
    val following: Boolean,
    val schedule: ScheduleState,
    /** A trip plan that can be extended for a missed day. */
    val canExtendPlan: Boolean,
)

/**
 * The expedition panel (Session E02) on the Record tab and the expedition's On trail tab: position, what's
 * left today and overall, the next waypoint, water, camp, daylight and battery, anything needing attention
 * first. It works offline: following, the POIs and the sun are all on the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExpeditionDashboardViewModel @Inject constructor(
    private val expeditions: ExpeditionRepository,
    private val follower: RouteFollower,
    private val lastPosition: LastPosition,
    private val pois: PoiRepository,
    private val tripPlans: TripPlanRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
    private val clock: Clock,
) : ViewModel() {
    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == AccessTier.PRO)

    /** Once a minute: the time, the battery and the last known position, for when nothing else changes. */
    private val tick = flow {
        while (true) {
            emit(Triple(clock.instant(), battery(), runCatching { lastPosition.latest()?.point }.getOrNull()))
            delay(60_000)
        }
    }

    /** Mapped taps and springs along the active expedition's route, with how far along each is. */
    private val water = expeditions.active.map { it?.routeId }.distinctUntilChanged().mapLatest { routeId ->
        routeId ?: return@mapLatest emptyList()
        runCatching {
            withContext(Dispatchers.Default) {
                val line = expeditions.routeLine(routeId)
                if (line.size < 2) return@withContext emptyList()
                val route = WaterRoute.of(line)
                val found = WaterIntelligence.boxes(route).flatMap { b ->
                    pois.poisInArea(b, setOf(PoiCategory.DRINKING_WATER, PoiCategory.SPRING), limit = 20_000).first()
                }.distinctBy { it.id }
                WaterIntelligence.analyze(route, found, now = clock.instant()).stops.map { it.poi.name to it.alongMeters }
            }
        }.getOrDefault(emptyList())
    }

    val state: StateFlow<ExpeditionDashboardUi?> = combine(
        expeditions.active,
        follower.guidance,
        follower.target,
        combine(water, tick, preferences.preferences.map { it.hikingPace }) { w, t, p -> Triple(w, t, p) },
        tripPlans.plan,
    ) { e, guidance, target, (water, tick, pace), plan ->
        e ?: return@combine null
        val (now, battery, last) = tick
        val following = target?.kind == FollowKind.ROUTE && !target.reversed && target.id == e.routeId.toString()
        val g = guidance?.takeIf { following && it.target == target }
        val along = g?.alongMeters ?: e.lastAlongMeters ?: e.day(e.currentDay)?.fromMeters ?: 0.0
        val here: GeoPoint? = g?.nearest ?: last
        val position = ExpeditionPosition(
            point = here,
            alongMeters = along,
            offMeters = g?.offMeters ?: 0.0,
            offRoute = g?.offRoute ?: false,
            remainingTime = g?.remainingTime,
            nextName = g?.next?.name,
            nextMeters = g?.nextMeters,
        )
        val sunAt = here ?: e.day(e.currentDay)?.startPoint
        val sun = sunAt?.let { SunTimes.of(it, now.atZone(e.zone).toLocalDate()) }
        ExpeditionDashboardUi(
            expedition = e,
            dashboard = Expeditions.dashboard(e, position, water, sun, battery, pace, now),
            following = following,
            schedule = Expeditions.schedule(e, now),
            canExtendPlan = plan?.status == TripPlanStatus.PLANNED && plan.isCurrent(now),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Follows the expedition's whole route; following picks up where the hiker last was (FollowResume). */
    fun follow() {
        val e = state.value?.expedition ?: return
        viewModelScope.launch { follower.follow(FollowTarget(FollowKind.ROUTE, e.routeId.toString(), e.name)) }
    }

    /** A missed or rest day: today's day and the rest move later. */
    fun shift(by: Int) {
        val e = state.value?.expedition ?: return
        viewModelScope.launch { expeditions.update(e.id) { Expeditions.shift(it, it.currentDay, by, clock.instant()) } }
    }

    /** The trip plan's return moves with the missed days, so the contact isn't alerted too soon. */
    fun extendPlan(days: Int) {
        val plan = tripPlans.plan.value ?: return
        viewModelScope.launch { runCatching { tripPlans.extend(plan.draft.returnBy.plus(Duration.ofDays(days.toLong()))) } }
    }

    private fun battery(): BatteryState? = runCatching {
        val intent: Intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@runCatching null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return@runCatching null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        BatteryState(level * 100 / scale, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }.getOrNull()
}

/**
 * The panel, when an expedition is on the trail and the hiker has Pro; nothing otherwise. [onOpen] opens the
 * expedition; [showOpen] hides that button on the expedition's own page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpeditionDashboardCard(
    modifier: Modifier = Modifier,
    onOpen: (Long) -> Unit = {},
    showOpen: Boolean = true,
    viewModel: ExpeditionDashboardViewModel = hiltViewModel(),
) {
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val state = ui ?: return
    if (!pro) return
    val e = state.expedition
    val d = state.dashboard ?: return
    val units = TrailTheme.units
    val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    Card(
        modifier.fillMaxWidth().testTag(EXPEDITION_DASHBOARD_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(
                stringResource(R.string.expedition_day_of, d.day.number, d.dayCount, d.day.name),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(e.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.schedule.daysBehind > 0) {
                Text(
                    pluralStringResource(R.plurals.expedition_behind, state.schedule.daysBehind, d.day.number, dates.format(state.schedule.plannedDate), state.schedule.daysBehind),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    FilledTonalButton(onClick = { viewModel.shift(state.schedule.daysBehind) }, modifier = Modifier.testTag(EXPEDITION_SHIFT_TAG)) {
                        Text(pluralStringResource(R.plurals.expedition_shift, state.schedule.daysBehind, state.schedule.daysBehind))
                    }
                    if (state.canExtendPlan) {
                        OutlinedButton(onClick = { viewModel.extendPlan(state.schedule.daysBehind) }) {
                            Text(pluralStringResource(R.plurals.expedition_extend_plan, state.schedule.daysBehind, state.schedule.daysBehind))
                        }
                    }
                }
            }
            if (!state.following) {
                Text(stringResource(R.string.expedition_not_following), style = MaterialTheme.typography.bodyMedium)
                FilledTonalButton(onClick = viewModel::follow, modifier = Modifier.testTag(EXPEDITION_FOLLOW_TAG)) {
                    Text(stringResource(R.string.expedition_follow, d.day.number))
                }
            }
            val urgent = d.urgent
            for (item in d.order) {
                val text = when (item) {
                    DashboardItem.POSITION -> when {
                        !state.following -> stringResource(R.string.expedition_position_last, units.distance((d.position.alongMeters - d.day.fromMeters).coerceAtLeast(0.0)).toString(), d.day.number)
                        d.position.offRoute -> stringResource(R.string.expedition_position_off, units.distance(d.position.offMeters).toString())
                        else -> stringResource(R.string.expedition_position_on, units.distance((d.position.alongMeters - d.day.fromMeters).coerceAtLeast(0.0)).toString())
                    }
                    DashboardItem.REMAINING -> stringResource(R.string.expedition_remaining, units.distance(d.todayLeftMeters).toString(), units.distance(d.totalLeftMeters).toString())
                    DashboardItem.NEXT_WAYPOINT -> d.nextName?.let { n -> stringResource(R.string.expedition_next, n, units.distance(d.nextMeters ?: 0.0).toString()) }
                        ?: stringResource(R.string.expedition_next_none)
                    DashboardItem.WATER -> when {
                        d.waterName == null -> stringResource(R.string.expedition_water_none)
                        d.noWaterBeforeCamp -> stringResource(R.string.expedition_water_after_camp, d.waterName!!, units.distance(d.waterMeters ?: 0.0).toString())
                        else -> stringResource(R.string.expedition_water, d.waterName!!, units.distance(d.waterMeters ?: 0.0).toString())
                    }
                    DashboardItem.CAMP -> {
                        val time = d.timeToCamp?.let { units.duration(it.seconds) } ?: "–"
                        if (d.finishToday) stringResource(R.string.expedition_finish, units.distance(d.campMeters).toString(), time)
                        else stringResource(R.string.expedition_camp, d.campName ?: stringResource(R.string.expedition_camp_unnamed), units.distance(d.campMeters).toString(), time)
                    }
                    DashboardItem.DAYLIGHT -> when {
                        d.daylightLeft == null -> stringResource(R.string.expedition_daylight_unknown)
                        d.darkBeforeCamp -> stringResource(R.string.expedition_daylight_short, units.duration(d.daylightLeft!!.seconds))
                        else -> stringResource(R.string.expedition_daylight, units.duration(d.daylightLeft!!.seconds))
                    }
                    DashboardItem.BATTERY -> d.battery?.let { b ->
                        if (b.charging) stringResource(R.string.expedition_battery_charging, b.percent)
                        else if (d.lowBattery) stringResource(R.string.expedition_battery_low, b.percent)
                        else stringResource(R.string.expedition_battery, b.percent)
                    } ?: stringResource(R.string.expedition_battery_unknown)
                }
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item in urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(stringResource(R.string.expedition_dashboard_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showOpen) {
                TextButton(onClick = { onOpen(e.id) }) { Text(stringResource(R.string.expedition_open)) }
            }
        }
    }
}
