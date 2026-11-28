package com.jamesellette.trailmaster.core.data.repository

import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.Trail
import kotlinx.coroutines.flow.Flow

interface TrailRepository {
    fun observeTrail(id: String): Flow<Trail?>
    fun observeTrailCount(): Flow<Int>

    /** Offline full-text search over trail names and descriptions. */
    fun search(query: String, limit: Int = 50): Flow<List<Trail>>
    fun trailsInArea(bounds: BoundingBox, limit: Int = 200): Flow<List<Trail>>
    suspend fun upsert(trails: List<Trail>)
}

interface RouteRepository {
    /** Route summaries, without waypoints or stages. */
    fun observeRoutes(): Flow<List<Route>>
    fun observeRoute(id: Long): Flow<Route?>

    /** Inserts or updates the route with its waypoints and stages. Returns its ID. */
    suspend fun save(route: Route): Long
    suspend fun delete(id: Long)
}

interface PoiRepository {
    fun observePoi(id: String): Flow<Poi?>
    fun poisInArea(bounds: BoundingBox, categories: Set<PoiCategory> = PoiCategory.entries.toSet()): Flow<List<Poi>>
    suspend fun upsert(pois: List<Poi>)
}

interface RecordingRepository {
    fun observeRecordings(): Flow<List<Recording>>
    fun observeRecording(id: Long): Flow<Recording?>
    fun observeTrackPoints(recordingId: Long): Flow<List<TrackPoint>>

    /** Starts a new recording in the RECORDING state. Returns its ID. */
    suspend fun start(name: String, routeId: Long? = null): Long
    suspend fun update(recording: Recording)
    suspend fun addTrackPoint(point: TrackPoint)

    /** A recording left RECORDING or PAUSED, e.g. after a crash, for resuming. */
    suspend fun findUnfinished(): Recording?
    suspend fun delete(id: Long)
}

interface OfflineRegionRepository {
    fun observeRegions(): Flow<List<OfflineRegion>>
    fun observeRegion(id: Long): Flow<OfflineRegion?>
    suspend fun create(region: OfflineRegion): Long
    suspend fun updateProgress(id: Long, status: DownloadStatus, downloadedBytes: Long)
    suspend fun delete(id: Long)
}

interface HazardRepository {
    fun activeHazards(bounds: BoundingBox): Flow<List<Hazard>>
    suspend fun report(hazard: Hazard)
    suspend fun deleteExpired(): Int
}
