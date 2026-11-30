/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert

/**
 * Downloaded map tiles, kept apart from [TrailMasterDatabase] so hundreds of megabytes of images
 * never slow down or bloat the database that holds recordings. Tiles are keyed by their exact
 * URL, so every renderer (the native map, the 3D WebView, slope shading) finds them the same way.
 * A tile shared by two regions is stored once and deleted when no region needs it.
 */
@Database(version = 1, exportSchema = true, entities = [TileEntity::class, RegionTileEntity::class])
abstract class OfflineTileDatabase : RoomDatabase() {
    abstract fun tileDao(): OfflineTileDao

    companion object {
        const val NAME = "offline-tiles.db"
    }
}

@Entity(tableName = "tiles")
data class TileEntity(
    @PrimaryKey val url: String,
    /** The image, or empty when the server said there is no tile here (stored so offline maps know). */
    val data: ByteArray,
    @ColumnInfo(name = "http_code") val httpCode: Int,
    @ColumnInfo(name = "content_type") val contentType: String?,
    @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
) {
    override fun equals(other: Any?) = other is TileEntity && other.url == url && other.fetchedAt == fetchedAt
    override fun hashCode() = url.hashCode()
}

/** Which tiles a region needs, and which of them it has downloaded. */
@Entity(
    tableName = "region_tiles",
    primaryKeys = ["region_id", "url"],
    indices = [Index("url"), Index("region_id", "done")],
)
data class RegionTileEntity(
    @ColumnInfo(name = "region_id") val regionId: Long,
    val url: String,
    val done: Boolean = false,
)

@Dao
interface OfflineTileDao {
    /** Blocking on purpose: the HTTP interceptor runs on OkHttp's threads. */
    @Query("SELECT * FROM tiles WHERE url = :url")
    fun tile(url: String): TileEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM tiles WHERE url = :url)")
    suspend fun hasTile(url: String): Boolean

    @Upsert
    suspend fun upsert(tile: TileEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRegionTiles(tiles: List<RegionTileEntity>)

    @Query("SELECT COUNT(*) FROM region_tiles WHERE region_id = :regionId")
    suspend fun regionTileCount(regionId: Long): Long

    @Query("SELECT COUNT(*) FROM region_tiles WHERE region_id = :regionId AND done = 1")
    suspend fun doneCount(regionId: Long): Long

    @Query("SELECT url FROM region_tiles WHERE region_id = :regionId AND done = 0 LIMIT :limit")
    suspend fun pending(regionId: Long, limit: Int): List<String>

    @Query("SELECT url FROM region_tiles WHERE region_id = :regionId")
    suspend fun regionUrls(regionId: Long): List<String>

    @Query("UPDATE region_tiles SET done = 1 WHERE region_id = :regionId AND url IN (:urls)")
    suspend fun markDone(regionId: Long, urls: List<String>)

    /** For "update": everything is downloaded again. */
    @Query("UPDATE region_tiles SET done = 0 WHERE region_id = :regionId")
    suspend fun resetRegion(regionId: Long)

    @Query(
        """
        SELECT COALESCE(SUM(LENGTH(t.data)), 0) FROM tiles t
        JOIN region_tiles r ON r.url = t.url
        WHERE r.region_id = :regionId AND r.done = 1
        """,
    )
    suspend fun regionBytes(regionId: Long): Long

    @Query("DELETE FROM region_tiles WHERE region_id = :regionId")
    suspend fun deleteRegionTiles(regionId: Long)

    @Query("DELETE FROM tiles WHERE NOT EXISTS (SELECT 1 FROM region_tiles r WHERE r.url = tiles.url)")
    suspend fun deleteUnusedTiles(): Int

    @Transaction
    suspend fun deleteRegion(regionId: Long) {
        deleteRegionTiles(regionId)
        deleteUnusedTiles()
    }
}
