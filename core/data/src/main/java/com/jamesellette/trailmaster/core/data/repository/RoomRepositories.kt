/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.data.FtsQuery
import com.jamesellette.trailmaster.core.data.pois.StreamGauges
import com.jamesellette.trailmaster.core.database.TrailOrder
import com.jamesellette.trailmaster.core.database.asEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.HazardDao
import com.jamesellette.trailmaster.core.database.dao.PoiDao
import com.jamesellette.trailmaster.core.database.dao.RecentSearchDao
import com.jamesellette.trailmaster.core.database.dao.RecordingDao
import com.jamesellette.trailmaster.core.database.dao.RouteDao
import com.jamesellette.trailmaster.core.database.dao.SavedTrailDao
import com.jamesellette.trailmaster.core.database.dao.TrailDao
import com.jamesellette.trailmaster.core.database.entity.RecentSearchEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.SavedTrailEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject

// On-device implementations. Network sync layers on top of these in later sessions.

internal class RoomTrailRepository @Inject constructor(
    private val dao: TrailDao,
    private val recentSearches: RecentSearchDao,
    private val savedTrails: SavedTrailDao,
    private val clock: Clock,
) : TrailRepository {
    override fun observeTrail(id: String) = dao.observe(id).map { it?.asModel() }
    override fun observeTrailCount() = dao.observeCount()

    override fun search(query: String, limit: Int): Flow<List<Trail>> {
        val fts = FtsQuery.from(query) ?: return flowOf(emptyList())
        return dao.search(fts, limit).map { list -> list.map { it.asModel() } }
    }

    override fun trailsInArea(bounds: BoundingBox, limit: Int) = find(area = bounds, limit = limit)

    override fun find(filter: TrailFilter, area: BoundingBox?, text: String?, near: GeoPoint?, limit: Int): Flow<List<Trail>> {
        val fts = text?.takeIf { it.isNotBlank() }?.let { FtsQuery.from(it) ?: return flowOf(emptyList()) }
        val order = if (near != null) TrailOrder.NEAREST else TrailOrder.IN_AREA
        return dao.find(filter, area, fts, order, near, limit).map { list -> list.map { it.asModel() } }
    }

    override fun observeHasPermitData() = dao.observeHasPermitData()

    override fun observeRecentSearches(limit: Int) = recentSearches.observe(limit).map { list -> list.map { it.text } }

    override suspend fun addRecentSearch(text: String) {
        val trimmed = text.trim().take(MAX_SEARCH_LENGTH)
        if (trimmed.isNotEmpty()) recentSearches.add(RecentSearchEntity(trimmed, clock.instant()), KEEP_RECENT_SEARCHES)
    }

    override suspend fun clearRecentSearches() = recentSearches.clear()

    override suspend fun upsert(trails: List<Trail>) = dao.upsert(trails.map { it.asEntity() })

    override fun observeSpecies(trailId: String) = dao.observeSpecies(trailId).map { list -> list.map { it.asModel() } }

    override fun observeSavedLists(trailId: String) = savedTrails.observeLists(trailId).map { it.toSet() }

    override fun observeSavedTrails(list: SavedList) = savedTrails.observeTrails(list).map { rows -> rows.map { it.asModel() } }

    override suspend fun setSaved(trailId: String, list: SavedList, saved: Boolean) {
        if (saved) savedTrails.save(SavedTrailEntity(trailId, list, clock.instant())) else savedTrails.remove(trailId, list)
    }

    private companion object {
        const val KEEP_RECENT_SEARCHES = 20
        const val MAX_SEARCH_LENGTH = 100
    }
}

internal class RoomRouteRepository @Inject constructor(
    private val dao: RouteDao,
    private val clock: Clock,
) : RouteRepository {
    override fun observeRoutes() = dao.observeAll().map { list -> list.map { it.asModel() } }
    override fun observeRoute(id: Long) = dao.observe(id).map { it?.asModel() }

    override suspend fun save(route: Route): Long {
        val stamped = route.copy(updatedAt = clock.instant())
        return dao.save(
            stamped.asEntity(),
            stamped.waypoints.map { it.asEntity() },
            stamped.stages.map { it.asEntity() },
        )
    }

    override suspend fun delete(id: Long) = dao.delete(id)
}

internal class RoomPoiRepository @Inject constructor(
    private val dao: PoiDao,
    private val gauges: StreamGauges,
) : PoiRepository {
    override fun observePoi(id: String) = dao.observe(id).map { it?.asModel() }

    override fun poisInArea(bounds: BoundingBox, categories: Set<PoiCategory>, limit: Int): Flow<List<Poi>> {
        if (categories.isEmpty()) return flowOf(emptyList())
        return dao.inArea(bounds.south, bounds.west, bounds.north, bounds.east, categories, limit)
            .map { list -> list.map { it.asModel() } }
    }

    override fun observePoiCount() = dao.observeCount()

    override fun searchPois(text: String, near: GeoPoint?, limit: Int): Flow<List<Poi>> {
        val words = text.trim().replace("%", "").replace("_", "")
        if (words.length < 2) return flowOf(emptyList())
        val lat = near?.latitude ?: 39.5
        val lon = near?.longitude ?: -98.35
        return dao.search("%$words%", lat, lon, kotlin.math.cos(Math.toRadians(lat)), limit).map { list -> list.map { it.asModel() } }
    }

    override fun observeGauge(poiId: String) = dao.observeGauge(poiId).map { it?.asModel() }

    override suspend fun refreshGauge(poi: Poi): Boolean {
        val reading = gauges.nearest(poi.point) ?: return false
        dao.saveGauge(reading.asEntity(poi.id))
        return true
    }

    override suspend fun upsert(pois: List<Poi>) = dao.upsert(pois.map { it.asEntity() })
}

internal class RoomRecordingRepository @Inject constructor(
    private val dao: RecordingDao,
    private val clock: Clock,
) : RecordingRepository {
    override fun observeRecordings() = dao.observeAll().map { list -> list.map { it.asModel() } }
    override fun observeRecording(id: Long) = dao.observe(id).map { it?.asModel() }
    override fun observeTrackPoints(recordingId: Long) =
        dao.observeTrackPoints(recordingId).map { list -> list.map { it.asModel() } }

    override suspend fun start(name: String, routeId: Long?): Long = dao.insert(
        RecordingEntity(
            name = name,
            status = RecordingStatus.RECORDING,
            startedAt = clock.instant(),
            endedAt = null,
            distanceMeters = 0.0,
            movingTimeMillis = 0,
            ascentMeters = 0.0,
            descentMeters = 0.0,
            routeId = routeId,
            origin = ORIGIN_RECORDED,
        ),
    )

    override suspend fun update(recording: Recording) = dao.update(recording.asEntity())
    override suspend fun addTrackPoint(point: TrackPoint) {
        dao.insertTrackPoint(point.asEntity())
    }

    override suspend fun findUnfinished() = dao.findUnfinished()?.asModel()
    override suspend fun delete(id: Long) = dao.delete(id)

    override fun observeMarkers(recordingId: Long) =
        dao.observeMarkers(recordingId).map { list -> list.map { it.asModel() } }

    override suspend fun addMarker(marker: FieldMarker) = dao.insertMarker(marker.asEntity())
    override suspend fun deleteMarker(id: Long) = dao.deleteMarker(id)

    override suspend fun setHeartRates(byPointId: Map<Long, Int>) {
        byPointId.forEach { (id, bpm) -> dao.setHeartRate(id, bpm) }
    }
}

internal class RoomHazardRepository @Inject constructor(
    private val dao: HazardDao,
    private val clock: Clock,
) : HazardRepository {
    override fun activeHazards(bounds: BoundingBox) =
        dao.activeInArea(clock.instant(), bounds.south, bounds.west, bounds.north, bounds.east)
            .map { list -> list.map { it.asModel() } }

    override suspend fun report(hazard: Hazard) = dao.upsert(listOf(hazard.asEntity()))
    override suspend fun deleteExpired() = dao.deleteExpired(clock.instant())
    override fun observe(id: String) = dao.observe(id).map { it?.asModel() }
    override suspend fun get(id: String) = dao.get(id)?.asModel()
    override suspend fun delete(id: String) = dao.delete(id)
    override suspend fun unsent() = dao.unsynced().map { it.asModel() }.sortedBy { it.reportedAt }
    override suspend fun forgetMine() {
        dao.deleteMine()
    }

    override suspend fun replaceArea(bounds: BoundingBox, fetched: List<Hazard>) {
        // Never overwrite a report still waiting to be sent with the server's copy.
        val waiting = dao.unsynced().map { it.id }.toSet()
        dao.upsert(fetched.filter { it.id !in waiting }.map { it.copy(synced = true).asEntity() })
        // SQLite caps a query's arguments; past that, keep everything (it'll expire).
        val keep = fetched.map { it.id }
        if (keep.size < 900) {
            dao.deleteSyncedInAreaExcept(bounds.south, bounds.west, bounds.north, bounds.east, keep.ifEmpty { listOf("") })
        }
    }
}
