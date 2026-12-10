/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.jamesellette.trailmaster.core.database.entity.HikePhotoEntity
import com.jamesellette.trailmaster.core.database.entity.HikeWeatherEntity
import com.jamesellette.trailmaster.core.database.entity.PhotoBackupDeletionEntity
import com.jamesellette.trailmaster.core.database.entity.ProgressCountedEntity
import com.jamesellette.trailmaster.core.database.entity.TrailProgressEntity
import kotlinx.coroutines.flow.Flow

/** A track point's place, for Your map and trail completion (Session 23G). */
data class TrackSpot(
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    val lat: Double,
    val lon: Double,
    val segment: Int,
)

/** Trails done in an installed trail region, of how many (Session 23G). */
data class RegionDone(val code: String, val name: String, val total: Int, val done: Int)

/** Photos, the forecast at the start and trail completion (Session 23G). */
@Dao
abstract class StoryDao {
    // --- Photos ---

    @Insert
    abstract suspend fun insertPhoto(photo: HikePhotoEntity): Long

    @Query("SELECT * FROM hike_photos WHERE recording_id = :recordingId ORDER BY taken_at, id")
    abstract fun observePhotos(recordingId: Long): Flow<List<HikePhotoEntity>>

    @Query("SELECT * FROM hike_photos WHERE recording_id = :recordingId ORDER BY taken_at, id")
    abstract suspend fun photos(recordingId: Long): List<HikePhotoEntity>

    @Query("SELECT * FROM hike_photos WHERE id = :id")
    abstract suspend fun photo(id: Long): HikePhotoEntity?

    @Query("DELETE FROM hike_photos WHERE id = :id")
    abstract suspend fun deletePhoto(id: Long)

    @Query("SELECT DISTINCT recording_id FROM hike_photos")
    abstract suspend fun recordingsWithPhotos(): List<Long>

    @Query("SELECT id FROM recordings")
    abstract suspend fun recordingIds(): List<Long>

    // --- Photo backup (Session W3) ---

    /** Every photo of a finished hike, oldest first: what photo backup works through. */
    @Query(
        "SELECT p.* FROM hike_photos p JOIN recordings r ON r.id = p.recording_id " +
            "WHERE r.status = 'FINISHED' ORDER BY p.taken_at, p.id",
    )
    abstract suspend fun finishedHikePhotos(): List<HikePhotoEntity>

    @Query("SELECT * FROM hike_photos WHERE backup_uid = :uid")
    abstract suspend fun photoByBackupUid(uid: String): HikePhotoEntity?

    @Query("UPDATE hike_photos SET backup_uid = :uid WHERE id = :id AND backup_uid IS NULL")
    abstract suspend fun setBackupUid(id: Long, uid: String)

    @Query("UPDATE hike_photos SET backed_up = :backedUp WHERE id = :id")
    abstract suspend fun setBackedUp(id: Long, backedUp: Boolean)

    /** After a switch of account or deleting the account's photos: nothing here counts as backed up. */
    @Query("UPDATE hike_photos SET backed_up = 0")
    abstract suspend fun clearBackedUp()

    @Query("SELECT COUNT(*) FROM hike_photos WHERE backed_up = 1")
    abstract fun observeBackedUpCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM hike_photos p JOIN recordings r ON r.id = p.recording_id WHERE r.status = 'FINISHED'")
    abstract fun observeFinishedPhotoCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun addBackupDeletion(deletion: PhotoBackupDeletionEntity)

    @Query("SELECT uid FROM photo_backup_deletions")
    abstract suspend fun backupDeletions(): List<String>

    @Query("DELETE FROM photo_backup_deletions WHERE uid IN (:uids)")
    abstract suspend fun forgetBackupDeletions(uids: List<String>)

    @Query("DELETE FROM photo_backup_deletions")
    abstract suspend fun clearBackupDeletions()

    // --- The forecast at the start ---

    @Upsert
    abstract suspend fun saveWeather(weather: HikeWeatherEntity)

    @Query("SELECT * FROM hike_weather WHERE recording_id = :recordingId")
    abstract fun observeWeather(recordingId: Long): Flow<HikeWeatherEntity?>

    // --- Trail completion ---

    @Query("SELECT * FROM trail_progress WHERE trail_id = :trailId")
    abstract fun observeProgress(trailId: String): Flow<TrailProgressEntity?>

    @Query("SELECT * FROM trail_progress WHERE trail_id IN (:trailIds)")
    abstract suspend fun progress(trailIds: List<String>): List<TrailProgressEntity>

    @Query("SELECT * FROM trail_progress WHERE share > 0")
    abstract fun observeAllProgress(): Flow<List<TrailProgressEntity>>

    @Upsert
    abstract suspend fun saveProgress(rows: List<TrailProgressEntity>)

    @Query("SELECT recording_id FROM progress_counted")
    abstract suspend fun counted(): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun markCounted(row: ProgressCountedEntity)

    @Query("DELETE FROM trail_progress")
    protected abstract suspend fun clearProgress()

    @Query("DELETE FROM progress_counted")
    protected abstract suspend fun clearCounted()

    /** Starts trail completion over: every hike is counted again. */
    @Transaction
    open suspend fun resetProgress() {
        clearProgress()
        clearCounted()
    }

    /** The installed trail regions and their versions, to notice a trail update (lines may have changed). */
    @Query("SELECT code || ':' || version FROM trail_regions ORDER BY code")
    abstract suspend fun regionVersions(): List<String>

    /** Finished hikes not yet counted, oldest first. */
    @Query("SELECT id FROM recordings WHERE status = 'FINISHED' AND id NOT IN (SELECT recording_id FROM progress_counted) ORDER BY started_at")
    abstract suspend fun uncounted(): List<Long>

    /** Done trails in each installed trail region. */
    @Query(
        """
        SELECT r.code AS code, r.name AS name, COUNT(m.trail_id) AS total,
               SUM(CASE WHEN p.done_at IS NOT NULL THEN 1 ELSE 0 END) AS done
        FROM trail_regions r
        JOIN trail_region_members m ON m.region_code = r.code
        LEFT JOIN trail_progress p ON p.trail_id = m.trail_id
        GROUP BY r.code ORDER BY r.name
        """,
    )
    abstract fun observeRegionsDone(): Flow<List<RegionDone>>

    // --- Tracks for Your map and progress along long lines ---

    /** Every finished hike's points, one in [every] (by point ID) to keep the map light. */
    @Query(
        """
        SELECT t.recording_id AS recording_id, t.lat AS lat, t.lon AS lon, t.segment AS segment FROM track_points t
        JOIN recordings r ON r.id = t.recording_id
        WHERE r.status = 'FINISHED' AND t.id % :every = 0
        ORDER BY t.recording_id, t.timestamp, t.id
        """,
    )
    abstract suspend fun allTrackSpots(every: Int): List<TrackSpot>

    /** Finished hikes with a point inside the box. */
    @Query(
        """
        SELECT DISTINCT t.recording_id FROM track_points t JOIN recordings r ON r.id = t.recording_id
        WHERE r.status = 'FINISHED' AND t.lat BETWEEN :south AND :north AND t.lon BETWEEN :west AND :east
        """,
    )
    abstract suspend fun recordingsIn(south: Double, west: Double, north: Double, east: Double): List<Long>

    @Query("SELECT recording_id, lat, lon, segment FROM track_points WHERE recording_id = :recordingId ORDER BY timestamp, id")
    abstract suspend fun trackSpots(recordingId: Long): List<TrackSpot>

    @Query("SELECT COUNT(*) FROM track_points")
    abstract suspend fun trackPointCount(): Int
}
