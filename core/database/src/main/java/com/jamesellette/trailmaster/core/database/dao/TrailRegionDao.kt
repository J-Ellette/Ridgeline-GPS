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
import com.jamesellette.trailmaster.core.database.entity.PoiEntity
import com.jamesellette.trailmaster.core.database.entity.SpeciesEntity
import com.jamesellette.trailmaster.core.database.entity.TrailAliasEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.database.entity.TrailRegionMemberEntity
import com.jamesellette.trailmaster.core.database.entity.TrailSpeciesEntity
import kotlinx.coroutines.flow.Flow

/**
 * Installed trail files. Installing or removing a region is one transaction: if it's interrupted,
 * the previous contents stay as they were.
 *
 * A trail is deleted only when no installed region has it and nothing refers to it (a trail's
 * offline map download, or a saved list), so a trail a source drops or renumbers keeps working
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

    /** The state files a trail came from: one, or two or more for a trail across a state line (Session SP1). */
    @Query("SELECT region_code FROM trail_region_members WHERE trail_id = :trailId ORDER BY region_code")
    abstract suspend fun regionsOf(trailId: String): List<String>

    /** Replaces the region's trails with [trails], their species with [trailSpecies], and its POIs with [pois]. */
    @Transaction
    open suspend fun install(
        region: TrailRegionEntity,
        trails: List<TrailEntity>,
        species: List<SpeciesEntity> = emptyList(),
        trailSpecies: List<TrailSpeciesEntity> = emptyList(),
        pois: List<PoiEntity> = emptyList(),
        aliases: List<TrailAliasEntity> = emptyList(),
    ) {
        val previous = memberIds(region.code).toHashSet()
        // Trails the file merged into others: saved lists and offline maps follow them to the merged trail.
        aliases.chunked(CHUNK).forEach { upsertAliases(it) }
        moveSavedToAliasTargets()
        moveCollectedToAliasTargets()
        moveOfflineToAliasTargets()
        trails.chunked(CHUNK).forEach { upsertTrails(it) }
        species.chunked(CHUNK).forEach { upsertSpecies(it) }
        trails.chunked(CHUNK).forEach { chunk -> clearTrailSpecies(chunk.map { it.id }) }
        trailSpecies.chunked(CHUNK).forEach { insertTrailSpecies(it) }
        clearMembers(region.code)
        trails.chunked(CHUNK).forEach { chunk -> insertMembers(chunk.map { TrailRegionMemberEntity(region.code, it.id) }) }
        val kept = trails.mapTo(HashSet()) { it.id }
        (previous - kept).chunked(CHUNK).forEach { deleteUnused(it) }
        deleteOrphanSpecies()
        deletePois(region.code)
        pois.chunked(CHUNK).forEach { upsertPois(it) }
        upsertRegion(region)
        deleteDanglingAliases()
    }

    @Transaction
    open suspend fun remove(code: String) {
        val previous = memberIds(code)
        clearMembers(code)
        previous.chunked(CHUNK).forEach { deleteUnused(it) }
        deleteOrphanSpecies()
        deletePois(code)
        deleteRegion(code)
        deleteDanglingAliases()
    }

    @Upsert
    protected abstract suspend fun upsertAliases(aliases: List<TrailAliasEntity>)

    /** Saved trails whose ID is now an alias move to the trail it points to (once, if saved under both). */
    @Query(
        """
        UPDATE OR REPLACE saved_trails SET trail_id = (SELECT trail_id FROM trail_aliases WHERE alias_id = saved_trails.trail_id)
        WHERE trail_id IN (SELECT alias_id FROM trail_aliases)
        """,
    )
    protected abstract suspend fun moveSavedToAliasTargets()

    /** Trails in collections (Session 23D) follow their merged trail the same way. */
    @Query(
        """
        UPDATE OR REPLACE collection_items SET item_id = (SELECT trail_id FROM trail_aliases WHERE alias_id = collection_items.item_id)
        WHERE kind = 'TRAIL' AND item_id IN (SELECT alias_id FROM trail_aliases)
        """,
    )
    protected abstract suspend fun moveCollectedToAliasTargets()

    @Query(
        """
        UPDATE offline_regions SET trail_id = (SELECT trail_id FROM trail_aliases WHERE alias_id = offline_regions.trail_id)
        WHERE trail_id IN (SELECT alias_id FROM trail_aliases)
        """,
    )
    protected abstract suspend fun moveOfflineToAliasTargets()

    /** Aliases pointing at trails that are no longer on the phone. */
    @Query("DELETE FROM trail_aliases WHERE trail_id NOT IN (SELECT id FROM trails)")
    protected abstract suspend fun deleteDanglingAliases()

    /** Species lists of trails that are gone, then species no trail lists. */
    protected open suspend fun deleteOrphanSpecies() {
        deleteSpeciesOfMissingTrails()
        deleteUnlistedSpecies()
    }

    @Upsert
    protected abstract suspend fun upsertPois(pois: List<PoiEntity>)

    @Query("DELETE FROM pois WHERE region_code = :code")
    protected abstract suspend fun deletePois(code: String)

    @Upsert
    protected abstract suspend fun upsertTrails(trails: List<TrailEntity>)

    @Upsert
    protected abstract suspend fun upsertSpecies(species: List<SpeciesEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertTrailSpecies(rows: List<TrailSpeciesEntity>)

    @Query("DELETE FROM trail_species WHERE trail_id IN (:trailIds)")
    protected abstract suspend fun clearTrailSpecies(trailIds: List<String>)

    @Query("DELETE FROM trail_species WHERE trail_id NOT IN (SELECT id FROM trails)")
    protected abstract suspend fun deleteSpeciesOfMissingTrails()

    @Query("DELETE FROM species WHERE scientific_name NOT IN (SELECT scientific_name FROM trail_species)")
    protected abstract suspend fun deleteUnlistedSpecies()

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
        AND id NOT IN (SELECT trail_id FROM saved_trails)
        AND id NOT IN (SELECT item_id FROM collection_items WHERE kind = 'TRAIL')
        """,
    )
    protected abstract suspend fun deleteUnused(ids: List<String>)

    private companion object {
        /** Under SQLite's 999-variable limit on older Android versions. */
        const val CHUNK = 500
    }
}
