/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.jamesellette.trailmaster.feature.trails

import com.jamesellette.trailmaster.feature.map.ProfileState
import java.io.File
import com.jamesellette.trailmaster.core.interop.GeoFormat
import com.jamesellette.trailmaster.core.data.library.LibraryFiles
import com.jamesellette.trailmaster.core.data.library.Exports
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.model.AlongLine
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiGroup
import com.jamesellette.trailmaster.core.model.alongLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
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
import kotlinx.coroutines.flow.distinctUntilChanged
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

@HiltViewModel
class TrailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val trails: TrailRepository,
    longDistance: LongDistanceRepository,
    pois: PoiRepository,
    private val offline: OfflineRegionRepository,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
    private val exports: Exports,
    /** "Start hike" (Session 20A). */
    val startHike: com.jamesellette.trailmaster.core.data.navigation.StartHike,
    /** Hazards hikers reported along it (Session 23). */
    private val hazardStore: com.jamesellette.trailmaster.core.data.repository.HazardRepository,
    private val hazardReports: com.jamesellette.trailmaster.core.integration.locator.HazardReportRepository,
    /** Community water reports along it (Session 23F). */
    private val waterReports: com.jamesellette.trailmaster.core.integration.locator.WaterReportRepository,
    private val clock: java.time.Clock,
    /** Trail completion (Session 23G). */
    progressRepository: com.jamesellette.trailmaster.core.data.story.TrailProgressRepository,
    private val recordings: com.jamesellette.trailmaster.core.data.repository.RecordingRepository,
    private val recFacilities: com.jamesellette.trailmaster.core.data.hazards.RecreationCatalog,
    /** The state's park agency on state park land (Session SP1). */
    private val stateParkLookup: com.jamesellette.trailmaster.core.data.trails.StateParkLookup,
    /** National park visitor centers and campgrounds (Session SP2). */
    private val parkCatalog: com.jamesellette.trailmaster.core.data.hazards.ParkPlaceCatalog,
) : ViewModel() {
    val trailId: String = checkNotNull(savedState.get<String>(TRAIL_ID_KEY)) { "TrailViewModel needs a trailId" }

    /** R1. Read the offline catalog, including entrances on trails with no land-manager tag. */
    val facilities: StateFlow<List<com.jamesellette.trailmaster.core.model.RecFacility>> = trails.observeTrail(trailId)
        .map { it?.start }
        .distinctUntilChanged()
        .flatMapLatest { start -> if (start == null) flowOf(emptyList()) else recFacilities.nearby(start) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** National park visitor centers and campgrounds near the start (Session SP2); works offline. */
    val parkPlaces: StateFlow<List<com.jamesellette.trailmaster.core.model.NearbyParkPlace>> = trails.observeTrail(trailId)
        .map { it?.start }
        .distinctUntilChanged()
        .flatMapLatest { start -> if (start == null) flowOf(emptyList()) else parkCatalog.nearby(start) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The state park agency, on state park land only (Session SP1); works offline. */
    val statePark: StateFlow<com.jamesellette.trailmaster.core.model.StateParkAgency?> = trails.observeTrail(trailId)
        .map { trail -> trail?.let { stateParkLookup.forTrail(it) } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How much of this trail this phone's hikes have walked (Session 23G); null if none of it. */
    val progress: StateFlow<com.jamesellette.trailmaster.core.model.TrailProgress?> = progressRepository.observe(trailId)
        .map { p -> p?.takeIf { it.share > 0 } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Whether the hike that finished the trail is still on the phone. */
    fun recordingExists(id: Long?): kotlinx.coroutines.flow.Flow<Boolean> =
        if (id == null) kotlinx.coroutines.flow.flowOf(false) else recordings.observeRecording(id).map { it != null }

    val trail: StateFlow<TrailState> = trails.observeTrail(trailId)
        .map { if (it == null) TrailState.Missing else TrailState.Loaded(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrailState.Loading)

    val species: StateFlow<List<TrailSpecies>> = trails.observeSpecies(trailId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedLists: StateFlow<Set<SavedList>> = trails.observeSavedLists(trailId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Water, campsites, shelters, crossings and (Session 17D) bus stops, shops, cafés and parks within 300 m of the trail, in order from its start. */
    val alongTrail: StateFlow<List<Pair<Poi, AlongLine>>> = trails.observeTrail(trailId)
        .flatMapLatest { trail ->
            if (trail == null || trail.geometry.size < 2) return@flatMapLatest flowOf(emptyList())
            val b = trail.bounds
            val pad = 0.004 // about 400 m
            val area = BoundingBox(b.south - pad, b.west - pad, b.north + pad, b.east + pad)
            pois.poisInArea(area, PoiGroup.categories(ALONG_GROUPS)).map { list ->
                list.mapNotNull { poi ->
                    // The nearest of the main line and its branches.
                    val near = (listOf(trail.geometry) + trail.branches).mapNotNull { alongLine(it, poi.point) }.minByOrNull { it.offMeters }
                    near?.takeIf { it.offMeters <= ALONG_MAX_OFF_METERS }?.let { poi to it }
                }.sortedBy { it.second.alongMeters }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Reports within 150 m of the trail (Session 23), in order from its start; read from the server once per visit. */
    val hazardsAlong: StateFlow<List<com.jamesellette.trailmaster.core.model.HazardNear>> = trails.observeTrail(trailId)
        .flatMapLatest { trail ->
            if (trail == null || trail.geometry.size < 2) return@flatMapLatest flowOf(emptyList())
            val b = trail.bounds
            val pad = 0.003 // about 300 m
            val area = BoundingBox(b.south - pad, b.west - pad, b.north + pad, b.east + pad)
            if (hazardsFetched != trail.id) {
                hazardsFetched = trail.id
                viewModelScope.launch { runCatching { hazardReports.refreshArea(area) } }
            }
            hazardStore.activeHazards(area).map { list ->
                (listOf(trail.geometry) + trail.branches)
                    .flatMap { line -> com.jamesellette.trailmaster.core.model.HazardReports.along(line, list, clock.instant()) }
                    .groupBy { it.hazard.id }.values.map { same -> same.minBy { it.offMeters } }
                    .sortedBy { it.alongMeters }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var hazardsFetched: String? = null

    /** The latest report on each water source along the trail (Session 23F), read from the server once per visit. */
    val waterAlong: StateFlow<List<com.jamesellette.trailmaster.core.model.WaterNear>> = trails.observeTrail(trailId)
        .flatMapLatest { trail ->
            if (trail == null || trail.geometry.size < 2) return@flatMapLatest flowOf(emptyList())
            val b = trail.bounds
            val pad = 0.004
            val area = BoundingBox(b.south - pad, b.west - pad, b.north + pad, b.east + pad)
            if (waterFetched != trail.id) {
                waterFetched = trail.id
                viewModelScope.launch { runCatching { waterReports.refreshArea(area) } }
            }
            combine(alongTrail, waterReports.reports(area)) { along, reports ->
                val latest = com.jamesellette.trailmaster.core.model.WaterReports.latest(along.map { it.first }, reports, clock.instant())
                along.mapNotNull { (poi, at) -> latest[poi.id]?.let { com.jamesellette.trailmaster.core.model.WaterNear(poi, at.alongMeters, it) } }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private var waterFetched: String? = null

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

    /** The trail as a file in [format], for the share sheet. */
    suspend fun export(trail: Trail, format: GeoFormat): File = exports.write(LibraryFiles.trailFile(trail), format, trail.name)

    companion object {
        /** The navigation argument (the trail route's `trailId`). */
        const val TRAIL_ID_KEY = "trailId"
        private const val ALONG_MAX_OFF_METERS = 300.0
        private val ALONG_GROUPS = setOf(PoiGroup.WATER, PoiGroup.CAMPING, PoiGroup.SHELTERS, PoiGroup.CROSSINGS, PoiGroup.AROUND_TOWN)
    }
}
