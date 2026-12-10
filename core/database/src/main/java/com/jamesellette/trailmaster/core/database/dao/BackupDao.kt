/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import com.jamesellette.trailmaster.core.database.entity.CollectionEntity
import com.jamesellette.trailmaster.core.database.entity.CollectionItemEntity
import com.jamesellette.trailmaster.core.database.entity.FieldMarkerEntity
import com.jamesellette.trailmaster.core.database.entity.PlaceEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.database.entity.RouteEntity
import com.jamesellette.trailmaster.core.database.entity.SavedTrailEntity
import com.jamesellette.trailmaster.core.database.entity.StageEntity
import com.jamesellette.trailmaster.core.database.entity.SyncIdEntity
import com.jamesellette.trailmaster.core.database.entity.TrackPointEntity
import com.jamesellette.trailmaster.core.database.entity.WaypointEntity
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.SavedList

/** A saved trail's name, length and start, for the account's website (Session W4). */
data class TrailInfo(
    val name: String,
    @androidx.room.ColumnInfo(name = "length_m") val lengthMeters: Double,
    @androidx.room.ColumnInfo(name = "start_lat") val startLat: Double,
    @androidx.room.ColumnInfo(name = "start_lon") val startLon: Double,
    val region: String?,
)

/**
 * Reading and writing kept things whole, row for row (Session 23E): what a backup and sync carry. Only
 * finished recordings: one being recorded is still changing.
 */
@Dao
abstract class BackupDao {
    // --- Reading ---------------------------------------------------------------------------------------------

    @Query("SELECT * FROM routes ORDER BY id")
    abstract suspend fun routes(): List<RouteEntity>

    @Query("SELECT * FROM routes WHERE id = :id")
    abstract suspend fun route(id: Long): RouteEntity?

    @Query("SELECT * FROM waypoints WHERE route_id = :routeId ORDER BY sort_order")
    abstract suspend fun waypoints(routeId: Long): List<WaypointEntity>

    @Query("SELECT * FROM stages WHERE route_id = :routeId ORDER BY sort_order")
    abstract suspend fun stages(routeId: Long): List<StageEntity>

    @Query("SELECT * FROM recordings WHERE status = 'FINISHED' ORDER BY id")
    abstract suspend fun recordings(): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE id = :id")
    abstract suspend fun recording(id: Long): RecordingEntity?

    @Query("SELECT * FROM track_points WHERE recording_id = :recordingId ORDER BY timestamp, id")
    abstract suspend fun trackPoints(recordingId: Long): List<TrackPointEntity>

    @Query("SELECT COUNT(*) FROM track_points WHERE recording_id = :recordingId")
    abstract suspend fun trackPointCount(recordingId: Long): Int

    @Query("SELECT * FROM field_markers WHERE recording_id = :recordingId ORDER BY time, id")
    abstract suspend fun markers(recordingId: Long): List<FieldMarkerEntity>

    @Query("SELECT * FROM places ORDER BY id")
    abstract suspend fun places(): List<PlaceEntity>

    @Query("SELECT * FROM places WHERE id = :id")
    abstract suspend fun place(id: Long): PlaceEntity?

    @Query("SELECT * FROM saved_trails ORDER BY trail_id")
    abstract suspend fun savedTrails(): List<SavedTrailEntity>

    @Query("SELECT * FROM saved_trails WHERE trail_id = :trailId")
    abstract suspend fun savedTrail(trailId: String): List<SavedTrailEntity>

    @Query("SELECT * FROM collections ORDER BY id")
    abstract suspend fun collections(): List<CollectionEntity>

    @Query("SELECT * FROM collections WHERE id = :id")
    abstract suspend fun collection(id: Long): CollectionEntity?

    @Query("SELECT * FROM collection_items WHERE collection_id = :id ORDER BY added_at, kind, item_id")
    abstract suspend fun collectionItems(id: Long): List<CollectionItemEntity>

    // --- What the website shows beside them (Session W4) ------------------------------------------------------

    @Query("SELECT name, length_m, start_lat, start_lon, (SELECT region_code FROM trail_region_members WHERE trail_id = trails.id ORDER BY region_code LIMIT 1) AS region FROM trails WHERE id = :id")
    abstract suspend fun trailInfo(id: String): TrailInfo?

    @Query("SELECT * FROM pois WHERE name != '' AND category IN (:categories) AND lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east LIMIT 2000")
    abstract suspend fun placesIn(south: Double, west: Double, north: Double, east: Double, categories: Set<com.jamesellette.trailmaster.core.model.PoiCategory>): List<com.jamesellette.trailmaster.core.database.entity.PoiEntity>

    @Query("SELECT * FROM hike_weather WHERE recording_id = :recordingId")
    abstract suspend fun weather(recordingId: Long): com.jamesellette.trailmaster.core.database.entity.HikeWeatherEntity?

    // --- Lasting IDs -----------------------------------------------------------------------------------------

    @Query("SELECT * FROM sync_ids")
    abstract suspend fun syncIds(): List<SyncIdEntity>

    @Query("SELECT * FROM sync_ids WHERE kind = :kind AND uid = :uid")
    abstract suspend fun syncIdByUid(kind: ItemKind, uid: String): SyncIdEntity?

    @Upsert
    abstract suspend fun putSyncId(id: SyncIdEntity)

    @Query("DELETE FROM sync_ids WHERE kind = :kind AND local_id = :localId")
    abstract suspend fun deleteSyncId(kind: ItemKind, localId: String)

    /** Forgets what was synced (another account signed in, or the account's copies were deleted). */
    @Query("UPDATE sync_ids SET synced_fingerprint = NULL, server_updated = NULL")
    abstract suspend fun clearSynced()

    /** Notes that the account no longer has this one: it counts as never sent (Session W4). */
    @Query("UPDATE sync_ids SET synced_fingerprint = NULL, server_updated = NULL WHERE kind = :kind AND uid = :uid")
    abstract suspend fun clearSynced(kind: ItemKind, uid: String)

    /** Rows whose thing is gone and was never synced: nothing to tell the account. */
    @Query("DELETE FROM sync_ids WHERE synced_fingerprint IS NULL AND kind = :kind AND local_id NOT IN (:present)")
    abstract suspend fun dropUnsyncedOrphans(kind: ItemKind, present: List<String>)

    // --- Writing ---------------------------------------------------------------------------------------------

    @Insert protected abstract suspend fun insertRoute(route: RouteEntity): Long
    @Update protected abstract suspend fun updateRoute(route: RouteEntity)
    @Insert protected abstract suspend fun insertWaypoints(waypoints: List<WaypointEntity>)
    @Insert protected abstract suspend fun insertStages(stages: List<StageEntity>)
    @Query("DELETE FROM waypoints WHERE route_id = :routeId") protected abstract suspend fun clearWaypoints(routeId: Long)
    @Query("DELETE FROM stages WHERE route_id = :routeId") protected abstract suspend fun clearStages(routeId: Long)

    /** Saves a route whole: a new one when its ID is 0, else replacing the one with that ID. Returns the ID. */
    @Transaction
    open suspend fun putRoute(route: RouteEntity, waypoints: List<WaypointEntity>, stages: List<StageEntity>): Long {
        val id = if (route.id == 0L) insertRoute(route) else route.id.also { updateRoute(route); clearWaypoints(it); clearStages(it) }
        insertWaypoints(waypoints.map { it.copy(id = 0, routeId = id) })
        insertStages(stages.map { it.copy(id = 0, routeId = id) })
        return id
    }

    @Insert protected abstract suspend fun insertRecording(recording: RecordingEntity): Long
    @Update protected abstract suspend fun updateRecording(recording: RecordingEntity)
    @Insert protected abstract suspend fun insertTrackPoints(points: List<TrackPointEntity>)
    @Insert protected abstract suspend fun insertMarkers(markers: List<FieldMarkerEntity>)
    @Query("DELETE FROM track_points WHERE recording_id = :id") protected abstract suspend fun clearTrackPoints(id: Long)
    @Query("DELETE FROM field_markers WHERE recording_id = :id") protected abstract suspend fun clearMarkers(id: Long)

    /** Saves a finished recording whole, like [putRoute]. */
    @Transaction
    open suspend fun putRecording(recording: RecordingEntity, points: List<TrackPointEntity>, markers: List<FieldMarkerEntity>): Long {
        val id = if (recording.id == 0L) insertRecording(recording) else recording.id.also { updateRecording(recording); clearTrackPoints(it); clearMarkers(it) }
        points.chunked(CHUNK).forEach { chunk -> insertTrackPoints(chunk.map { it.copy(id = 0, recordingId = id) }) }
        insertMarkers(markers.map { it.copy(id = 0, recordingId = id) })
        return id
    }

    @Insert protected abstract suspend fun insertPlace(place: PlaceEntity): Long
    @Update protected abstract suspend fun updatePlace(place: PlaceEntity)

    open suspend fun putPlace(place: PlaceEntity): Long = if (place.id == 0L) insertPlace(place) else place.id.also { updatePlace(place) }

    @Insert(onConflict = OnConflictStrategy.REPLACE) protected abstract suspend fun insertSaved(rows: List<SavedTrailEntity>)
    @Query("DELETE FROM saved_trails WHERE trail_id = :trailId") protected abstract suspend fun clearSaved(trailId: String)

    /** Puts a trail on exactly [lists] (with when each was saved). */
    @Transaction
    open suspend fun putSavedTrail(trailId: String, lists: Map<SavedList, java.time.Instant>) {
        clearSaved(trailId)
        insertSaved(lists.map { (list, at) -> SavedTrailEntity(trailId, list, at) })
    }

    @Insert protected abstract suspend fun insertCollection(collection: CollectionEntity): Long
    @Update protected abstract suspend fun updateCollection(collection: CollectionEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) protected abstract suspend fun insertItems(items: List<CollectionItemEntity>)
    @Query("DELETE FROM collection_items WHERE collection_id = :id") protected abstract suspend fun clearItems(id: Long)

    /** Saves a collection whole; with [replaceItems] false, [items] are added to what's there. */
    @Transaction
    open suspend fun putCollection(collection: CollectionEntity, items: List<CollectionItemEntity>, replaceItems: Boolean = true): Long {
        val id = if (collection.id == 0L) insertCollection(collection) else collection.id.also {
            updateCollection(collection)
            if (replaceItems) clearItems(it)
        }
        insertItems(items.map { it.copy(collectionId = id) })
        return id
    }

    // --- Deleting (sync: deleted on another phone) -------------------------------------------------------------

    @Query("DELETE FROM routes WHERE id = :id") abstract suspend fun deleteRoute(id: Long)
    @Query("DELETE FROM recordings WHERE id = :id") abstract suspend fun deleteRecording(id: Long)
    @Query("DELETE FROM places WHERE id = :id") abstract suspend fun deletePlace(id: Long)
    @Query("DELETE FROM collections WHERE id = :id") abstract suspend fun deleteCollection(id: Long)
    @Query("DELETE FROM saved_trails WHERE trail_id = :trailId") abstract suspend fun deleteSavedTrail(trailId: String)
    @Query("DELETE FROM collection_items WHERE kind = :kind AND item_id = :itemId") abstract suspend fun forgetInCollections(kind: ItemKind, itemId: String)

    private companion object {
        const val CHUNK = 500
    }
}
