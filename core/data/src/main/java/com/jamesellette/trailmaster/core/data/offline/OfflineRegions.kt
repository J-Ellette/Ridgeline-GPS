/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.offline

import com.jamesellette.trailmaster.core.model.RoutingTiles
import com.jamesellette.trailmaster.core.data.routing.RoutingDownloadScheduler
import com.jamesellette.trailmaster.core.data.routing.RoutingData
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import com.jamesellette.trailmaster.core.data.trails.TrailFiles
import com.jamesellette.trailmaster.core.data.trails.TrailRegionScheduler
import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.model.isLongDistance
import com.jamesellette.trailmaster.core.database.OfflineTileDao
import com.jamesellette.trailmaster.core.database.asEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.OfflineRegionDao
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.OfflineArea
import com.jamesellette.trailmaster.core.model.OfflinePlanner
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.OfflineRegionSpec
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * An area picked on the map or from a route, waiting for the user to choose what to download;
 * [trailId] when it is a trail's corridor, so the download keeps that trail on the phone.
 */
data class OfflineDraft(val name: String, val area: OfflineArea, val trailId: String? = null)

internal class RoomOfflineRegionRepository @Inject constructor(
    private val dao: OfflineRegionDao,
    private val tiles: OfflineTileDao,
    private val scheduler: OfflineDownloadScheduler,
    private val handoff: OfflineHandoff,
    private val network: TileNetwork,
    private val clock: Clock,
    private val trailFiles: TrailFiles,
    private val trailRegions: TrailRegionDao,
    private val trailScheduler: TrailRegionScheduler,
    private val routingData: RoutingData,
    private val routingScheduler: RoutingDownloadScheduler,
) : OfflineRegionRepository {
    override suspend fun latestMapVersion(): String? = withContext(Dispatchers.IO) { network.outdoorsMapVersion() }

    override fun observeRegions() = dao.observeAll().map { list -> list.map { it.asModel() } }
    override fun observeRegion(id: Long) = dao.observe(id).map { it?.asModel() }

    override suspend fun create(region: OfflineRegion): Long {
        val now = clock.instant()
        return dao.insert(region.copy(id = 0, createdAt = now, updatedAt = now).asEntity())
    }

    override suspend fun updateProgress(id: Long, status: DownloadStatus, downloadedBytes: Long) =
        dao.updateProgress(id, status, downloadedBytes, clock.instant())

    override suspend fun startDownload(spec: OfflineRegionSpec, wifiOnly: Boolean): Long {
        val plan = OfflinePlanner.plan(spec)
        require(!plan.isTooLarge) { "Region too large: ${plan.tileCount} tiles" }
        val area = spec.area
        val bounds = when (area) {
            is OfflineArea.Rectangle -> area.bounds
            is OfflineArea.Corridor -> BoundingBox.of(area.points)!!
        }
        val now = clock.instant()
        val id = dao.insert(
            OfflineRegion(
                name = spec.name,
                bounds = bounds,
                trailId = spec.trailId,
                minZoom = spec.minZoom,
                maxZoom = spec.maxZoom,
                layerIds = spec.layerIds.sorted(),
                status = DownloadStatus.QUEUED,
                sizeBytes = plan.estimatedBytes,
                createdAt = now,
                updatedAt = now,
                corridor = (area as? OfflineArea.Corridor)?.points,
                corridorBufferMeters = (area as? OfflineArea.Corridor)?.bufferMeters ?: OfflineArea.DEFAULT_CORRIDOR_METERS,
                includeElevation = spec.includeElevation,
                wifiOnly = wifiOnly,
                tileCount = plan.tileCount,
            ).asEntity(),
        )
        scheduler.start(id, wifiOnly)
        downloadTrailsFor(area, bounds, wifiOnly)
        // And the routing data, so routes snap to paths there with no signal (Session 15).
        routingScheduler.start(routingData.missing(RoutingTiles.forBounds(bounds)), wifiOnly)
        return id
    }

    /**
     * A map download comes with the trails and POIs (water, campsites, shelters) of the states it
     * covers, so they work offline too: any of those states not on the phone yet is downloaded.
     */
    private suspend fun downloadTrailsFor(area: OfflineArea, bounds: BoundingBox, wifiOnly: Boolean) {
        val manifest = runCatching { trailFiles.refresh() }.getOrNull() ?: return
        val covered = manifest.regions.filter { file ->
            !file.isLongDistance && when (area) {
                is OfflineArea.Rectangle -> file.bounds.intersects(bounds)
                is OfflineArea.Corridor -> area.points.any { it in file.bounds }
            }
        }
        covered.filter { trailRegions.get(it.code) == null }.forEach { trailScheduler.start(it.code, wifiOnly) }
    }

    override suspend fun pause(id: Long) {
        dao.setStatus(id, DownloadStatus.PAUSED, null, clock.instant())
        scheduler.stop(id)
    }

    override suspend fun resume(id: Long) {
        val region = dao.get(id) ?: return
        dao.setStatus(id, DownloadStatus.QUEUED, null, clock.instant())
        scheduler.start(id, region.wifiOnly)
    }

    override suspend fun refresh(id: Long) {
        val region = dao.get(id) ?: return
        tiles.resetRegion(id)
        dao.setCounts(id, 0, tiles.regionBytes(id))
        dao.setStatus(id, DownloadStatus.QUEUED, null, clock.instant())
        scheduler.start(id, region.wifiOnly, refresh = true)
    }

    override suspend fun delete(id: Long) {
        scheduler.stop(id)
        tiles.deleteRegion(id)
        dao.delete(id)
    }

    override val draft: StateFlow<OfflineDraft?> get() = handoff.draft
    override fun setDraft(draft: OfflineDraft?) {
        handoff.draft.value = draft
    }

    override val selectingArea: StateFlow<Boolean> get() = handoff.selectingArea
    override fun setSelectingArea(active: Boolean) {
        handoff.selectingArea.value = active
    }

    override val focus: StateFlow<BoundingBox?> get() = handoff.focus
    override fun showOnMap(bounds: BoundingBox?) {
        handoff.focus.value = bounds
    }
}

/** In-memory hand-offs between screens (the map, the 3D view and the Offline tab). */
@javax.inject.Singleton
internal class OfflineHandoff @Inject constructor() {
    val draft = MutableStateFlow<OfflineDraft?>(null)
    val selectingArea = MutableStateFlow(false)
    val focus = MutableStateFlow<BoundingBox?>(null)
}
