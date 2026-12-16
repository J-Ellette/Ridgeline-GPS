/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.routing.GeneratedLoop
import com.jamesellette.trailmaster.core.data.routing.LoopGenerator
import com.jamesellette.trailmaster.core.data.routing.LoopOutcome
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DayPlanning
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.PolylineCodec
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.RouteDrafts
import com.jamesellette.trailmaster.core.model.RoutingMode
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What kind of loop: hiking keeps to trails and paths; walking is happy on quiet roads and tracks. */
enum class LoopActivity(val mode: RoutingMode) { HIKING(RoutingMode.SNAP_TO_TRAILS), WALKING(RoutingMode.SNAP_TO_ROADS) }

data class GenerateHikeState(
    val start: GeoPoint? = null,
    /** No start given and no location known: the user needs to pick one. */
    val noStart: Boolean = false,
    val lengthMeters: Double = 6_437.0,
    val activity: LoopActivity = LoopActivity.HIKING,
    val attempt: Int = 0,
    val busy: Boolean = false,
    val loop: GeneratedLoop? = null,
    val profile: ProfileState = ProfileState.Loading,
    /** POIs within [POI_METERS] of the loop, with their distance along it. */
    val pois: List<Pair<Poi, Double>> = emptyList(),
    /** Routing data to download first (with a signal it's fetched by itself). */
    val missing: Set<String>? = null,
    val offline: Boolean = false,
    val failed: Boolean = false,
    val saved: Long? = null,
    /** Free members: loops left this month, once this visit has counted (null on Pro). */
    val freeLeft: Int? = null,
    /** Free members who've used this month's loops. */
    val limitReached: Boolean = false,
)

/**
 * "Generate a Hike" (Session 17B; Free [GenerateLimit.FREE_PER_MONTH] a month, Pro unlimited): a loop of a chosen length from a start (a point passed in, or the
 * user's last known position), rebuilt when the length or activity changes and on "Try another".
 */
@HiltViewModel
class GenerateHikeViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val generator: LoopGenerator,
    private val routingData: RoutingData,
    private val routes: RouteRepository,
    private val pois: PoiRepository,
    private val preferences: UserPreferencesRepository,
    private val entitlements: EntitlementRepository,
    private val allowance: GenerateAllowance,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(GenerateHikeState())
    val state: StateFlow<GenerateHikeState> = _state.asStateFlow()
    private var job: Job? = null

    /** This visit has used one of the month's free loops. */
    private var counted = false

    private fun pro() = entitlements.tier.value == AccessTier.PRO

    /** A path tapped on the map that isn't in the trail list (Session 22B): the loop follows it. */
    private val path: List<GeoPoint>? = savedState.get<String>(PATH_KEY)?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { PolylineCodec.decode(it) }.getOrNull() }?.takeIf { it.size >= 2 }

    val pace: StateFlow<HikingPace> = preferences.preferences.map { it.hikingPace }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikingPace.AVERAGE)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        val lat = savedState.get<Double>(LAT_KEY)?.takeIf { it in -90.0..90.0 }
        val lon = savedState.get<Double>(LON_KEY)?.takeIf { it in -180.0..180.0 }
        val start = if (lat != null && lon != null) GeoPoint(lat, lon) else lastKnown()
        viewModelScope.launch {
            // A sensible first length in the user's units: 4 mi or 6 km.
            val metric = preferences.preferences.first().unitSystem == UnitSystem.METRIC
            _state.update { it.copy(start = start, noStart = start == null, lengthMeters = if (metric) 6_000.0 else 6_437.0) }
            if (start != null) generate()
        }
    }

    /** The slider moved and was let go. */
    fun setLength(meters: Double) {
        _state.update { it.copy(lengthMeters = meters, attempt = 0) }
        generate()
    }

    fun setActivity(activity: LoopActivity) {
        if (activity == _state.value.activity) return
        _state.update { it.copy(activity = activity, attempt = 0) }
        generate()
    }

    fun tryAnother() {
        _state.update { it.copy(attempt = it.attempt + 1) }
        generate()
    }

    fun setPace(pace: HikingPace) {
        viewModelScope.launch { preferences.setHikingPace(pace) }
    }

    fun retry() = generate()

    private fun generate() {
        val s = _state.value
        val start = s.start ?: return
        if (!counted && !pro() && GenerateLimit.left(allowance.used()) == 0) {
            _state.update { it.copy(limitReached = true) }
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(busy = true, failed = false, missing = null, offline = false) }
            var outcome = generator.generate(start, s.lengthMeters, s.activity.mode, s.attempt, path)
            if (outcome is LoopOutcome.NeedsData) {
                // Like the route planner: fetch the area's routing data if there's a signal, then try again.
                if (!online()) {
                    _state.update { it.copy(busy = false, missing = outcome.tiles, offline = true) }
                    return@launch
                }
                _state.update { it.copy(missing = outcome.tiles) }
                try {
                    routingData.download(outcome.tiles)
                } catch (e: IOException) {
                    _state.update { it.copy(busy = false, failed = true) }
                    return@launch
                }
                _state.update { it.copy(missing = null) }
                outcome = generator.generate(start, s.lengthMeters, s.activity.mode, s.attempt, path)
            }
            when (outcome) {
                is LoopOutcome.Made -> {
                    val loop = outcome.loop
                    if (!counted && !pro()) {
                        counted = true
                        _state.update { it.copy(freeLeft = GenerateLimit.left(allowance.take())) }
                    }
                    _state.update { it.copy(loop = loop, profile = ProfileState.Loading, pois = emptyList(), busy = false) }
                    val line = loop.draft.line
                    val nearby = poisAlong(line)
                    val profile = TrailElevation.profile(context, line)
                    _state.update {
                        it.copy(pois = nearby, profile = if (profile == null) ProfileState.Unavailable else ProfileState.Loaded(profile))
                    }
                }
                is LoopOutcome.NeedsData -> _state.update { it.copy(busy = false, missing = outcome.tiles, failed = true) }
                LoopOutcome.None -> _state.update { it.copy(busy = false, loop = null, failed = true) }
            }
        }
    }

    private suspend fun poisAlong(line: List<GeoPoint>): List<Pair<Poi, Double>> {
        val box = BoundingBox.of(line) ?: return emptyList()
        val pad = 0.002
        val found = runCatching {
            pois.poisInArea(BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad), LOOP_POIS).first()
        }.getOrDefault(emptyList())
        val along = DayPlanning.cumulative(line)
        return found.mapNotNull { p -> DayPlanning.locate(line, along, p.point)?.takeIf { it.offMeters <= POI_METERS }?.let { p to it.alongMeters } }
            .sortedBy { it.second }
    }

    /** Saves the loop as a route in the Plan tab, named after its trail or its start. */
    fun save(name: String) {
        val loop = _state.value.loop ?: return
        viewModelScope.launch {
            val profile = (_state.value.profile as? ProfileState.Loaded)?.profile
            val now = Instant.now()
            val id = routes.save(
                Route(
                    name = name,
                    routingMode = _state.value.activity.mode,
                    geometry = loop.draft.line,
                    distanceMeters = loop.lengthMeters,
                    ascentMeters = profile?.ascentMeters ?: 0.0,
                    descentMeters = profile?.descentMeters ?: 0.0,
                    waypoints = RouteDrafts.waypoints(loop.draft),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            _state.update { it.copy(saved = id) }
        }
    }

    fun consumeSaved() = _state.update { it.copy(saved = null) }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): GeoPoint? {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }?.let { GeoPoint(it.latitude, it.longitude) }
    }

    companion object {
        const val LAT_KEY = "lat"
        const val LON_KEY = "lon"
        const val PATH_KEY = "path"
        const val POI_METERS = 100.0

        /** The hiker POIs worth listing along a loop. */
        val LOOP_POIS = setOf(
            PoiCategory.DRINKING_WATER, PoiCategory.SPRING, PoiCategory.VIEWPOINT, PoiCategory.PEAK, PoiCategory.SHELTER,
            PoiCategory.TOILET, PoiCategory.TRAILHEAD_PARKING, PoiCategory.STREAM_CROSSING, PoiCategory.BACKCOUNTRY_CAMPSITE,
            // Everyday places for town walks (Session 17D).
            PoiCategory.BUS_STOP, PoiCategory.CONVENIENCE_STORE, PoiCategory.RESTAURANT, PoiCategory.PARK,
            // Shops (Session D04).
            PoiCategory.GROCERY, PoiCategory.OUTFITTER, PoiCategory.GAS_STATION,
        )
    }
}
