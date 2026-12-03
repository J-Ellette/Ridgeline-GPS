/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.offline

import com.jamesellette.trailmaster.core.data.routing.RoutingData
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.OfflineDraft
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.trails.TrailRegionRepository
import com.jamesellette.trailmaster.core.model.GpxFormatException
import com.jamesellette.trailmaster.core.model.GpxParser
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.TrailRegion
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class OfflineViewModel @Inject constructor(
    private val repository: OfflineRegionRepository,
    private val trails: TrailRegionRepository,
    @param:ApplicationContext private val context: Context,
    private val routing: RoutingData,
    private val autoTrails: com.jamesellette.trailmaster.core.data.trails.TrailAutoDownload,
) : ViewModel() {
    /** States' trails download by themselves where the user browses (on by default). */
    val autoTrailsOn: StateFlow<Boolean> = autoTrails.enabled

    fun setAutoTrails(on: Boolean) = autoTrails.setEnabled(on)

    /** Routing tiles on the phone (Session 15): name to bytes. */
    val routingTiles: StateFlow<Map<String, Long>> = routing.installed

    fun deleteRoutingData() = routing.deleteAll()

    /** Null until the database has answered, so the empty state doesn't flash. */
    val regions: StateFlow<List<OfflineRegion>?> = repository.observeRegions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The current Outdoors map version, to offer updates for regions holding an older one. */
    private val _latestMapVersion = MutableStateFlow<String?>(null)
    val latestMapVersion: StateFlow<String?> = _latestMapVersion.asStateFlow()

    /** Trail files: every state on the host, with what's installed. */
    val trailRegions: StateFlow<List<TrailRegion>> = trails.observeRegions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { _latestMapVersion.value = repository.latestMapVersion() }
        refreshTrailList()
    }

    fun refreshTrailList() = launch { trails.refresh() }
    fun downloadTrails(code: String) = trails.download(code)
    fun deleteTrails(code: String) = launch { trails.remove(code) }

    private val _gpxError = MutableStateFlow(false)
    val gpxError: StateFlow<Boolean> = _gpxError.asStateFlow()

    fun pause(id: Long) = launch { repository.pause(id) }
    fun resume(id: Long) = launch { repository.resume(id) }
    fun refresh(id: Long) = launch { repository.refresh(id) }
    fun delete(id: Long) = launch { repository.delete(id) }

    fun showOnMap(region: OfflineRegion) = repository.showOnMap(region.bounds)

    /** The map shows its "pick an area" frame. */
    fun pickAreaOnMap() = repository.setSelectingArea(true)

    /** Reads a GPX file into a corridor draft; [onReady] opens the download screen. */
    fun corridorFromGpx(uri: Uri, onReady: () -> Unit) {
        viewModelScope.launch {
            val route = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)?.use { GpxParser.parse(it) }
                } catch (e: GpxFormatException) {
                    null
                } catch (e: IOException) {
                    null
                } catch (e: SecurityException) {
                    null
                }
            }
            if (route == null) {
                _gpxError.value = true
                return@launch
            }
            _gpxError.value = false
            repository.setDraft(OfflineDraft(route.name ?: context.getString(R.string.offline_route_unnamed), OfflineArea.Corridor(route.points)))
            onReady()
        }
    }

    fun dismissGpxError() {
        _gpxError.value = false
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
