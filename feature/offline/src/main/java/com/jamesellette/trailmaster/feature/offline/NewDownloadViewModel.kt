/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.MapLayer
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.OfflinePlan
import com.jamesellette.trailmaster.core.model.OfflinePlanner
import com.jamesellette.trailmaster.core.model.OfflineRegionSpec
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The choices on the download screen. */
data class DownloadChoices(
    val name: String,
    val layerIds: Set<String>,
    val includeElevation: Boolean,
    val minZoom: Int,
    val maxZoom: Int,
    val wifiOnly: Boolean,
)

@HiltViewModel
class NewDownloadViewModel @Inject constructor(
    private val repository: OfflineRegionRepository,
    private val preferences: UserPreferencesRepository,
    private val entitlements: EntitlementRepository,
) : ViewModel() {
    /** Layers this account may download (Pro-only layers need Pro). */
    val offerable: List<MapLayer> get() = offerableLayers.filter { it.availableTo(entitlements.tier.value) }

    /** Captured once: the screen works on this area even if another draft is set meanwhile. */
    val draft: OfflineDraft? = repository.draft.value

    private val _choices = MutableStateFlow(
        DownloadChoices(
            name = draft?.name.orEmpty(),
            layerIds = setOf(MapLayers.TOPO.id),
            includeElevation = true,
            minZoom = DEFAULT_MIN_ZOOM,
            maxZoom = OfflineRegionSpec.MAX_OFFLINE_ZOOM,
            wifiOnly = false,
        ),
    )
    val choices: StateFlow<DownloadChoices> = _choices.asStateFlow()

    /** Recomputed as the choices change (tile counting is quick, but not free for long routes). */
    val plan: StateFlow<OfflinePlan?> = _choices.map { c ->
        draft?.let { OfflinePlanner.plan(spec(c, it)) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // Start from the layers the map is showing, so the download looks like the map.
        viewModelScope.launch {
            val shown = preferences.preferences.first().mapLayers.layers
                .map { MapLayers.downloadedAs(it.id) }
                .filter { id -> offerable.any { it.id == id } }
                .toSet()
            if (shown.isNotEmpty()) _choices.update { it.copy(layerIds = shown) }
        }
    }

    fun setName(name: String) = _choices.update { it.copy(name = name.take(MAX_NAME)) }
    fun toggleLayer(id: String) = _choices.update { it.copy(layerIds = if (id in it.layerIds) it.layerIds - id else it.layerIds + id) }
    fun setElevation(on: Boolean) = _choices.update { it.copy(includeElevation = on) }
    fun setZooms(min: Int, max: Int) = _choices.update { it.copy(minZoom = min, maxZoom = max.coerceAtLeast(min)) }
    fun setWifiOnly(on: Boolean) = _choices.update { it.copy(wifiOnly = on) }

    fun start(onStarted: () -> Unit) {
        val d = draft ?: return
        val c = _choices.value
        viewModelScope.launch {
            repository.startDownload(spec(c, d), c.wifiOnly)
            repository.setDraft(null)
            onStarted()
        }
    }

    private fun spec(c: DownloadChoices, d: OfflineDraft) = OfflineRegionSpec(
        name = c.name.trim().ifEmpty { d.name },
        area = d.area,
        layerIds = c.layerIds,
        includeElevation = c.includeElevation,
        minZoom = c.minZoom,
        maxZoom = c.maxZoom,
        trailId = d.trailId,
    )

    companion object {
        const val DEFAULT_MIN_ZOOM = 10
        const val LOWEST_ZOOM = 6
        private const val MAX_NAME = 60

        /**
         * Tile layers that may be stored offline. Slope is shaded from elevation, so it's offered as part of that, and the
         * Winter map shares the Outdoors tiles, so it comes with Outdoors.
         */
        val offerableLayers = MapLayers.all.filter { it.bands.isNotEmpty() && it.offlineAllowed && !MapLayers.drawnOnPhone(it) && it.id != MapLayers.WINTER.id }
    }
}
