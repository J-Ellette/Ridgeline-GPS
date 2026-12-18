/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.terrain

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.feature.map.R
import com.jamesellette.trailmaster.core.model.GpxFormatException
import com.jamesellette.trailmaster.core.model.GpxParser
import com.jamesellette.trailmaster.core.model.GpxRoute
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.LayerSelection
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The route the flyover follows. */
sealed interface FlyoverRoute {
    data object None : FlyoverRoute
    data object Loading : FlyoverRoute
    data class Loaded(val route: GpxRoute) : FlyoverRoute
    data object Unreadable : FlyoverRoute
}

@HiltViewModel
class Terrain3DViewModel @Inject constructor(
    private val preferences: UserPreferencesRepository,
    private val offline: OfflineRegionRepository,
    private val trails: TrailRepository,
    private val longDistance: LongDistanceRepository,
    savedState: SavedStateHandle,
    entitlements: EntitlementRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    /** The same layer choice as the 2D map. */
    /** What the account unlocks; the picker marks locked layers. */
    val tier: StateFlow<AccessTier> = entitlements.tier

    /** The saved choice, limited to the layers this account may see. */
    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _route = MutableStateFlow<FlyoverRoute>(FlyoverRoute.None)
    val route: StateFlow<FlyoverRoute> = _route.asStateFlow()

    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    /** Opened from a trail's page: fly its stored line, no GPX file involved. */
    private var trailId: String? = savedState.get<String>(TRAIL_ID_KEY)

    init {
        if (loadSampleForTest.getAndSet(false)) load { context.assets.open(SAMPLE_ROUTE_ASSET) }
        // Opened from a long-distance route's stage: fly that stretch of the route, the way it's walked.
        savedState.get<String>(ROUTE_ID_KEY)?.let { routeId ->
            val from = savedState.get<Double>(FROM_KEY) ?: 0.0
            val to = savedState.get<Double>(TO_KEY) ?: Double.MAX_VALUE
            val reversed = savedState.get<Boolean>(REVERSED_KEY) ?: false
            _route.value = FlyoverRoute.Loading
            viewModelScope.launch {
                val route = longDistance.observeRoute(routeId).first()
                val line = route?.lineBetween(from, minOf(to, route.lengthMeters)).orEmpty().let { if (reversed) it.asReversed() else it }
                _route.value = if (route != null && line.size >= 2) FlyoverRoute.Loaded(GpxRoute(route.name, line)) else FlyoverRoute.Unreadable
            }
        }
        trailId?.let { id ->
            _route.value = FlyoverRoute.Loading
            viewModelScope.launch {
                val trail = trails.observeTrail(id).first()
                _route.value = if (trail != null && trail.geometry.size >= 2) {
                    FlyoverRoute.Loaded(GpxRoute(trail.name, trail.geometry))
                } else {
                    FlyoverRoute.Unreadable
                }
            }
        }
    }

    fun selectBase(id: String) {
        viewModelScope.launch { preferences.updateMapLayers { it.withBase(id) } }
    }

    fun toggleOverlay(id: String) {
        viewModelScope.launch { preferences.updateMapLayers { it.toggle(id) } }
    }

    fun loadGpx(uri: Uri) = load { context.contentResolver.openInputStream(uri) ?: throw IOException("Can't open $uri") }

    /** Hands the loaded route to the offline download screen as a corridor. */
    fun downloadRoute(): Boolean {
        val loaded = (_route.value as? FlyoverRoute.Loaded)?.route ?: return false
        offline.setDraft(OfflineDraft(loaded.name ?: context.getString(R.string.flyover_unnamed), OfflineArea.Corridor(loaded.points), trailId))
        return true
    }

    fun clearRoute() {
        trailId = null
        _route.value = FlyoverRoute.None
    }

    /** One of [SPEEDS], picked from the speed menu. */
    fun setSpeed(speed: Float) {
        if (speed in SPEEDS) _speed.value = speed
    }

    private fun load(open: () -> InputStream) {
        trailId = null
        _route.value = FlyoverRoute.Loading
        viewModelScope.launch {
            _route.value = withContext(Dispatchers.IO) {
                try {
                    open().use { FlyoverRoute.Loaded(GpxParser.parse(it)) }
                } catch (e: GpxFormatException) {
                    FlyoverRoute.Unreadable
                } catch (e: IOException) {
                    FlyoverRoute.Unreadable
                } catch (e: SecurityException) {
                    FlyoverRoute.Unreadable
                }
            }
        }
    }

    companion object {
        /** One-shot fixture for instrumentation. No sample picker in the app. */
        @androidx.annotation.VisibleForTesting
        val loadSampleForTest = java.util.concurrent.atomic.AtomicBoolean()
        const val SAMPLE_ROUTE_ASSET = "routes/mount-sanitas.gpx"

        /** The navigation argument naming the trail to fly (the 3D route's `trailId`). */
        const val TRAIL_ID_KEY = "trailId"
        const val ROUTE_ID_KEY = "routeId"
        const val FROM_KEY = "fromMeters"
        const val TO_KEY = "toMeters"
        const val REVERSED_KEY = "reversed"
        /** Times the normal pace (about 110 m of trail a second at 1×). */
        val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 2f, 3f, 4f)
    }
}
