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
import androidx.room.Upsert
import com.jamesellette.trailmaster.core.database.entity.WaterMarkerOfferEntity
import com.jamesellette.trailmaster.core.database.entity.WaterReportEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Community water reports on the phone (Session 23F). */
@Dao
abstract class WaterReportDao {
    @Upsert
    abstract suspend fun upsert(reports: List<WaterReportEntity>)

    @Query(
        """
        SELECT * FROM water_reports
        WHERE observed_at > :since
        AND lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
        ORDER BY observed_at DESC
        """,
    )
    abstract fun inArea(since: Instant, south: Double, west: Double, north: Double, east: Double): Flow<List<WaterReportEntity>>

    @Query("SELECT * FROM water_reports WHERE id = :id")
    abstract suspend fun get(id: String): WaterReportEntity?

    @Query("SELECT * FROM water_reports WHERE synced = 0 ORDER BY reported_at")
    abstract suspend fun unsent(): List<WaterReportEntity>

    @Query("DELETE FROM water_reports WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("DELETE FROM water_reports WHERE observed_at <= :before")
    abstract suspend fun deleteOlderThan(before: Instant): Int

    @Query(
        """
        DELETE FROM water_reports WHERE synced = 1
        AND lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east
        AND id NOT IN (:keep)
        """,
    )
    protected abstract suspend fun deleteSyncedInAreaExcept(south: Double, west: Double, north: Double, east: Double, keep: List<String>): Int

    /** The server's reports for an area replace the phone's sent ones there; ones still waiting stay. */
    @Transaction
    open suspend fun replaceArea(south: Double, west: Double, north: Double, east: Double, fetched: List<WaterReportEntity>) {
        deleteSyncedInAreaExcept(south, west, north, east, fetched.map { it.id } + "")
        val waiting = unsent().map { it.id }.toSet()
        upsert(fetched.filter { it.id !in waiting })
    }

    @Query("DELETE FROM water_reports WHERE mine = 1 OR synced = 0")
    abstract suspend fun forgetMine()

    // --- Water dry markers already offered ---

    @Query("SELECT marker_id FROM water_marker_offers")
    abstract fun offeredMarkers(): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun markOffered(offer: WaterMarkerOfferEntity)
}
