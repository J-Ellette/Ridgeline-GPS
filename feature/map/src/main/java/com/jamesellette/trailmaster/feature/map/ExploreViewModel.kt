package com.jamesellette.trailmaster.feature.map

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Trail
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Where the map camera is; kept across tab switches and process death. */
data class CameraSnapshot(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double = 0.0)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class ExploreViewModel @Inject constructor(
    repository: TrailRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val visibleBounds = MutableStateFlow<BoundingBox?>(null)

    /** Trails in (or near) the visible area, from the on-device database. */
    val trails: StateFlow<List<Trail>> = visibleBounds
        .filterNotNull()
        .debounce(250)
        .flatMapLatest { repository.trailsInArea(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
    }
}
