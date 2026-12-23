/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.data.trails.TrailAutoDownload
import com.jamesellette.trailmaster.core.data.trails.TrailRegionRepository
import com.jamesellette.trailmaster.core.model.TrailRegionState
import com.jamesellette.trailmaster.core.model.isLongDistance
import com.jamesellette.trailmaster.core.data.usermaps.UserMaps
import com.jamesellette.trailmaster.core.data.usermaps.UserMapException
import com.jamesellette.trailmaster.core.data.usermaps.UserMap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.model.GaugeReading
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.PoiGroup
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.model.LongDistanceSummary
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.HistoricSheet
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailFilter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.jamesellette.trailmaster.core.data.hazards.HazardsRepository
import com.jamesellette.trailmaster.core.model.AvalancheZone
import com.jamesellette.trailmaster.core.model.FirePerimeter
import java.time.Instant
import okhttp3.Request
import com.jamesellette.trailmaster.core.data.pois.StreamGauges
import com.jamesellette.trailmaster.core.model.FlowLevel
import com.jamesellette.trailmaster.core.model.FlowNormals

/** Where the map camera is; kept across tab switches and process death. */
data class CameraSnapshot(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double = 0.0)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExploreViewModel @Inject constructor(
    private val repository: TrailRepository,
    private val places: PlaceSearch,
    private val poiRepository: PoiRepository,
    private val recreation: com.jamesellette.trailmaster.core.data.hazards.RecreationCatalog,
    /** National park visitor centers and campgrounds (Session SP2). */
    private val parkPlaces: com.jamesellette.trailmaster.core.data.hazards.ParkPlaceCatalog,
    longDistance: LongDistanceRepository,
    private val preferences: UserPreferencesRepository,
    private val offline: OfflineRegionRepository,
    entitlements: EntitlementRepository,
    private val tileNetwork: TileNetwork,
    private val savedState: SavedStateHandle,
    private val userMapStore: UserMaps,
    private val autoTrails: TrailAutoDownload,
    trailRegions: TrailRegionRepository,
    private val hazards: HazardsRepository,
    private val streamGauges: StreamGauges,
) : ViewModel() {

    /**
     * The fire perimeters and avalanche zones (Session 21B), and the fire hotspots and air quality (21D),
     * saved on the phone, with when each was fetched.
     */
    data class AreaLayers(
        val firesAt: Instant? = null,
        val fires: List<FirePerimeter> = emptyList(),
        val avalancheAt: Instant? = null,
        val zones: List<AvalancheZone> = emptyList(),
        val hotspotsAt: Instant? = null,
        val hotspots: List<com.jamesellette.trailmaster.core.model.FireHotspot> = emptyList(),
        val airAt: Instant? = null,
        val air: List<com.jamesellette.trailmaster.core.model.AqiArea> = emptyList(),
    )

    val areaLayers: StateFlow<AreaLayers> = hazards.changes
        .mapLatest {
            val (firesAt, fires) = hazards.fires()
            val (avyAt, zones) = hazards.avalancheZones()
            val (spotsAt, spots) = hazards.hotspots()
            val (airAt, air) = hazards.airAreas()
            AreaLayers(firesAt, fires, avyAt, zones, spotsAt, spots, airAt, air)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AreaLayers())

    /** Fetches the US-wide layers in [which] if they're more than half an hour old. */
    fun refreshAreaLayers(which: Set<HazardsRepository.National>) {
        if (which.isEmpty()) return
        viewModelScope.launch { hazards.refreshNational(which) }
    }

    /** The time of the snow depth analysis, as its layer shows it. (The snow cover day follows a fixed rule.) */
    data class LiveTimes(val snowDepth: Instant? = null)

    private val _liveTimes = MutableStateFlow(LiveTimes())
    val liveTimes: StateFlow<LiveTimes> = _liveTimes.asStateFlow()

    /** Finds the dates of the live layers that are on, once each per screen. */
    fun loadLiveTimes(overlays: Set<String>) {
        val wantSnow = _liveTimes.value.snowDepth == null && MapLayers.SNOW_DEPTH.id in overlays
        if (!wantSnow) return
        viewModelScope.launch(Dispatchers.IO) {
            val client = tileNetwork.downloadClient
            run {
                val at = runCatching {
                    client.newCall(Request.Builder().url(SNOW_VALID_TIME_URL).build()).execute().use { r ->
                        Regex("""idp_validtime"\s*:\s*(\d+)""").find(r.body?.string().orEmpty())?.groupValues?.get(1)?.toLong()
                    }
                }.getOrNull()
                if (at != null) _liveTimes.value = _liveTimes.value.copy(snowDepth = Instant.ofEpochMilli(at))
            }
        }
    }

    /** States whose trails are downloading now (e.g. fetched by themselves for where the map is). */
    val fetchingTrails: StateFlow<List<String>> = trailRegions.observeRegions()
        .map { regions ->
            regions.filter { !it.isLongDistance && (it.state == TrailRegionState.QUEUED || it.state == TrailRegionState.DOWNLOADING) }
                .map { it.name }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val visibleBounds = MutableStateFlow<BoundingBox?>(null)

    private val _filter = MutableStateFlow(TrailFilter())

    /** The Explore filters; they apply to the map, the area list and search. */
    val filter: StateFlow<TrailFilter> = _filter.asStateFlow()

    fun setFilter(filter: TrailFilter) {
        _filter.value = filter
    }

    /**
     * Trails in the visible area passing the filters, from the on-device database: the ones mostly
     * in view first, then long ones passing through. Drawn on the map and listed as cards.
     */
    val trails: StateFlow<List<Trail>> = combine(visibleBounds.filterNotNull().debounce(250), _filter) { bounds, filter -> bounds to filter }
        .flatMapLatest { (bounds, filter) -> repository.find(filter, area = bounds, limit = EXPLORE_AREA_LIMIT) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** No installed trail has permit data yet, so the "no permit" filter is hidden. */
    val hasPermitData: StateFlow<Boolean> = repository.observeHasPermitData()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** Where search measures "nearest" from: the user if known, else the map centre. */
    private val searchOrigin = MutableStateFlow<GeoPoint?>(null)

    fun setQuery(text: String) {
        _query.value = text
    }

    fun setSearchOrigin(point: GeoPoint?) {
        searchOrigin.value = point ?: camera?.let { GeoPoint(it.lat, it.lon) }
    }

    /** Trails whose name or description matches, nearest first, passing the filters. Works offline. */
    val searchResults: StateFlow<List<Trail>> = combine(_query.debounce(150), _filter, searchOrigin) { q, f, o -> Triple(q, f, o) }
        .flatMapLatest { (q, f, o) -> if (q.isBlank()) flowOf(emptyList()) else repository.find(f, text = q, near = o, limit = SEARCH_LIMIT) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Peaks, campsites, springs, trailheads and towns on the phone that match, nearest first (offline). */
    val poiSearchResults: StateFlow<List<Poi>> = combine(_query.debounce(150), searchOrigin) { q, o -> q to o }
        .flatMapLatest { (q, o) -> poiRepository.searchPois(q, o) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Long-distance routes whose name matches (from the routes file; offline). */
    val routeResults: StateFlow<List<LongDistanceSummary>> = _query.debounce(150)
        .flatMapLatest { q ->
            // "mile 702" or "pct mile 702": each matching route, opened at that trail mile (Session 17C).
            val mile = MILE_QUERY.matchEntire(q.trim())
            if (mile == null) {
                longDistance.search(q)
            } else {
                val words = mile.groupValues[1].trim()
                val at = mile.groupValues[2].toDouble()
                longDistance.observeRoutes().map { all ->
                    all.filter { r -> r.hasTrailMiles && (words.isEmpty() || r.matches(words)) }.map { it.copy(atMile = at) }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Towns, parks and peaks from the phone's geocoder (online only). */
    val placeResults: StateFlow<List<Place>> = _query.debounce(PLACE_DEBOUNCE_MS)
        .mapLatest { q -> if (q.trim().length < MIN_PLACE_QUERY) emptyList() else places.find(q) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** How many trails are installed (search explains how to get some when there are none). */
    val trailCount: StateFlow<Int> = repository.observeTrailCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val recentSearches: StateFlow<List<String>> = repository.observeRecentSearches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Remembers what was searched once the user picks a result. */
    fun rememberSearch() {
        val text = _query.value
        if (text.isNotBlank()) viewModelScope.launch { repository.addRecentSearch(text) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { repository.clearRecentSearches() }
    }

    private val selectedId = MutableStateFlow<String?>(savedState[KEY_SELECTED])

    /** The trail picked on the map or from a list, highlighted with a card. */
    val selectedTrail: StateFlow<Trail?> = selectedId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repository.observeTrail(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun select(trailId: String?) {
        selectedId.value = trailId
        savedState[KEY_SELECTED] = trailId
        if (trailId != null) selectPoi(null)
    }

    // --- Hiker POIs (Session 13) ---

    private val zoom = MutableStateFlow(savedState.get<Double>(KEY_ZOOM) ?: 0.0)

    /** The POI chips switched on, kept between launches. */
    val poiGroups: StateFlow<Set<PoiGroup>> = preferences.preferences.map { it.poiGroups }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PoiGroup.DEFAULT)

    /** The side panels slid away to a tab (Session 23C3), kept between launches. */
    val hiddenPanels: StateFlow<Set<com.jamesellette.trailmaster.core.model.ExplorePanel>> = preferences.preferences.map { it.hiddenPanels }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun setPanelHidden(panel: com.jamesellette.trailmaster.core.model.ExplorePanel, hidden: Boolean) {
        viewModelScope.launch { preferences.setPanelHidden(panel, hidden) }
    }

    fun togglePoiGroup(group: PoiGroup) {
        viewModelScope.launch { preferences.updatePoiGroups { if (group in it) it - group else it + group } }
    }


    /** POIs in and around the view for the chips that are on; none when zoomed out too far to be useful. */
    val pois: StateFlow<List<Poi>> = combine(visibleBounds.filterNotNull().debounce(250), zoom, poiGroups) { b, z, g -> Triple(b, z, g) }
        .flatMapLatest { (bounds, z, groups) ->
            if (z < POI_MIN_ZOOM || groups.isEmpty()) return@flatMapLatest flowOf(emptyList())
            val area = bounds.grown(0.25)
            val categories = PoiGroup.categories(groups - PoiGroup.RECREATION) - PARK_CATEGORIES
            val local = if (categories.isEmpty()) flowOf(emptyList<Poi>()) else poiRepository.poisInArea(area, categories)
            val withFederal = if (PoiGroup.RECREATION !in groups) local else {
                combine(local, recreation.inArea(area, sites = z >= 14.0)) { other, federal -> other + federal }
            }
            // Session SP2: one marker for a park place also on Recreation.gov or OpenStreetMap.
            val parkKinds = PoiGroup.categories(groups).intersect(PARK_CATEGORIES)
            if (parkKinds.isEmpty()) withFederal else {
                combine(withFederal, parkPlaces.inArea(area, parkKinds)) { other, park ->
                    com.jamesellette.trailmaster.core.model.ParkPlaces.merge(park, other)
                }
            }
        }
        // Matching park places with thousands of others is too much for the main thread.
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val selectedPoiId = MutableStateFlow<String?>(savedState[KEY_SELECTED_POI])

    /** The POI tapped on the map, shown in a sheet. */
    val selectedPoi: StateFlow<Poi?> = selectedPoiId
        .flatMapLatest { id ->
            when {
                id == null -> flowOf(null)
                id.startsWith("ridb:") -> recreation.place(id)
                // The OpenStreetMap match is found on the map, so its credit comes from there.
                id.startsWith(com.jamesellette.trailmaster.core.model.ParkPlaces.PREFIX) -> combine(parkPlaces.place(id), pois) { place, shown ->
                    val osm = shown.firstOrNull { it.id == id }?.details?.get("osm")
                    if (place != null && osm != null) place.copy(details = place.details + ("osm" to osm)) else place
                }
                else -> poiRepository.observePoi(id)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun selectPoi(id: String?) {
        selectedPoiId.value = id
        savedState[KEY_SELECTED_POI] = id
        gaugeStatus.value = GaugeStatus.Idle
    }

    /** The cached gauge reading for the selected stream crossing. */
    val gauge: StateFlow<GaugeReading?> = selectedPoiId
        .flatMapLatest { id -> if (id == null) flowOf(null) else poiRepository.observeGauge(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val gaugeStatus = MutableStateFlow<GaugeStatus>(GaugeStatus.Idle)

    /** How the crossing's gauge compares with normal for the day (Session 21B); kept on the phone for offline. */
    val gaugeLevel: StateFlow<Pair<FlowLevel, FlowNormals>?> = gauge
        .mapLatest { r -> r?.let { runCatching { streamGauges.level(it) }.getOrNull() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Fetches the nearest gauge's latest reading for a crossing (online); the cache stays when offline. */
    fun refreshGauge(poi: Poi) {
        if (gaugeStatus.value == GaugeStatus.Loading) return
        gaugeStatus.value = GaugeStatus.Loading
        viewModelScope.launch {
            gaugeStatus.value = try {
                if (poiRepository.refreshGauge(poi)) GaugeStatus.Idle else GaugeStatus.NoGauge
            } catch (e: java.io.IOException) {
                GaugeStatus.Offline
            }
        }
    }

    private val _historicSheets = MutableStateFlow<List<HistoricSheet>>(emptyList())

    /** The sheets in the historic overlay, loaded the first time it's shown (for the "which map is this" label). */
    val historicSheets: StateFlow<List<HistoricSheet>> = _historicSheets.asStateFlow()

    /**
     * Loads the sheet list, trying again every so often until it arrives (e.g. the app started with no
     * signal and no saved copy). Runs while the caller's scope lives: the overlay being on.
     */
    suspend fun loadHistoricSheets() {
        while (_historicSheets.value.isEmpty()) {
            val sheets = withContext(Dispatchers.IO) { tileNetwork.historicSheets() }
            if (sheets.isNotEmpty()) _historicSheets.value = sheets else delay(SHEETS_RETRY_MS)
        }
    }

    /** What the account unlocks; the picker marks locked layers. */
    val tier: StateFlow<AccessTier> = entitlements.tier

    /** The saved choice, limited to the layers this account may see. */
    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The "pick an area to download" frame is showing (started from the Offline tab). */
    val selectingArea: StateFlow<Boolean> get() = offline.selectingArea

    /** An area to show, from "Show on map" in the Offline tab. */
    val focus: StateFlow<BoundingBox?> get() = offline.focus

    fun consumeFocus() = offline.showOnMap(null)

    fun cancelAreaSelection() = offline.setSelectingArea(false)

    /** Hands the framed area to the download screen. */
    fun confirmArea(bounds: BoundingBox, name: String) {
        offline.setDraft(OfflineDraft(name, OfflineArea.Rectangle(bounds)))
        offline.setSelectingArea(false)
    }

    /** MBTiles maps the user added (Session 14B). */
    val userMaps: StateFlow<List<UserMap>> = MapLayers.userMaps.map { userMapStore.all() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), userMapStore.all())

    private val _addingMap = MutableStateFlow(false)
    val addingMap: StateFlow<Boolean> = _addingMap.asStateFlow()

    /** The result of adding a map: shown once, then cleared. */
    private val _userMapEvents = MutableStateFlow<UserMapEvent?>(null)
    val userMapEvents: StateFlow<UserMapEvent?> = _userMapEvents.asStateFlow()

    fun consumeUserMapEvent() {
        _userMapEvents.value = null
    }

    fun userMapPreview(id: String) = userMapStore.preview(id)

    /** Adds an MBTiles file as a map and turns it on. */
    fun addUserMap(uri: Uri, displayName: String?) {
        if (_addingMap.value) return
        _addingMap.value = true
        viewModelScope.launch {
            _userMapEvents.value = try {
                val map = userMapStore.add(uri, displayName)
                updateLayers { if (map.overlay) it.copy(overlayIds = it.overlayIds + map.id) else it.withBase(map.id) }
                UserMapEvent.Added(map)
            } catch (e: UserMapException) {
                UserMapEvent.Failed(e.message.orEmpty())
            } catch (e: java.io.IOException) {
                UserMapEvent.Failed(e.message.orEmpty())
            } finally {
                _addingMap.value = false
            }
        }
    }

    /** Deletes a map the user added; if it was showing, the default base map takes its place. */
    fun removeUserMap(map: UserMap) {
        viewModelScope.launch {
            preferences.updateMapLayers {
                LayerSelection(
                    baseId = if (it.baseId == map.id) MapLayers.DEFAULT_SELECTION.baseId else it.baseId,
                    overlayIds = it.overlayIds - map.id,
                    carrier = it.carrier,
                )
            }
            userMapStore.remove(map.id)
        }
    }

    /** Moves a map between the base maps and the overlays, keeping it on if it was. */
    fun setUserMapOverlay(map: UserMap, overlay: Boolean) {
        viewModelScope.launch {
            val shown = layers.value?.let { it.baseId == map.id || map.id in it.overlayIds } == true
            preferences.updateMapLayers {
                val cleared = LayerSelection(
                    baseId = if (it.baseId == map.id) MapLayers.DEFAULT_SELECTION.baseId else it.baseId,
                    overlayIds = it.overlayIds - map.id,
                    carrier = it.carrier,
                )
                when {
                    !shown -> cleared
                    overlay -> cleared.copy(overlayIds = cleared.overlayIds + map.id)
                    else -> cleared.withBase(map.id)
                }
            }
            userMapStore.setOverlay(map.id, overlay)
        }
    }

    fun selectBase(id: String) = updateLayers { it.withBase(id) }

    fun toggleOverlay(id: String) = updateLayers { it.toggle(id) }

    fun selectCarrier(carrier: String?) = updateLayers { it.copy(carrier = carrier) }

    // Applied to the stored selection, not the one on screen, so taps made before the last one
    // is saved aren't lost.
    private fun updateLayers(change: (LayerSelection) -> LayerSelection) {
        viewModelScope.launch { preferences.updateMapLayers(change) }
    }

    val camera: CameraSnapshot?
        get() {
            val lat = savedState.get<Double>(KEY_LAT) ?: return null
            val lon = savedState.get<Double>(KEY_LON) ?: return null
            return CameraSnapshot(lat, lon, savedState[KEY_ZOOM] ?: MapStyle.DEFAULT_ZOOM, savedState[KEY_BEARING] ?: 0.0)
        }

    /** True once the map has jumped to the user's position, so it doesn't jump again on return. */
    var hasCenteredOnUser: Boolean
        get() = savedState[KEY_CENTERED] ?: false
        set(value) {
            savedState[KEY_CENTERED] = value
        }

    /** The location permission dialog has been shown (once per screen state, not on every return). */
    var askedForLocation: Boolean
        get() = savedState[KEY_ASKED] ?: false
        set(value) {
            savedState[KEY_ASKED] = value
        }

    /** The user said no at least once; if Android stops asking, the button opens settings instead. */
    var locationDenied: Boolean
        get() = savedState[KEY_DENIED] ?: false
        set(value) {
            savedState[KEY_DENIED] = value
        }

    fun onCameraIdle(snapshot: CameraSnapshot, bounds: BoundingBox?) {
        savedState[KEY_LAT] = snapshot.lat
        savedState[KEY_LON] = snapshot.lon
        savedState[KEY_ZOOM] = snapshot.zoom
        savedState[KEY_BEARING] = snapshot.bearing
        if (bounds != null) visibleBounds.value = bounds
        zoom.value = snapshot.zoom
        // Browsing somewhere new with a signal brings that state's trails (Session 15 follow-up).
        viewModelScope.launch { autoTrails.onView(GeoPoint(snapshot.lat, snapshot.lon), snapshot.zoom) }
    }

    private companion object {
        private const val SNOW_VALID_TIME_URL =
            "https://mapservices.weather.noaa.gov/raster/rest/services/snow/NOHRSC_Snow_Analysis/MapServer/2/query?where=1%3D1&outFields=idp_validtime&returnGeometry=false&f=json"
        const val KEY_LAT = "camera.lat"
        const val KEY_LON = "camera.lon"
        const val KEY_ZOOM = "camera.zoom"
        const val KEY_BEARING = "camera.bearing"
        const val KEY_CENTERED = "camera.centeredOnUser"
        const val KEY_ASKED = "location.asked"
        const val KEY_DENIED = "location.denied"
        const val SHEETS_RETRY_MS = 30_000L
        const val KEY_SELECTED = "explore.selected"
        const val KEY_SELECTED_POI = "explore.selectedPoi"
        /** POIs show from here in (a valley's worth of map); zoomed out, there are too many to be useful. */
        const val POI_MIN_ZOOM = 10.0
        private val PARK_CATEGORIES = setOf(PoiCategory.NPS_VISITOR_CENTER, PoiCategory.NPS_CAMPGROUND)
        const val SEARCH_LIMIT = 50
        const val PLACE_DEBOUNCE_MS = 500L
        const val MIN_PLACE_QUERY = 3
        private val MILE_QUERY = Regex("""(?i)(.*?)\s*\b(?:mile|mi)\s*(\d{1,4}(?:\.\d+)?)""")

        /** "pct", "AT", "pacific crest", "continental divide": the route's ID, its initials or words of its name. */
        private fun LongDistanceSummary.matches(words: String): Boolean {
            val w = words.lowercase()
            val initials = name.split(' ').filter { it.isNotBlank() }.joinToString("") { it.first().lowercase() }
            return w == id.lowercase() || w == initials || name.lowercase().contains(w) || officialName?.lowercase()?.contains(w) == true
        }
    }
}

/** Fetching a crossing's gauge reading. */
sealed interface GaugeStatus {
    data object Idle : GaugeStatus
    data object Loading : GaugeStatus
    /** No signal or USGS didn't answer: the cached reading (if any) stays. */
    data object Offline : GaugeStatus
    /** No gauge with a recent reading within about 15 km. */
    data object NoGauge : GaugeStatus
}

/** The box grown by [fraction] of its size on every side (so POIs just off screen are ready to pan to). */
internal fun BoundingBox.grown(fraction: Double): BoundingBox {
    val dLat = (north - south) * fraction
    val dLon = (east - west) * fraction
    return BoundingBox((south - dLat).coerceAtLeast(-90.0), (west - dLon).coerceAtLeast(-180.0), (north + dLat).coerceAtMost(90.0), (east + dLon).coerceAtMost(180.0))
}

/** What happened when the user added a map file. */
sealed interface UserMapEvent {
    data class Added(val map: UserMap) : UserMapEvent
    data class Failed(val message: String) : UserMapEvent
}
