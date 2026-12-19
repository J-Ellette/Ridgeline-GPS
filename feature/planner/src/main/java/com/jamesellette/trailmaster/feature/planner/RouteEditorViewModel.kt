/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.routing.LegOutcome
import com.jamesellette.trailmaster.core.data.routing.RoutePlanner
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.model.EditHistory
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.LegSource
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.RouteDraft
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.Sketches
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.model.RouteWarning
import com.jamesellette.trailmaster.core.model.RouteWarnings
import com.jamesellette.trailmaster.feature.map.streamCrossingsNear
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation

/** Routing data the route needs that isn't on the phone. */
data class MissingData(
    val tiles: Set<String>,
    /** Bytes to download, if known. */
    val bytes: Long?,
    /** Downloading now: bytes done so far. */
    val progress: Long? = null,
    /** There's no signal, so it can't be fetched now. */
    val offline: Boolean = false,
    val failed: Boolean = false,
)

data class RouteEditorState(
    val name: String = "",
    val draft: RouteDraft = RouteDraft(),
    /** The mode new legs are drawn in. */
    val mode: RoutingMode = RoutingMode.SNAP_TO_TRAILS,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** Legs being routed now. */
    val routing: Int = 0,
    val missing: MissingData? = null,
    /** Legs no path could join (e.g. a waypoint far from any path), drawn straight. */
    val noPath: Int = 0,
    val selected: Int? = null,
    /** Draw mode (Session 15B): one finger sketches the route instead of moving the map. */
    val drawing: Boolean = false,
    val loaded: Boolean = false,
    val saved: Long? = null,
    /** The route's elevation, measured from the elevation tiles once the line settles (Session 16); null with under two points. */
    val profile: ProfileState? = null,
    /** The line coloured by steepness instead of by how each leg was drawn. */
    val steepnessOn: Boolean = false,
    /** A point picked on the profile, marked on the map. */
    val cursor: GeoPoint? = null,
    /** Difficult sections (Session 16B), worked out with the profile; null until then. */
    val warnings: List<RouteWarning>? = null,
) {
    val lengthMeters: Double get() = draft.lengthMeters

    /** Climb and descent: from the measured profile when there is one, else from the routed legs' own heights. */
    val climb: Pair<Double, Double>
        get() = (profile as? ProfileState.Loaded)?.profile?.let { it.ascentMeters to it.descentMeters }
            ?: draft.line.mapNotNull { it.elevationMeters }.let { if (it.size >= 2) ElevationProfile.climb(it) else 0.0 to 0.0 }
}

/**
 * The route editor (Session 15): tap to add waypoints, drag to move them, long-press to delete, with
 * undo and redo. Each leg is routed on the phone by BRouter in the leg's mode; if the routing data for
 * the area isn't here and there's a signal, it's downloaded first, and with no signal the leg stays a
 * straight placeholder and the screen says so.
 */
@HiltViewModel
class RouteEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val routes: RouteRepository,
    private val planner: RoutePlanner,
    private val routingData: RoutingData,
    @param:ApplicationContext private val context: Context,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    private val pois: PoiRepository,
    private val tides: com.jamesellette.trailmaster.core.data.hazards.TideRepository,
) : ViewModel() {
    private var profileJob: Job? = null

    /** The user's hiking pace, for the time estimate. */
    val pace: StateFlow<HikingPace> = preferences.preferences.map { it.hikingPace }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikingPace.AVERAGE)

    fun setPace(pace: HikingPace) {
        viewModelScope.launch { preferences.setHikingPace(pace) }
    }

    fun setSteepness(on: Boolean) = _state.update { it.copy(steepnessOn = on) }

    fun setCursor(point: GeoPoint?) = _state.update { it.copy(cursor = point) }

    fun retryProfile() = measure(force = true)

    /**
     * Measures the line's elevation a moment after it stops changing (so dragging and routing don't
     * fetch tiles for every step). The last profile stays on show until the new one is ready.
     */
    private fun measure(force: Boolean = false) {
        val line = history.current.line
        if (line.size < 2) {
            profileJob?.cancel()
            measuredLine = null
            _state.update { it.copy(profile = null, cursor = null, warnings = null) }
            return
        }
        if (!force && line == measuredLine) return
        measuredLine = line
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            delay(PROFILE_DELAY_MS)
            if (_state.value.profile == null || _state.value.profile == ProfileState.Unavailable) _state.update { it.copy(profile = ProfileState.Loading) }
            val winter = RouteWarnings.avalancheSeasonNow()
            val measured = TrailElevation.profile(context, line, slopes = winter)
            val warnings = RouteWarnings.find(history.current, measured, streamCrossingsNear(pois, line), avalancheTerrain = winter, tides = tides.context())
            _state.update {
                it.copy(profile = if (measured == null) ProfileState.Unavailable else ProfileState.Loaded(measured), cursor = null, warnings = warnings)
            }
        }
    }

    private var measuredLine: List<GeoPoint>? = null
    private val routeId: Long = savedState.get<Long>(ROUTE_ID_KEY) ?: 0L
    private var createdAt: Instant? = null

    /** The route's days when it was opened, with where each ended (Session 17A), kept through edits. */
    private var loadedStages: List<com.jamesellette.trailmaster.core.model.Stage> = emptyList()
    private var stageEnds: Map<com.jamesellette.trailmaster.core.model.Stage, GeoPoint> = emptyMap()
    private val history = EditHistory(RouteDraft())
    /** Legs being routed, by their ends and mode (indexes shift as waypoints are added and deleted). */
    private val inFlight = HashMap<Triple<GeoPoint, GeoPoint, RoutingMode>, Job>()
    private var downloadJob: Job? = null
    /** Stretches drawn with a finger, by the waypoints at their ends: routed only where the route follows them. */
    private val sketched = HashMap<Pair<GeoPoint, GeoPoint>, List<GeoPoint>>()

    private val _state = MutableStateFlow(RouteEditorState(loaded = routeId == 0L))
    val state: StateFlow<RouteEditorState> = _state.asStateFlow()

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        if (routeId == 0L) savedState.get<String>("aiLine")?.let { encoded ->
            val line = com.jamesellette.trailmaster.core.model.PolylineCodec.decodeWithElevation(encoded)
            if (line.size in 2..1000) {
                val leg = com.jamesellette.trailmaster.core.model.PlannedLeg(RoutingMode.SNAP_TO_TRAILS, line, LegSource.ROUTED)
                val candidate = RouteDraft(listOf(line.first(), line.last()), listOf(leg))
                history.replace(candidate)
                _state.update { it.copy(name = savedState.get<String>("aiName").orEmpty(), draft = candidate, loaded = true) }
                measure()
            }
        }
        // Route here (Session 23D): a new route from your position (when known) to the long-pressed spot.
        val to = point(savedState, TO_LAT_KEY, TO_LON_KEY)
        if (routeId == 0L && to != null) {
            point(savedState, FROM_LAT_KEY, FROM_LON_KEY)?.let(::add)
            add(to)
        }
        if (routeId != 0L) {
            viewModelScope.launch {
                val route = routes.observeRoute(routeId).first() ?: return@launch _state.update { it.copy(loaded = true) }
                createdAt = route.createdAt
                val draft = RouteDrafts.of(route)
                loadedStages = route.stages
                stageEnds = route.stages.mapNotNull { s -> draft.points.getOrNull(s.endWaypoint)?.let { s to it } }.toMap()
                history.replace(draft)
                val lastMode = draft.legs.lastOrNull()?.mode ?: route.routingMode
                _state.update { it.copy(name = route.name, draft = draft, mode = lastMode, loaded = true) }
                routePlaceholders()
                measure()
            }
        }
    }

    fun setMode(mode: RoutingMode) = _state.update { it.copy(mode = mode) }

    fun setDrawing(on: Boolean) = _state.update { it.copy(drawing = on) }

    /**
     * A line drawn with a finger: cut into waypoints a few hundred metres apart and added as one edit
     * (one undo removes it). Each stretch is routed in the current mode and kept only where the route
     * follows the drawing; elsewhere, and in straight-line mode, it stays as drawn.
     */
    fun sketch(line: List<GeoPoint>) {
        val cuts = Sketches.waypoints(line)
        if (cuts.size < 2) {
            line.firstOrNull()?.let(::add)
            return
        }
        val mode = _state.value.mode
        var d = history.current
        // Starting at (or near) the route's end carries on from it.
        val first = if (d.points.isNotEmpty() && distanceMeters(d.points.last(), line[cuts[0]]) <= Sketches.JOIN_METERS) 1 else 0
        for (k in first until cuts.size) {
            d = d.append(line[cuts[k]], mode)
            if (k == 0) continue
            val from = d.points[d.points.size - 2]
            val to = d.points.last()
            val stretch = Sketches.simplify(line.subList(cuts[k - 1], cuts[k] + 1))
            if (mode == RoutingMode.STRAIGHT_LINE) {
                d = d.withFreehandLeg(d.legs.lastIndex, from, to, stretch)
            } else {
                sketched[from to to] = stretch
            }
        }
        edit(d)
    }

    fun setName(name: String) = _state.update { it.copy(name = name.take(MAX_NAME)) }

    fun add(point: GeoPoint) = edit(history.current.append(point, _state.value.mode))

    fun move(index: Int, point: GeoPoint) {
        if (index in history.current.points.indices) edit(history.current.move(index, point))
    }

    fun delete(index: Int) {
        if (index in history.current.points.indices) edit(history.current.delete(index))
    }

    fun reverse() = edit(history.current.reversed())

    /** Draws every leg in the current mode, routed again. */
    fun redrawAll() {
        var d = history.current
        d.legs.indices.forEach { d = d.withLegMode(it, _state.value.mode) }
        edit(d)
    }

    fun clear() = edit(RouteDraft())

    fun undo() = show(history.undo())

    fun redo() = show(history.redo())

    /** The waypoint being dragged, drawn highlighted (null when none). */
    fun select(index: Int?) = _state.update { it.copy(selected = index) }

    /** Downloads the routing data the route is missing, then routes the waiting legs. */
    fun downloadMissing() {
        val missing = _state.value.missing ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            _state.update { it.copy(missing = missing.copy(progress = 0, failed = false, offline = false)) }
            try {
                routingData.download(missing.tiles) { done, _ ->
                    _state.update { s -> s.copy(missing = s.missing?.copy(progress = done)) }
                }
                _state.update { it.copy(missing = null) }
                routePlaceholders()
            } catch (e: IOException) {
                _state.update { it.copy(missing = missing.copy(progress = null, failed = true, offline = !online())) }
            }
        }
    }

    fun save() {
        val s = _state.value
        val draft = history.current
        if (draft.points.size < 2) return
        viewModelScope.launch {
            // The measured climb, if it's for this line (it's measured a moment after edits); else measure it now.
            val profile = (s.profile as? ProfileState.Loaded)?.profile?.takeIf { measuredLine == draft.line }
                ?: TrailElevation.profile(context, draft.line)
            val (up, down) = profile?.let { it.ascentMeters to it.descentMeters } ?: s.copy(profile = null).climb
            val now = Instant.now()
            val id = routes.save(
                Route(
                    id = routeId,
                    name = s.name.ifBlank { defaultName() },
                    routingMode = draft.legs.lastOrNull()?.mode ?: s.mode,
                    geometry = draft.line,
                    distanceMeters = draft.lengthMeters,
                    ascentMeters = up,
                    descentMeters = down,
                    waypoints = RouteDrafts.waypoints(draft),
                    stages = keptStages(draft),
                    createdAt = createdAt ?: now,
                    updatedAt = now,
                ),
            )
            _state.update { it.copy(saved = id) }
        }
    }

    private fun defaultName() = context.getString(R.string.editor_default_name)

    /** The days the route had, ending at the same places if those waypoints are still there; others are dropped. */
    private fun keptStages(draft: RouteDraft): List<com.jamesellette.trailmaster.core.model.Stage> {
        if (loadedStages.size < 2) return emptyList()
        val ends = loadedStages.sortedBy { it.order }.dropLast(1).mapNotNull { s -> stageEnds[s]?.let { draft.points.indexOf(it) }?.takeIf { it > 0 } }
        return com.jamesellette.trailmaster.core.model.DayPlanning.stages(draft, ends, loadedStages, stageEnds)
    }

    private fun edit(next: RouteDraft) {
        history.edit(next)
        show(history.current)
    }

    private fun show(draft: RouteDraft) {
        _state.update {
            it.copy(
                draft = draft,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                noPath = 0,
                selected = it.selected?.takeIf { s -> s in draft.points.indices },
            )
        }
        if (draft.placeholders.isEmpty()) clearMissingIfHere()
        routePlaceholders()
        measure()
    }

    /** Routes every placeholder leg not already being routed. */
    private fun routePlaceholders() {
        val draft = history.current
        inFlight.entries.removeAll { !it.value.isActive }
        for (i in draft.placeholders) {
            val from = draft.points[i]
            val to = draft.points[i + 1]
            val mode = draft.legs[i].mode
            val key = Triple(from, to, mode)
            if (inFlight[key]?.isActive == true) continue
            inFlight[key] = viewModelScope.launch {
                _state.update { it.copy(routing = it.routing + 1) }
                try {
                    when (val outcome = planner.route(from, to, mode)) {
                        is LegOutcome.Routed -> {
                            // The leg may have moved in the list since: find it by its ends.
                            val now = history.current
                            val at = legAt(now, from, to, mode)
                            val drawn = sketched[from to to]
                            if (at != null) {
                                val next = if (drawn != null && !Sketches.follows(outcome.leg.points, drawn)) {
                                    now.withFreehandLeg(at, from, to, drawn)
                                } else {
                                    now.withRoutedLeg(at, from, to, outcome.leg)
                                }
                                history.replace(next)
                                _state.update { it.copy(draft = history.current) }
                                measure()
                            }
                            clearMissingIfHere()
                        }
                        is LegOutcome.NeedsData -> needData(outcome.tiles)
                        is LegOutcome.NoPath -> {
                            // A drawn stretch with no path near it simply stays as drawn.
                            val drawn = sketched[from to to]
                            val now = history.current
                            val at = legAt(now, from, to, mode)
                            if (drawn != null && at != null) {
                                history.replace(now.withFreehandLeg(at, from, to, drawn))
                                _state.update { it.copy(draft = history.current) }
                                measure()
                            } else {
                                _state.update { it.copy(noPath = it.noPath + 1) }
                            }
                        }
                    }
                } finally {
                    _state.update { it.copy(routing = (it.routing - 1).coerceAtLeast(0)) }
                }
            }
        }
    }

    private fun legAt(d: RouteDraft, from: GeoPoint, to: GeoPoint, mode: RoutingMode): Int? =
        d.legs.indices.firstOrNull { d.points[it] == from && d.points[it + 1] == to && d.legs[it].mode == mode }

    /** Drops the missing-data notice once the data is on the phone (downloaded, or brought by an offline map). */
    private fun clearMissingIfHere() {
        val missing = _state.value.missing ?: return
        if (missing.progress == null && routingData.missing(missing.tiles).isEmpty()) _state.update { it.copy(missing = null) }
    }

    /** The route reaches an area whose routing data isn't here: fetch it if there's a signal, else say so. */
    private suspend fun needData(tiles: Set<String>) {
        val all = (_state.value.missing?.tiles.orEmpty() + tiles)
        val bytes = runCatching { routingData.downloadSize(all) }.getOrNull()
        val isOnline = online()
        _state.update { it.copy(missing = MissingData(all, bytes, progress = it.missing?.progress, offline = !isOnline)) }
        if (isOnline && downloadJob?.isActive != true) downloadMissing()
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    companion object {
        const val ROUTE_ID_KEY = "routeId"
        const val FROM_LAT_KEY = "fromLat"
        const val FROM_LON_KEY = "fromLon"
        const val TO_LAT_KEY = "toLat"
        const val TO_LON_KEY = "toLon"

        /** A point from the navigation arguments; null when absent or out of range (999 means none). */
        private fun point(savedState: SavedStateHandle, latKey: String, lonKey: String): GeoPoint? {
            val lat = savedState.get<Double>(latKey) ?: return null
            val lon = savedState.get<Double>(lonKey) ?: return null
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
        }
        private const val PROFILE_DELAY_MS = 700L
        private const val MAX_NAME = 80

        /** Legs drawn straight while waiting for routing data or because no path joins them. */
        fun RouteEditorState.waiting(): Int = draft.legs.count { it.source == LegSource.PLACEHOLDER }
    }
}
