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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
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
            val journeys = runCatching { repository.journeys() }.getOrDefault(emptyList())
            _state.update { it.copy(loading = false, all = journeys) }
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
) : ViewModel() {
    private val id: String = checkNotNull(savedState["id"])

    val journey: StateFlow<JourneyState> =
        flow { emit(repository.journey(id)?.let { JourneyState.Loaded(it) } ?: JourneyState.Missing) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, JourneyState.Loading)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _walk = MutableStateFlow<WalkState>(WalkState.Idle)
    val walk: StateFlow<WalkState> = _walk.asStateFlow()
    private var job: Job? = null

    /** Routes the journey's "walk it today" line on today's trails, fetching routing data if it's needed. */
    fun makeWalkRoute() {
        val j = (journey.value as? JourneyState.Loaded)?.journey ?: return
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

sealed interface JourneyState {
    data object Loading : JourneyState

    /** No journey has that id (a newer file renamed it). */
    data object Missing : JourneyState
    data class Loaded(val journey: HistoricJourney) : JourneyState
}
