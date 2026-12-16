/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.GaugeReadingEntity
import com.jamesellette.trailmaster.core.database.entity.HazardEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceRouteEntity
import com.jamesellette.trailmaster.core.database.entity.LongDistanceSectionEntity
import com.jamesellette.trailmaster.core.database.entity.OfflineRegionEntity
import com.jamesellette.trailmaster.core.database.entity.PoiEntity
import com.jamesellette.trailmaster.core.database.entity.RecentSearchEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.SavedTrailEntity
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.StagePlanEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.database.TrailOrder
import com.jamesellette.trailmaster.core.database.TrailQuery
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TrailFilter
import com.jamesellette.trailmaster.core.model.ImportCounts
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.SavedList
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Dao
interface TrailDao {
    @Upsert
    suspend fun upsert(trails: List<TrailEntity>)

    /** The trail, or the one a newer trail file merged it into (its ID is then an alias). */
    @Query("SELECT * FROM trails WHERE id = :id OR id = (SELECT trail_id FROM trail_aliases WHERE alias_id = :id) ORDER BY id = :id DESC LIMIT 1")
    fun observe(id: String): Flow<TrailEntity?>

    @Query("SELECT COUNT(*) FROM trails")
    fun observeCount(): Flow<Int>

    /** [ftsQuery] must already be a safe FTS4 MATCH expression (see FtsQuery in :core:data). */
    @Query(
        """
        SELECT trails.* FROM trails
        JOIN trails_fts ON trails.rowid = trails_fts.rowid
        WHERE trails_fts MATCH :ftsQuery
        ORDER BY trails.name
        LIMIT :limit
        """,
    )
    fun search(ftsQuery: String, limit: Int): Flow<List<TrailEntity>>

    /** Trails whose bounding box overlaps the given area, longest first (so a full map shows the main trails). */
    @Query(
        """
        SELECT * FROM trails
        WHERE north >= :south AND south <= :north AND east >= :west AND west <= :east
        ORDER BY length_m DESC
        LIMIT :limit
        """,
    )
    fun inArea(south: Double, west: Double, north: Double, east: Double, limit: Int): Flow<List<TrailEntity>>

    /** Explore: trails passing [filter], in [area] and/or matching [ftsQuery] (see [TrailQuery.build]). */
    fun find(
        filter: TrailFilter = TrailFilter(),
        area: BoundingBox? = null,
        ftsQuery: String? = null,
        order: TrailOrder = TrailOrder.IN_AREA,
        near: GeoPoint? = null,
        limit: Int = 200,
    ): Flow<List<TrailEntity>> = findRaw(TrailQuery.build(filter, area, ftsQuery, order, near, limit))

    @RawQuery(observedEntities = [TrailEntity::class])
    fun findRaw(query: SupportSQLiteQuery): Flow<List<TrailEntity>>

    /** True once any installed trail says whether it needs a permit (the filter is hidden until then). */
    @Query("SELECT EXISTS(SELECT 1 FROM trails WHERE permit_required IS NOT NULL)")
    fun observeHasPermitData(): Flow<Boolean>

    @Query("DELETE FROM trails WHERE id = :id")
    suspend fun delete(id: String)

    /** Species reported near a trail, most-observed first. */
    @Query(
        """
        SELECT species.*, trail_species.observations, trail_species.month_bits FROM trail_species
        JOIN species ON species.scientific_name = trail_species.scientific_name
        WHERE trail_species.trail_id = :trailId
        ORDER BY trail_species.observations DESC, species.scientific_name
        """,
    )
    fun observeSpecies(trailId: String): Flow<List<TrailSpeciesRow>>
}

data class TrailSpeciesRow(
    @Embedded val species: SpeciesEntity,
    val observations: Int,
    @ColumnInfo(name = "month_bits") val monthBits: Int,
)

data class RouteWithDetails(
    @Embedded val route: RouteEntity,
    @Relation(parentColumn = "id", entityColumn = "route_id")
    val waypoints: List<WaypointEntity>,
    @Relation(parentColumn = "id", entityColumn = "route_id")
    val stages: List<StageEntity>,
)

@Dao
interface RouteDao {
    @Insert
    suspend fun insert(route: RouteEntity): Long

    @Update
    suspend fun update(route: RouteEntity)

    @Insert
    suspend fun insertWaypoints(waypoints: List<WaypointEntity>)

    @Insert
    suspend fun insertStages(stages: List<StageEntity>)

    @Query("DELETE FROM waypoints WHERE route_id = :routeId")
    suspend fun deleteWaypoints(routeId: Long)

    @Query("DELETE FROM stages WHERE route_id = :routeId")
    suspend fun deleteStages(routeId: Long)

    /** Saves a route and replaces its waypoints and stages in one transaction. Returns the route ID. */
    @Transaction
    suspend fun save(route: RouteEntity, waypoints: List<WaypointEntity>, stages: List<StageEntity>): Long {
        val id = if (route.id == 0L) insert(route) else route.id.also { update(route) }
        deleteWaypoints(id)
        deleteStages(id)
        insertWaypoints(waypoints.map { it.copy(id = 0, routeId = id) })
        insertStages(stages.map { it.copy(id = 0, routeId = id) })
        return id
    }

    @Transaction
    @Query("SELECT * FROM routes WHERE id = :id")
    fun observe(id: Long): Flow<RouteWithDetails?>

    @Query("SELECT * FROM routes ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<RouteEntity>>

    /** Waypoints and stages are removed by ON DELETE CASCADE. */
    @Query("DELETE FROM routes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PoiDao {
    @Upsert
    suspend fun upsert(pois: List<PoiEntity>)

    @Query("SELECT * FROM pois WHERE id = :id")
    fun observe(id: String): Flow<PoiEntity?>

    @Query(
        """
        SELECT * FROM pois
        WHERE lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
        AND category IN (:categories)
        LIMIT :limit
        """,
    )
    fun inArea(
        south: Double,
        west: Double,
        north: Double,
        east: Double,
        categories: Collection<PoiCategory>,
        limit: Int = 5_000,
    ): Flow<List<PoiEntity>>

    @Query("SELECT COUNT(*) FROM pois")
    fun observeCount(): Flow<Int>

    /**
     * Named POIs whose name or one of its other names contains [pattern] (a LIKE pattern), nearest to (lat, lon) first, using a
     * flat-earth distance scaled by [cosLat] (enough to order results).
     */
    @Query(
        """
        SELECT * FROM pois WHERE (name LIKE :pattern OR alt_names LIKE :pattern) AND name != ''
        ORDER BY ((lat - :lat) * (lat - :lat) + ((lon - :lon) * :cosLat) * ((lon - :lon) * :cosLat))
        LIMIT :limit
        """,
    )
    fun search(pattern: String, lat: Double, lon: Double, cosLat: Double, limit: Int): Flow<List<PoiEntity>>

    @Query("SELECT * FROM gauge_readings WHERE poi_id = :poiId")
    fun observeGauge(poiId: String): Flow<GaugeReadingEntity?>

    @Upsert
    suspend fun saveGauge(reading: GaugeReadingEntity)
}

@Dao
interface RecordingDao {
    @Insert
    suspend fun insert(recording: RecordingEntity): Long

    @Update
    suspend fun update(recording: RecordingEntity)

    @Query("SELECT * FROM recordings WHERE id = :id")
    fun observe(id: Long): Flow<RecordingEntity?>

    @Query("SELECT * FROM recordings ORDER BY started_at DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    /** The most recent recording that never finished, e.g. after a crash or reboot. */
    @Query("SELECT * FROM recordings WHERE status != 'FINISHED' ORDER BY started_at DESC LIMIT 1")
    suspend fun findUnfinished(): RecordingEntity?

    @Insert
    suspend fun insertTrackPoint(point: TrackPointEntity): Long

    @Query("SELECT * FROM track_points WHERE recording_id = :recordingId ORDER BY timestamp, id")
    fun observeTrackPoints(recordingId: Long): Flow<List<TrackPointEntity>>

    @Query("SELECT COUNT(*) FROM track_points WHERE recording_id = :recordingId")
    suspend fun trackPointCount(recordingId: Long): Int

    /** Track points and markers are removed by ON DELETE CASCADE. */
    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: Long)

    /** Heart rate from a watch, matched to a point afterwards (Health Connect, Session 19A). */
    @Query("UPDATE track_points SET heart_rate = :heartRate WHERE id = :pointId")
    suspend fun setHeartRate(pointId: Long, heartRate: Int)

    @Insert
    suspend fun insertMarker(marker: FieldMarkerEntity): Long

    @Query("SELECT * FROM field_markers WHERE recording_id = :recordingId ORDER BY time, id")
    fun observeMarkers(recordingId: Long): Flow<List<FieldMarkerEntity>>

    @Query("DELETE FROM field_markers WHERE id = :id")
    suspend fun deleteMarker(id: Long)
}

@Dao
interface OfflineRegionDao {
    @Insert
    suspend fun insert(region: OfflineRegionEntity): Long

    @Query("SELECT * FROM offline_regions ORDER BY created_at DESC")
    fun observeAll(): Flow<List<OfflineRegionEntity>>

    @Query("SELECT * FROM offline_regions WHERE id = :id")
    fun observe(id: Long): Flow<OfflineRegionEntity?>

    @Query("SELECT * FROM offline_regions WHERE id = :id")
    suspend fun get(id: Long): OfflineRegionEntity?

    @Query("SELECT * FROM offline_regions")
    suspend fun all(): List<OfflineRegionEntity>

    @Query("UPDATE offline_regions SET status = :status, last_error = :error, updated_at = :updatedAt WHERE id = :id")
    suspend fun setStatus(id: Long, status: DownloadStatus, error: String?, updatedAt: Instant)

    @Query("UPDATE offline_regions SET tiles_done = :tilesDone, downloaded_bytes = :downloadedBytes WHERE id = :id")
    suspend fun setCounts(id: Long, tilesDone: Long, downloadedBytes: Long)

    @Query("UPDATE offline_regions SET map_version = :version WHERE id = :id")
    suspend fun setMapVersion(id: Long, version: String?)

    @Query(
        """
        UPDATE offline_regions
        SET status = :status, downloaded_bytes = :downloadedBytes, updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateProgress(id: Long, status: DownloadStatus, downloadedBytes: Long, updatedAt: Instant)

    @Query("DELETE FROM offline_regions WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface HazardDao {
    @Upsert
    suspend fun upsert(hazards: List<HazardEntity>)

    @Query(
        """
        SELECT * FROM hazards
        WHERE expires_at > :now
        AND lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
        ORDER BY reported_at DESC
        """,
    )
    fun activeInArea(now: Instant, south: Double, west: Double, north: Double, east: Double): Flow<List<HazardEntity>>

    @Query("SELECT * FROM hazards WHERE synced = 0")
    suspend fun unsynced(): List<HazardEntity>

    @Query("DELETE FROM hazards WHERE expires_at <= :now")
    suspend fun deleteExpired(now: Instant): Int

    // --- Community reports (Session 23) ---

    @Query("SELECT * FROM hazards WHERE id = :id")
    fun observe(id: String): Flow<HazardEntity?>

    @Query("SELECT * FROM hazards WHERE id = :id")
    suspend fun get(id: String): HazardEntity?

    @Query("DELETE FROM hazards WHERE id = :id")
    suspend fun delete(id: String)

    /** Sent reports in an area the server no longer lists (taken down, cleared or hidden). */
    @Query(
        """
        DELETE FROM hazards WHERE synced = 1
        AND lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
        AND id NOT IN (:keep)
        """,
    )
    suspend fun deleteSyncedInAreaExcept(south: Double, west: Double, north: Double, east: Double, keep: List<String>): Int

    /** Everything reported from this account, e.g. to forget on sign-out. */
    @Query("DELETE FROM hazards WHERE mine = 1 OR synced = 0")
    suspend fun deleteMine(): Int
}

@Dao
interface RecentSearchDao {
    @Query("SELECT * FROM recent_searches ORDER BY searched_at DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<RecentSearchEntity>>

    /** Records [search], keeping only the newest [keep]. */
    @Transaction
    suspend fun add(search: RecentSearchEntity, keep: Int) {
        upsert(search)
        trim(keep)
    }

    @Upsert
    suspend fun upsert(search: RecentSearchEntity)

    @Query("DELETE FROM recent_searches WHERE text NOT IN (SELECT text FROM recent_searches ORDER BY searched_at DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM recent_searches")
    suspend fun clear()
}

@Dao
interface SavedTrailDao {
    /** The lists [trailId] is saved to. */
    @Query("SELECT list FROM saved_trails WHERE trail_id = :trailId")
    fun observeLists(trailId: String): Flow<List<SavedList>>

    /** Trails saved to [list], most recently saved first. */
    @Query(
        """
        SELECT trails.* FROM saved_trails JOIN trails ON trails.id = saved_trails.trail_id
        WHERE saved_trails.list = :list ORDER BY saved_trails.saved_at DESC
        """,
    )
    fun observeTrails(list: SavedList): Flow<List<TrailEntity>>

    @Upsert
    suspend fun save(saved: SavedTrailEntity)

    @Query("DELETE FROM saved_trails WHERE trail_id = :trailId AND list = :list")
    suspend fun remove(trailId: String, list: SavedList)
}

/** A route with its sections in order. */
data class LongDistanceRouteWithSections(
    @Embedded val route: LongDistanceRouteEntity,
    @Relation(parentColumn = "id", entityColumn = "route_id")
    val sections: List<LongDistanceSectionEntity>,
)

/**
 * The long-distance routes file. Installing replaces every route in one transaction, so an
 * interrupted update leaves the previous routes. Stage plans are the user's and are never touched.
 */
@Dao
abstract class LongDistanceDao {
    @Query("SELECT * FROM long_distance_routes ORDER BY name")
    abstract fun observeRoutes(): Flow<List<LongDistanceRouteEntity>>

    @Transaction
    @Query("SELECT * FROM long_distance_routes WHERE id = :id")
    abstract fun observeRoute(id: String): Flow<LongDistanceRouteWithSections?>

    /** Routes that [trailId] is a section of. */
    @Query(
        """
        SELECT DISTINCT long_distance_routes.* FROM long_distance_routes
        JOIN long_distance_sections ON long_distance_sections.route_id = long_distance_routes.id
        WHERE long_distance_sections.trail_id = :trailId ORDER BY name
        """,
    )
    abstract fun observeRoutesWithSection(trailId: String): Flow<List<LongDistanceRouteEntity>>

    /** Routes whose name has every word of [words] (case-insensitive), e.g. "pacific crest". */
    fun search(words: List<String>): Flow<List<LongDistanceRouteEntity>> {
        val w = (words.map { "%$it%" } + List(MAX_WORDS) { "%" }).take(MAX_WORDS)
        return searchRaw(w[0], w[1], w[2], w[3])
    }

    @Query(
        """
        SELECT * FROM long_distance_routes WHERE
        (name LIKE :a OR official_name LIKE :a) AND (name LIKE :b OR official_name LIKE :b) AND
        (name LIKE :c OR official_name LIKE :c) AND (name LIKE :d OR official_name LIKE :d) ORDER BY name
        """,
    )
    protected abstract fun searchRaw(a: String, b: String, c: String, d: String): Flow<List<LongDistanceRouteEntity>>

    @Transaction
    open suspend fun install(region: TrailRegionEntity, routes: List<LongDistanceRouteEntity>, sections: List<LongDistanceSectionEntity>) {
        clearSections()
        clearRoutes()
        insertRoutes(routes)
        sections.chunked(CHUNK).forEach { insertSections(it) }
        upsertRegion(region)
    }

    /** Removes the routes and their entry in the installed files; stage plans stay. */
    @Transaction
    open suspend fun remove(code: String) {
        clearSections()
        clearRoutes()
        deleteRegion(code)
    }

    @Query("SELECT * FROM stage_plans WHERE route_id = :routeId")
    abstract fun observePlan(routeId: String): Flow<StagePlanEntity?>

    @Upsert
    abstract suspend fun savePlan(plan: StagePlanEntity)

    @Query("DELETE FROM stage_plans WHERE route_id = :routeId")
    abstract suspend fun deletePlan(routeId: String)

    @Insert
    protected abstract suspend fun insertRoutes(routes: List<LongDistanceRouteEntity>)

    @Insert
    protected abstract suspend fun insertSections(sections: List<LongDistanceSectionEntity>)

    @Upsert
    protected abstract suspend fun upsertRegion(region: TrailRegionEntity)

    @Query("DELETE FROM long_distance_sections")
    protected abstract suspend fun clearSections()

    @Query("DELETE FROM long_distance_routes")
    protected abstract suspend fun clearRoutes()

    @Query("DELETE FROM trail_regions WHERE code = :code")
    protected abstract suspend fun deleteRegion(code: String)

    private companion object {
        const val MAX_WORDS = 4
        const val CHUNK = 200
    }
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places ORDER BY created_at DESC, name")
    fun observeAll(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places WHERE id = :id")
    fun observe(id: Long): Flow<PlaceEntity?>

    @Query("DELETE FROM places WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insert(place: PlaceEntity): Long
}

/** One imported route with its waypoints, or one recording with its points. */
data class ImportedRoute(val route: RouteEntity, val waypoints: List<WaypointEntity>, val stages: List<StageEntity> = emptyList())
data class ImportedRecording(val recording: RecordingEntity, val points: List<TrackPointEntity>)

/**
 * Saves everything from an imported file in one transaction: if any part fails, nothing is saved, so a
 * failed import never leaves a partial route, recording or places behind.
 */
@Dao
abstract class ImportDao {
    @Transaction
    open suspend fun save(routes: List<ImportedRoute>, recordings: List<ImportedRecording>, places: List<PlaceEntity>): ImportCounts {
        routes.forEach { r ->
            val id = insertRoute(r.route)
            insertWaypoints(r.waypoints.map { it.copy(routeId = id) })
            if (r.stages.isNotEmpty()) insertStages(r.stages.map { it.copy(routeId = id) })
        }
        recordings.forEach { r ->
            val id = insertRecording(r.recording)
            r.points.chunked(CHUNK).forEach { chunk -> insertTrackPoints(chunk.map { it.copy(recordingId = id) }) }
        }
        if (places.isNotEmpty()) insertPlaces(places)
        return ImportCounts(routes.size, recordings.size, places.size)
    }

    /** Saves one route with its waypoints (Session 23D: a recording kept as a route). Returns its ID. */
    @Transaction
    open suspend fun saveRoute(route: ImportedRoute): Long {
        val id = insertRoute(route.route)
        insertWaypoints(route.waypoints.map { it.copy(routeId = id) })
        return id
    }

    /** Recordings that started within [slackSeconds] of [start] (a likely duplicate of an imported track). */
    @Query("SELECT * FROM recordings WHERE started_at BETWEEN :from AND :to")
    abstract suspend fun recordingsStartedBetween(from: Instant, to: Instant): List<RecordingEntity>

    @Query("SELECT * FROM routes WHERE name = :name")
    abstract suspend fun routesNamed(name: String): List<RouteEntity>

    @Insert protected abstract suspend fun insertRoute(route: RouteEntity): Long
    @Insert protected abstract suspend fun insertWaypoints(waypoints: List<WaypointEntity>)
    @Insert protected abstract suspend fun insertStages(stages: List<StageEntity>)
    @Insert protected abstract suspend fun insertRecording(recording: RecordingEntity): Long
    @Insert protected abstract suspend fun insertTrackPoints(points: List<TrackPointEntity>)
    @Insert protected abstract suspend fun insertPlaces(places: List<PlaceEntity>)

    private companion object {
        const val CHUNK = 500
    }
}

