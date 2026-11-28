package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.data.FtsQuery
import com.jamesellette.trailmaster.core.database.asEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.HazardDao
import com.jamesellette.trailmaster.core.database.dao.OfflineRegionDao
import com.jamesellette.trailmaster.core.database.dao.PoiDao
import com.jamesellette.trailmaster.core.database.dao.RecordingDao
import com.jamesellette.trailmaster.core.database.dao.RouteDao
import com.jamesellette.trailmaster.core.database.dao.TrailDao
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject

// On-device implementations. Network sync layers on top of these in later sessions.

internal class RoomTrailRepository @Inject constructor(
    private val dao: TrailDao,
) : TrailRepository {
    override fun observeTrail(id: String) = dao.observe(id).map { it?.asModel() }
    override fun observeTrailCount() = dao.observeCount()

    override fun search(query: String, limit: Int): Flow<List<Trail>> {
        val fts = FtsQuery.from(query) ?: return flowOf(emptyList())
        return dao.search(fts, limit).map { list -> list.map { it.asModel() } }
    }

    override fun trailsInArea(bounds: BoundingBox, limit: Int) =
        dao.inArea(bounds.south, bounds.west, bounds.north, bounds.east, limit).map { list -> list.map { it.asModel() } }

    override suspend fun upsert(trails: List<Trail>) = dao.upsert(trails.map { it.asEntity() })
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
) : PoiRepository {
    override fun observePoi(id: String) = dao.observe(id).map { it?.asModel() }

    override fun poisInArea(bounds: BoundingBox, categories: Set<PoiCategory>): Flow<List<Poi>> {
        if (categories.isEmpty()) return flowOf(emptyList())
        return dao.inArea(bounds.south, bounds.west, bounds.north, bounds.east, categories)
            .map { list -> list.map { it.asModel() } }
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
        ),
    )

    override suspend fun update(recording: Recording) = dao.update(recording.asEntity())
    override suspend fun addTrackPoint(point: TrackPoint) {
        dao.insertTrackPoint(point.asEntity())
    }

    override suspend fun findUnfinished() = dao.findUnfinished()?.asModel()
    override suspend fun delete(id: Long) = dao.delete(id)
}

internal class RoomOfflineRegionRepository @Inject constructor(
    private val dao: OfflineRegionDao,
    private val clock: Clock,
) : OfflineRegionRepository {
    override fun observeRegions() = dao.observeAll().map { list -> list.map { it.asModel() } }
    override fun observeRegion(id: Long) = dao.observe(id).map { it?.asModel() }

    override suspend fun create(region: OfflineRegion): Long {
        val now = clock.instant()
        return dao.insert(region.copy(id = 0, createdAt = now, updatedAt = now).asEntity())
    }

    override suspend fun updateProgress(id: Long, status: DownloadStatus, downloadedBytes: Long) =
        dao.updateProgress(id, status, downloadedBytes, clock.instant())

    override suspend fun delete(id: Long) = dao.delete(id)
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
}
