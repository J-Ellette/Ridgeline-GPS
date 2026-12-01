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
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionMemberEntity
import kotlinx.coroutines.flow.Flow

/**
 * Installed trail files. Installing or removing a region is one transaction: if it's interrupted,
 * the previous contents stay as they were.
 *
 * A trail is deleted only when no installed region has it and nothing refers to it (a trail's
 * offline map download, and later saved trails), so a trail a source drops or renumbers keeps working
 * wherever it's been used.
 */
@Dao
abstract class TrailRegionDao {
    @Query("SELECT * FROM trail_regions ORDER BY name")
    abstract fun observeAll(): Flow<List<TrailRegionEntity>>

    @Query("SELECT * FROM trail_regions WHERE code = :code")
    abstract suspend fun get(code: String): TrailRegionEntity?

    @Query("SELECT trail_id FROM trail_region_members WHERE region_code = :code")
    abstract suspend fun memberIds(code: String): List<String>

    /** Replaces the region's trails with [trails]. */
    @Transaction
    open suspend fun install(region: TrailRegionEntity, trails: List<TrailEntity>) {
        val previous = memberIds(region.code).toHashSet()
        trails.chunked(CHUNK).forEach { upsertTrails(it) }
        clearMembers(region.code)
        trails.chunked(CHUNK).forEach { chunk -> insertMembers(chunk.map { TrailRegionMemberEntity(region.code, it.id) }) }
        val kept = trails.mapTo(HashSet()) { it.id }
        (previous - kept).chunked(CHUNK).forEach { deleteUnused(it) }
        upsertRegion(region)
    }

    @Transaction
    open suspend fun remove(code: String) {
        val previous = memberIds(code)
        clearMembers(code)
        previous.chunked(CHUNK).forEach { deleteUnused(it) }
        deleteRegion(code)
    }

    @Upsert
    protected abstract suspend fun upsertTrails(trails: List<TrailEntity>)

    @Upsert
    protected abstract suspend fun upsertRegion(region: TrailRegionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertMembers(members: List<TrailRegionMemberEntity>)

    @Query("DELETE FROM trail_region_members WHERE region_code = :code")
    protected abstract suspend fun clearMembers(code: String)

    @Query("DELETE FROM trail_regions WHERE code = :code")
    protected abstract suspend fun deleteRegion(code: String)

    /** Deletes those of [ids] that no region has and nothing refers to. */
    @Query(
        """
        DELETE FROM trails WHERE id IN (:ids)
        AND id NOT IN (SELECT trail_id FROM trail_region_members)
        AND id NOT IN (SELECT trail_id FROM offline_regions WHERE trail_id IS NOT NULL)
        """,
    )
    protected abstract suspend fun deleteUnused(ids: List<String>)

    private companion object {
        /** Under SQLite's 999-variable limit on older Android versions. */
        const val CHUNK = 500
    }
}
