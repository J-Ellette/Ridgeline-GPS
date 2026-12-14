/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.historic

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.historic.HistoricRepository
import com.jamesellette.trailmaster.core.data.historic.HistoricRepository.WalkResult
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.HistoricCategory
import com.jamesellette.trailmaster.core.model.HistoricJourney
import com.jamesellette.trailmaster.core.model.HistoricJourneys
import com.jamesellette.trailmaster.core.model.LayerSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How a journey was travelled, for the list's filter; a journey matches each method its words name. */
enum class TravelMethod(val word: String) {
    FOOT("foot"), HORSEBACK("horseback"), MULE("mule"), BOAT("boat"), WAGON("wagon"), SLED("sled");

    companion object {
        fun of(journey: HistoricJourney): Set<TravelMethod> = entries.filter { journey.method.contains(it.word, ignoreCase = true) }.toSet()
    }
}

/** The collection: [groups] by category after the search and method filter, and the methods on offer. */
data class HistoricListState(
    val loading: Boolean = true,
    val all: List<HistoricJourney> = emptyList(),
    val query: String = "",
    val method: TravelMethod? = null,
) {
    val methods: List<TravelMethod> get() = TravelMethod.entries.filter { m -> all.any { m in TravelMethod.of(it) } }

    val shown: List<HistoricJourney>
        get() = (if (query.isBlank()) all else HistoricJourneys.search(all, query))
            .filter { method == null || method in TravelMethod.of(it) }

    val groups: List<Pair<HistoricCategory, List<HistoricJourney>>> get() = HistoricJourneys.byCategory(shown)
}

@HiltViewModel
class HistoricListViewModel @Inject constructor(private val repository: HistoricRepository) : ViewModel() {
    private val _state = MutableStateFlow(HistoricListState())
    val state: StateFlow<HistoricListState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // The phone's journeys at once, then newer ones from our host if there are any (Session W6).
            repository.observeJourneys().catch { emit(emptyList()) }.collect { journeys ->
                _state.update { it.copy(loading = false, all = journeys) }
            }
        }
    }

    fun setQuery(text: String) = _state.update { it.copy(query = text) }

    fun setMethod(method: TravelMethod?) = _state.update { it.copy(method = method) }
}

/** Making the "walk it today" route. */
sealed interface WalkState {
    data object Idle : WalkState
    data object Working : WalkState

    /** Fetching the area's routing data first. */
    data object Downloading : WalkState

    /** No signal and the area's routing data isn't on the phone. */
    data object Offline : WalkState
    data object Failed : WalkState

    /** Saved: open the route [routeId]; [straightLegs] stretches had no path and are drawn straight. */
    data class Saved(val routeId: Long, val straightLegs: Int) : WalkState
}

@HiltViewModel
class JourneyViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val repository: HistoricRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    /** Progress across hikes (Session 23G). */
    private val progressRepository: com.jamesellette.trailmaster.core.data.story.TrailProgressRepository,
    /** The old topo sheets' list, for the live map's compare (Session 23G). */
    private val tileNetwork: com.jamesellette.trailmaster.core.data.offline.TileNetwork,
) : ViewModel() {
    private val id: String = checkNotNull(savedState["id"])

    val journey: StateFlow<JourneyState> =
        flow { emit(repository.journey(id)?.let { JourneyState.Loaded(it) } ?: JourneyState.Missing) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, JourneyState.Loading)

    private val _profile = MutableStateFlow<JourneyProfile>(JourneyProfile.Loading)

    /** The historic line's climb and profile (Session 23G), from the same elevation data as trail pages. */
    val profile: StateFlow<JourneyProfile> = _profile.asStateFlow()

    private val _progress = MutableStateFlow<JourneyProgress?>(null)

    /** How much of the journey the hiker's hikes have walked (Session 23G); null until worked out. */
    val progress: StateFlow<JourneyProgress?> = _progress.asStateFlow()

    init {
        viewModelScope.launch {
            val j = (journey.first { it !is JourneyState.Loading } as? JourneyState.Loaded)?.journey ?: return@launch
            launch { measureProfile(j) }
            launch { _progress.value = runCatching { progressOf(j) }.getOrNull() }
        }
    }

    /** Measures the line's elevation (needs signal, or the area's elevation downloaded). */
    fun measureProfile(j: HistoricJourney? = (journey.value as? JourneyState.Loaded)?.journey) {
        val journey = j ?: return
        _profile.value = JourneyProfile.Loading
        viewModelScope.launch {
            val measured = com.jamesellette.trailmaster.feature.map.terrain.TrailElevation.profile(context, journey.line)
            _profile.value = when {
                measured == null -> JourneyProfile.Unavailable
                // Sampled further apart than this, climbs between samples are missed: the shape is right, the sum isn't.
                measured.lengthMeters / measured.points.size > JourneyProfile.MAX_CLIMB_SPACING_METERS -> JourneyProfile.Loaded(measured, climbCounted = false)
                else -> JourneyProfile.Loaded(measured, climbCounted = true)
            }
        }
    }

    private suspend fun progressOf(j: HistoricJourney): JourneyProgress {
        val parts = j.segments.map { it.line to com.jamesellette.trailmaster.core.model.LineProgresses.historicRadius(it.confidence) }
        val tracks = progressRepository.tracksNear(parts)
        val whole = com.jamesellette.trailmaster.core.model.LineProgresses.of(parts, tracks)
        val sectionsDone = j.sections.count { s ->
            val segs = HistoricJourneys.segments(j, s)
            segs.isNotEmpty() && com.jamesellette.trailmaster.core.model.LineProgresses.of(
                segs.map { it.line to com.jamesellette.trailmaster.core.model.LineProgresses.historicRadius(it.confidence) },
                tracks,
            ).share >= com.jamesellette.trailmaster.core.model.Coverage.DONE_SHARE
        }
        return JourneyProgress(whole, sectionsDone, j.sections.size)
    }

    private val _sheets = MutableStateFlow<List<com.jamesellette.trailmaster.core.model.HistoricSheet>>(emptyList())
    val sheets: StateFlow<List<com.jamesellette.trailmaster.core.model.HistoricSheet>> = _sheets.asStateFlow()

    /** Loads the old topo sheets' list for the compare, trying again now and then until there's signal. */
    suspend fun loadSheets() {
        while (_sheets.value.isEmpty()) {
            val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { tileNetwork.historicSheets() }.getOrDefault(emptyList()) }
            if (list.isNotEmpty()) _sheets.value = list else kotlinx.coroutines.delay(30_000L)
        }
    }

    /** A Pro account: Pro journeys (Version 2) open in full. */
    val pro: StateFlow<Boolean> = entitlements.tier.map { it == com.jamesellette.trailmaster.core.model.AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == com.jamesellette.trailmaster.core.model.AccessTier.PRO)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _walk = MutableStateFlow<WalkState>(WalkState.Idle)
    val walk: StateFlow<WalkState> = _walk.asStateFlow()
    private var job: Job? = null

    /** Routes the journey's "walk it today" line on today's trails, fetching routing data if it's needed. */
    fun makeWalkRoute() {
        val j = (journey.value as? JourneyState.Loaded)?.journey ?: return
        if (j.pro && !pro.value) return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            _walk.value = WalkState.Working
            try {
                var result = repository.makeWalkRoute(j)
                if (result is WalkResult.NeedsData) {
                    if (!online()) {
                        _walk.value = WalkState.Offline
                        return@launch
                    }
                    _walk.value = WalkState.Downloading
                    repository.downloadRouting(result.tiles)
                    _walk.value = WalkState.Working
                    result = repository.makeWalkRoute(j)
                }
                _walk.value = when (result) {
                    is WalkResult.Saved -> WalkState.Saved(result.routeId, result.straightLegs)
                    is WalkResult.NeedsData -> WalkState.Failed
                }
            } catch (e: IOException) {
                _walk.value = WalkState.Failed
            }
        }
    }

    /** The saved route was opened. */
    fun walkHandled() {
        _walk.value = WalkState.Idle
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
}

/** A journey's elevation (Session 23G). */
sealed interface JourneyProfile {
    data object Loading : JourneyProfile

    /** No signal and the area's elevation isn't downloaded. */
    data object Unavailable : JourneyProfile

    /** [climbCounted] is false for a journey so long its samples are too far apart to sum the climb. */
    data class Loaded(val profile: com.jamesellette.trailmaster.core.model.ElevationProfile, val climbCounted: Boolean) : JourneyProfile

    companion object {
        const val MAX_CLIMB_SPACING_METERS = 100.0
    }
}

/** How much of a journey this phone's hikes have walked, and how many of its sections are done (Session 23G). */
data class JourneyProgress(val whole: com.jamesellette.trailmaster.core.model.LineProgress, val sectionsDone: Int, val sections: Int)

sealed interface JourneyState {
    data object Loading : JourneyState

    /** No journey has that id (a newer file renamed it). */
    data object Missing : JourneyState
    data class Loaded(val journey: HistoricJourney) : JourneyState
}
