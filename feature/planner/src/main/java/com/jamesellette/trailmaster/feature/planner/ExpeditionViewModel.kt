/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.expedition.ExpeditionRepository
import com.jamesellette.trailmaster.core.data.hazards.FireRulesRepository
import com.jamesellette.trailmaster.core.data.navigation.StartHike
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.integration.locator.TripPlanRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.DayPlanning
import com.jamesellette.trailmaster.core.model.Expedition
import com.jamesellette.trailmaster.core.model.ExpeditionCheck
import com.jamesellette.trailmaster.core.model.ExpeditionCheckKind
import com.jamesellette.trailmaster.core.model.ExpeditionDay
import com.jamesellette.trailmaster.core.model.ExpeditionJournal
import com.jamesellette.trailmaster.core.model.ExpeditionStatus
import com.jamesellette.trailmaster.core.model.Expeditions
import com.jamesellette.trailmaster.core.model.FireRulesHere
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.JournalKind
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PreflightInput
import com.jamesellette.trailmaster.core.model.Readiness
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.core.model.RouteStats
import com.jamesellette.trailmaster.core.model.WaterAnalysis
import com.jamesellette.trailmaster.core.model.WaterIntelligence
import com.jamesellette.trailmaster.core.model.WaterRoute
import com.jamesellette.trailmaster.core.model.WaterStage
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The days of a route as an expedition's days (Session E02), with camps and, when it can, moving times. */
class ExpeditionDays @Inject constructor(
    private val routes: RouteRepository,
    private val pois: PoiRepository,
    private val preferences: UserPreferencesRepository,
    @param:ApplicationContext private val context: Context,
) {
    /**
     * The route's days, or null without a route or with fewer than two days. With [measure], the elevation
     * profile is measured (downloaded elevation, or signal) for each day's moving time; without it the daylight
     * check can't run for that day.
     */
    suspend fun of(routeId: Long, measure: Boolean, previous: List<ExpeditionDay> = emptyList()): Pair<String, List<ExpeditionDay>>? {
        val route = routes.observeRoute(routeId).first() ?: return null
        val draft = RouteDrafts.of(route)
        val days = DayPlanning.days(draft, route.stages)
        if (days.size < 2) return null
        val camps = days.mapNotNull { it.stage.overnightPoiId }.distinct().mapNotNull { id -> runCatching { pois.observePoi(id).first() }.getOrNull() }
            .associateBy { it.id }
        val moving = if (!measure) emptyMap() else {
            val pace = preferences.preferences.first().hikingPace
            val profile = runCatching { TrailElevation.profile(context, draft.line) }.getOrNull()
            if (profile == null || profile.points.size < 2) emptyMap() else days.associate { d ->
                d.number to RouteStats.movingTime(profile.slice(d.fromMeters, d.toMeters), pace)
            }
        }
        // Without a profile, keep the moving times measured before for days that haven't moved.
        val kept = previous.associateBy { it.number }
        val out = Expeditions.daysFrom(days, camps, moving, previous).map { d ->
            if (d.movingTime != null) d else kept[d.number]?.takeIf { it.fromMeters == d.fromMeters && it.toMeters == d.toMeters }?.let { d.copy(movingTime = it.movingTime) } ?: d
        }
        return route.name to out
    }
}

/** The route page's entry (Session E02): this route's expedition, or planning one. */
@HiltViewModel
class ExpeditionEntryViewModel @Inject constructor(
    private val expeditions: ExpeditionRepository,
    private val days: ExpeditionDays,
    entitlements: EntitlementRepository,
    private val clock: Clock,
) : ViewModel() {
    val tier = entitlements.tier
    private val routeId = MutableStateFlow<Long?>(null)
    private val _creating = MutableStateFlow(false)
    val creating: StateFlow<Boolean> = _creating.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val expedition: StateFlow<Expedition?> = routeId.flatMapLatest { id -> id?.let { expeditions.observeForRoute(it) } ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun load(routeId: Long) {
        this.routeId.value = routeId
    }

    /** Plans an expedition on the route's days, starting tomorrow; [onCreated] opens it. */
    fun create(onCreated: (Long) -> Unit) {
        val id = routeId.value ?: return
        if (_creating.value) return
        _creating.value = true
        viewModelScope.launch {
            try {
                val (name, planned) = days.of(id, measure = true) ?: return@launch
                val zone = ZoneId.systemDefault()
                val start = clock.instant().atZone(zone).toLocalDate().plusDays(1)
                onCreated(expeditions.create(id, name, planned, start, zone.id))
            } finally {
                _creating.value = false
            }
        }
    }
}

/** What the Prepare tab shows. */
data class PrepareUi(
    val checks: List<ExpeditionCheck>,
    val readiness: Readiness?,
    /** The route's days have changed since the expedition was planned. */
    val itineraryChanged: Boolean,
    val line: List<GeoPoint>,
) {
    val unresolved: Int get() = checks.count { it.unresolved }
    val missingDownloads: Boolean get() = readiness?.gaps?.isNotEmpty() == true
}

/** One expedition: preparing, on the trail and the journal (Session E02). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExpeditionViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val expeditions: ExpeditionRepository,
    private val days: ExpeditionDays,
    private val pois: PoiRepository,
    private val fireRules: FireRulesRepository,
    private val tripPlans: TripPlanRepository,
    val startHike: StartHike,
    entitlements: EntitlementRepository,
    private val clock: Clock,
) : ViewModel() {
    val id: Long = checkNotNull(savedState.get<Long>("id"))

    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == AccessTier.PRO)

    val expedition: StateFlow<Expedition?> = expeditions.observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _missing = MutableStateFlow(false)

    /** The expedition was deleted (or never existed). */
    val missing: StateFlow<Boolean> = _missing.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val routeId = expedition.map { it?.routeId }.distinctUntilChanged()

    /** The route's line, as following uses it; empty once the route is gone. */
    private val line: StateFlow<List<GeoPoint>> = routeId.mapLatest { r -> r?.let { expeditions.routeLine(it) }.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val fireTick = MutableStateFlow(0)
    private val fire = combine(line, fireTick) { l, _ -> l }.mapLatest { l ->
        if (l.size < 2) null else withContext(Dispatchers.Default) { runCatching { fireRules.along(l) }.getOrNull() }
    }

    private val readiness = line.flatMapLatest { l -> if (l.size < 2) flowOf(null) else startHike.readiness.observe(l).map<Readiness, Readiness?> { it } }

    /** Mapped water along the route, by day: offline from the POIs on the phone. */
    private val water = combine(line, expedition.map { e -> e?.days?.map { WaterStage(it.name, it.fromMeters, it.toMeters) } }.distinctUntilChanged()) { l, s -> l to s.orEmpty() }
        .mapLatest { (l, stages) ->
            if (l.size < 2) return@mapLatest null
            runCatching {
                withContext(Dispatchers.Default) {
                    val route = WaterRoute.of(l)
                    val found = WaterIntelligence.boxes(route).flatMap { b ->
                        pois.poisInArea(b, setOf(PoiCategory.DRINKING_WATER, PoiCategory.SPRING), limit = 20_000).first()
                    }.distinctBy { it.id }
                    // No POIs on the phone at all near the route: unknown, not "no water".
                    if (found.isEmpty() && pois.observePoiCount().first() == 0) null else WaterIntelligence.analyze(route, found, stages = stages, now = clock.instant())
                }
            }.getOrNull()
        }

    /** The route's days now, to notice an edit since the expedition was planned. */
    private val routeDays = combine(routeId, line) { r, _ -> r }.mapLatest { r -> r?.let { runCatching { days.of(it, measure = false) }.getOrNull()?.second } }

    val prepare: StateFlow<PrepareUi?> = combine(
        expedition,
        combine(readiness, fire, water) { r, f, w -> Triple<Readiness?, FireRulesHere?, WaterAnalysis?>(r, f, w) },
        tripPlans.plan,
        routeDays,
        line,
    ) { e, (r, f, w), plan, fromRoute, l ->
        e ?: return@combine null
        val checks = Expeditions.preflight(e, PreflightInput(r, f, w, plan, clock.instant()))
        PrepareUi(checks, r, fromRoute != null && Expeditions.itineraryChanged(e.days, fromRoute), l)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val journal: StateFlow<ExpeditionJournal?> = expeditions.observeJournal(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            // A deleted expedition, or a link to one that's gone.
            expeditions.observe(id).first().let { if (it == null) _missing.value = true }
        }
    }

    fun setStartDate(date: LocalDate) = change { it.copy(startDate = date) }
    fun setDepart(time: LocalTime) = change { it.copy(departTime = time) }
    fun setReviewed(kind: ExpeditionCheckKind, reviewed: Boolean) = viewModelScope.launch { expeditions.setReviewed(id, kind, reviewed) }

    /** "I'm on day N": corrects the day, and following resumes from that day's start. */
    fun setCurrentDay(day: Int) = change { e ->
        val d = e.day(day) ?: return@change e
        e.copy(currentDay = day, lastAlongMeters = d.fromMeters, lastAlongAt = clock.instant())
    }

    /** Takes the route's new days, measuring moving times again. */
    fun useRouteDays() = work {
        val e = expedition.value ?: return@work
        val (_, fresh) = days.of(e.routeId, measure = true, previous = e.days) ?: return@work
        expeditions.update(id) { Expeditions.rebase(it, fresh, clock.instant()) }
    }

    /** Downloads what's missing along the route: maps, elevation, routing, POIs, and the forecast. */
    fun downloadMissing() = work {
        val e = expedition.value ?: return@work
        val r = prepare.value?.readiness ?: return@work
        startHike.readiness.downloadMissing(e.name, r, line = line.value)
    }

    fun refreshFire() = work {
        runCatching { fireRules.refresh() }
        fireTick.value++
    }

    /** Sets off on day [day]: following the whole route, picking up where the hiker last was. */
    fun start(day: Int, onStarted: () -> Unit) = work {
        val e = expedition.value ?: return@work
        expeditions.start(id, day)
        startHike.begin(FollowTarget(FollowKind.ROUTE, e.routeId.toString(), e.name), line.value)
        onStarted()
    }

    fun finish() = work { expeditions.finish(id) }

    /** Back to planning: following and recordings aren't touched. */
    fun reopen() = change { it.copy(status = ExpeditionStatus.PLANNING, finishedAt = null) }

    fun delete(onDeleted: () -> Unit) = work {
        expeditions.delete(id)
        onDeleted()
    }

    fun move(kind: JournalKind, itemId: Long, day: Int?) = viewModelScope.launch { expeditions.correct(id, kind, itemId, day) }
    fun automatic(kind: JournalKind, itemId: Long) = viewModelScope.launch { expeditions.automatic(id, kind, itemId) }

    private fun change(f: (Expedition) -> Expedition) = viewModelScope.launch { expeditions.update(id, f) }

    private fun work(block: suspend () -> Unit) = viewModelScope.launch {
        _busy.value = true
        try {
            block()
        } finally {
            _busy.value = false
        }
    }

    companion object {
        /** Planned daily start times offered. */
        val DEPARTS: List<LocalTime> = listOf(5, 6, 7, 8, 9, 10).map { LocalTime.of(it, 0) }
    }
}
