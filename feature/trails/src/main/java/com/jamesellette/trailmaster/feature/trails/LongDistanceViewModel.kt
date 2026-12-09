/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import java.io.File
import com.jamesellette.trailmaster.core.interop.GeoFormat
import com.jamesellette.trailmaster.core.data.library.LibraryFiles
import com.jamesellette.trailmaster.core.data.library.Exports
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.LongDistanceRoute
import com.jamesellette.trailmaster.core.model.RouteStage
import com.jamesellette.trailmaster.core.model.StagePlan
import com.jamesellette.trailmaster.core.model.Stages
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A route and its stages as the user walks them. */
data class RoutePlanState(
    val route: LongDistanceRoute,
    val plan: StagePlan,
    val stages: List<RouteStage>,
    /** The whole walk's profile, in the walking direction. */
    val walk: ElevationProfile,
)

sealed interface LongDistanceState {
    data object Loading : LongDistanceState
    /** Not on the phone: the routes file hasn't been downloaded (or was deleted). */
    data object Missing : LongDistanceState
    data class Loaded(val plan: RoutePlanState) : LongDistanceState
}

@HiltViewModel
class LongDistanceViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val routes: LongDistanceRepository,
    private val offline: OfflineRegionRepository,
    private val exports: Exports,
    trails: TrailRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    /** Session 23F: water sources and what hikers reported at them, for the picked stage. */
    private val pois: com.jamesellette.trailmaster.core.data.repository.PoiRepository,
    private val waterReports: com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository,
    /** Session 23G: how much of the route this phone's hikes have walked. */
    private val trailProgress: com.jamesellette.trailmaster.core.data.story.TrailProgressRepository,
) : ViewModel() {
    val routeId: String = checkNotNull(savedState.get<String>(ROUTE_ID_KEY)) { "LongDistanceViewModel needs a routeId" }

    /** A trail mile to show first (from a "mile 702" search; Session 17C), or null. */
    val startMile: Double? = savedState.get<Double>("mile")?.takeIf { it >= 0 }

    val state: StateFlow<LongDistanceState> = combine(routes.observeRoute(routeId), routes.observePlan(routeId)) { route, plan ->
        if (route == null) {
            LongDistanceState.Missing
        } else {
            val walk = if (plan.reversed) route.profile.reversed() else route.profile
            LongDistanceState.Loaded(RoutePlanState(route, plan, Stages.of(route, plan), walk))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LongDistanceState.Loading)

    /** Which sections' trails are on the phone (their state is downloaded), so their pages can open. */
    val installedSectionTrails: Flow<Set<String>> = routes.observeRoute(routeId).map { route ->
        route?.sections.orEmpty().map { it.trailId }.distinct().filter { trails.observeTrail(it).first() != null }.toSet()
    }

    /**
     * How much of the route this phone's hikes have walked, and how many of its sections are done (90% within
     * 30 m, as for trails). Null until worked out.
     */
    val progress: StateFlow<com.jamesellette.trailmaster.core.model.LineProgress?> = routes.observeRoute(routeId)
        // Worked out once per routes file, not on every plan change.
        .distinctUntilChangedBy { route -> route?.let { it.id to it.lengthMeters } }
        .map { route ->
            if (route == null) return@map null
            runCatching {
                trailProgress.lineProgress(route.sections.map { it.geometry to com.jamesellette.trailmaster.core.model.Coverage.WITHIN_METERS })
            }.getOrNull()
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The stage picked to show on the map and profile (1-based), or null for the whole route. */
    val selectedStage = MutableStateFlow<Int?>(savedState.get<Int>(SELECTED_KEY))

    fun select(number: Int?) {
        selectedStage.value = number
    }

    /** The latest water report on each source along the picked stage (Session 23F), in walking order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val stageWater: StateFlow<List<com.jamesellette.trailmaster.core.model.WaterNear>> = combine(state, selectedStage) { s, n ->
        val plan = (s as? LongDistanceState.Loaded)?.plan ?: return@combine null
        plan.stages.firstOrNull { it.number == n }?.let { stageLine(plan, it) }
    }.distinctUntilChanged().flatMapLatest { line ->
        val box = line?.takeIf { it.size >= 2 }?.let { com.jamesellette.trailmaster.core.model.BoundingBox.of(it) } ?: return@flatMapLatest flowOf(emptyList())
        val pad = 0.004
        val area = com.jamesellette.trailmaster.core.model.BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad)
        viewModelScope.launch { runCatching { waterReports.refreshArea(area) } }
        combine(pois.poisInArea(area, com.jamesellette.trailmaster.core.model.WaterReports.SOURCES), waterReports.reports(area)) { sources, reports ->
            val latest = com.jamesellette.trailmaster.core.model.WaterReports.latest(sources, reports, java.time.Instant.now())
            sources.mapNotNull { poi ->
                val report = latest[poi.id] ?: return@mapNotNull null
                val at = com.jamesellette.trailmaster.core.model.alongLine(line, poi.point)?.takeIf { it.offMeters <= 300.0 } ?: return@mapNotNull null
                com.jamesellette.trailmaster.core.model.WaterNear(poi, at.alongMeters, report)
            }.sortedBy { it.alongMeters }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun reverse() = edit { _, plan -> Stages.reverse(plan) }
    fun splitInHalf(number: Int) = edit { route, plan -> Stages.splitInHalf(route, plan, number) }
    fun mergeWithNext(number: Int) = edit { route, plan -> Stages.mergeWithNext(route, plan, number) }
    fun resetStages() = edit { _, plan -> StagePlan(reversed = plan.reversed) }

    /** The stage's line in walking order. */
    fun stageLine(plan: RoutePlanState, stage: RouteStage): List<GeoPoint> {
        val (from, to) = forward(plan, stage)
        val line = plan.route.lineBetween(from, to)
        return if (plan.plan.reversed) line.asReversed() else line
    }

    /** The stage's distances along the route in its own direction (as the flyover and lines use them). */
    fun forward(plan: RoutePlanState, stage: RouteStage): Pair<Double, Double> {
        val total = plan.route.lengthMeters
        return if (plan.plan.reversed) (total - stage.toMeters) to (total - stage.fromMeters) else stage.fromMeters to stage.toMeters
    }

    /** The stage's line as a file in [format], in walking order. */
    suspend fun export(plan: RoutePlanState, stage: RouteStage, name: String, format: GeoFormat): File =
        exports.write(LibraryFiles.lineFile(name, stageLine(plan, stage)), format, name)

    /** Hands the stage to the download screen as a corridor; false if there's no line. */
    fun prepareDownload(plan: RoutePlanState, stage: RouteStage, name: String): Boolean {
        val line = stageLine(plan, stage)
        if (line.size < 2) return false
        offline.setDraft(OfflineDraft(name, OfflineArea.Corridor(line)))
        return true
    }

    private fun edit(change: (LongDistanceRoute, StagePlan) -> StagePlan) {
        val loaded = (state.value as? LongDistanceState.Loaded)?.plan ?: return
        val next = change(loaded.route, loaded.plan)
        if (next == loaded.plan) return
        // Stage numbers change with the plan: show the whole route again.
        selectedStage.value = null
        viewModelScope.launch { routes.savePlan(routeId, next) }
    }

    companion object {
        /** The navigation argument (the route page's `routeId`). */
        const val ROUTE_ID_KEY = "routeId"
        private const val SELECTED_KEY = "selectedStage"
    }
}
