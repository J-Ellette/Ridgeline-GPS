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
import com.jamesellette.trailmaster.core.database.entity.PassportCountedEntity
import com.jamesellette.trailmaster.core.database.entity.PassportCoverageEntity
import com.jamesellette.trailmaster.core.database.entity.PassportSummitEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import kotlinx.coroutines.flow.Flow

/** The passport's per-recording coverage and summits (Session E03). */
@Dao
abstract class PassportDao {
    @Query("SELECT * FROM recordings WHERE status = 'FINISHED' ORDER BY started_at")
    abstract suspend fun finished(): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE status = 'FINISHED' ORDER BY started_at")
    abstract fun observeFinished(): Flow<List<RecordingEntity>>

    /** Recordings whose points carry GPS accuracy: recorded on a phone, for recordings from before origins were kept. */
    @Query("SELECT DISTINCT recording_id FROM track_points WHERE accuracy_m IS NOT NULL")
    abstract suspend fun withAccuracy(): List<Long>

    @Query("SELECT * FROM passport_counted")
    abstract suspend fun counted(): List<PassportCountedEntity>

    @Query("SELECT * FROM passport_coverage")
    abstract suspend fun coverage(): List<PassportCoverageEntity>

    @Query("SELECT COUNT(*) FROM passport_coverage")
    abstract fun observeCoverageCount(): Flow<Int>

    @Query("SELECT * FROM passport_summits")
    abstract suspend fun summits(): List<PassportSummitEntity>

    @Query("DELETE FROM passport_coverage WHERE recording_id = :recordingId")
    protected abstract suspend fun clearCoverage(recordingId: Long)

    @Query("DELETE FROM passport_summits WHERE recording_id = :recordingId")
    protected abstract suspend fun clearSummits(recordingId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertCoverage(rows: List<PassportCoverageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertSummits(rows: List<PassportSummitEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun markCounted(row: PassportCountedEntity)

    /** Replaces everything one recording walked, in one go. */
    @Transaction
    open suspend fun replace(recordingId: Long, signature: String, coverage: List<PassportCoverageEntity>, summits: List<PassportSummitEntity>) {
        clearCoverage(recordingId)
        clearSummits(recordingId)
        if (coverage.isNotEmpty()) insertCoverage(coverage)
        if (summits.isNotEmpty()) insertSummits(summits)
        markCounted(PassportCountedEntity(recordingId, signature))
    }

    /** Trail regions each trail belongs to. */
    @Query("SELECT trail_id, region_code FROM trail_region_members WHERE trail_id IN (:trailIds)")
    abstract suspend fun regionsOf(trailIds: List<String>): List<TrailRegionOf>
}

data class TrailRegionOf(
    @androidx.room.ColumnInfo(name = "trail_id") val trailId: String,
    @androidx.room.ColumnInfo(name = "region_code") val regionCode: String,
)
