/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.model.LongDistanceSummary
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailSpecies
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The trail itself: still loading, gone from the phone, or here. */
sealed interface TrailState {
    data object Loading : TrailState
    data object Missing : TrailState
    data class Loaded(val trail: Trail) : TrailState
}

/** The elevation profile, measured on the phone after the page opens. */
sealed interface ProfileState {
    data object Loading : ProfileState
    data object Unavailable : ProfileState
    data class Loaded(val profile: ElevationProfile) : ProfileState
}

@HiltViewModel
class TrailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val trails: TrailRepository,
    longDistance: LongDistanceRepository,
    private val offline: OfflineRegionRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    val trailId: String = checkNotNull(savedState.get<String>(TRAIL_ID_KEY)) { "TrailViewModel needs a trailId" }

    val trail: StateFlow<TrailState> = trails.observeTrail(trailId)
        .map { if (it == null) TrailState.Missing else TrailState.Loaded(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrailState.Loading)

    val species: StateFlow<List<TrailSpecies>> = trails.observeSpecies(trailId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedLists: StateFlow<Set<SavedList>> = trails.observeSavedLists(trailId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Long-distance routes this trail is a section of. */
    val partOf: StateFlow<List<LongDistanceSummary>> = longDistance.observeRoutesWithSection(trailId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The newest offline download made for this trail, if any. */
    val download: StateFlow<OfflineRegion?> = offline.observeRegions()
        .map { regions -> regions.filter { it.trailId == trailId }.maxByOrNull { it.createdAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The same layers as the main map, limited to what this account may see. */
    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _profile = MutableStateFlow<ProfileState>(ProfileState.Loading)
    val profile: StateFlow<ProfileState> = _profile.asStateFlow()
    private var profileJob: Job? = null
    private var profiledGeometryHash: Int? = null

    /** Measures the profile for [trail] once (again only if its line changes, or [force]). */
    fun loadProfile(trail: Trail, force: Boolean = false) {
        val hash = trail.geometry.hashCode()
        if (!force && hash == profiledGeometryHash && _profile.value != ProfileState.Unavailable) return
        profiledGeometryHash = hash
        profileJob?.cancel()
        _profile.value = ProfileState.Loading
        profileJob = viewModelScope.launch {
            val measured = TrailElevation.profile(context, trail.geometry)
            _profile.value = if (measured == null) ProfileState.Unavailable else ProfileState.Loaded(measured)
        }
    }

    fun setSaved(list: SavedList, saved: Boolean) {
        viewModelScope.launch { trails.setSaved(trailId, list, saved) }
    }

    /** Hands the trail's line to the download screen as a corridor; false if there's no line. */
    fun prepareDownload(trail: Trail): Boolean {
        if (trail.geometry.size < 2) return false
        offline.setDraft(OfflineDraft(trail.name, OfflineArea.Corridor(trail.geometry), trail.id))
        return true
    }

    companion object {
        /** The navigation argument (the trail route's `trailId`). */
        const val TRAIL_ID_KEY = "trailId"
    }
}
