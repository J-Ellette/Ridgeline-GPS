/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.HistoricSheet
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.Trail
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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the map camera is; kept across tab switches and process death. */
data class CameraSnapshot(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double = 0.0)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExploreViewModel @Inject constructor(
    repository: TrailRepository,
    private val preferences: UserPreferencesRepository,
    private val offline: OfflineRegionRepository,
    entitlements: EntitlementRepository,
    private val tileNetwork: TileNetwork,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val visibleBounds = MutableStateFlow<BoundingBox?>(null)

    /** Trails in (or near) the visible area, from the on-device database. */
    val trails: StateFlow<List<Trail>> = visibleBounds
        .filterNotNull()
        .debounce(250)
        .flatMapLatest { repository.trailsInArea(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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

    fun selectBase(id: String) = updateLayers { it.withBase(id) }

    fun toggleOverlay(id: String) = updateLayers { it.toggle(id) }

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
    }

    private companion object {
        const val KEY_LAT = "camera.lat"
        const val KEY_LON = "camera.lon"
        const val KEY_ZOOM = "camera.zoom"
        const val KEY_BEARING = "camera.bearing"
        const val KEY_CENTERED = "camera.centeredOnUser"
        const val KEY_ASKED = "location.asked"
        const val KEY_DENIED = "location.denied"
        const val SHEETS_RETRY_MS = 30_000L
    }
}
