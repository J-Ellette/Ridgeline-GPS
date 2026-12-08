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
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.jamesellette.trailmaster.core.database.entity.CollectionEntity
import com.jamesellette.trailmaster.core.database.entity.CollectionItemEntity
import com.jamesellette.trailmaster.core.database.entity.TrailEntity
import com.jamesellette.trailmaster.core.model.ItemKind
import com.jamesellette.trailmaster.core.model.SavedList
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** A collection with how many things are in it. */
data class CollectionWithCount(
    @Embedded val collection: CollectionEntity,
    @ColumnInfo(name = "item_count") val itemCount: Int,
)

/** A saved trail with the list it's on and when it was saved. */
data class SavedTrailRow(
    @Embedded val trail: TrailEntity,
    @ColumnInfo(name = "saved_list") val list: SavedList,
    @ColumnInfo(name = "saved_at") val savedAt: Instant,
)

/** Collections (Session 23D), and the saved-trails view the library lists. */
@Dao
abstract class CollectionDao {
    @Query(
        """
        SELECT collections.*, (SELECT COUNT(*) FROM collection_items WHERE collection_id = collections.id) AS item_count
        FROM collections ORDER BY updated_at DESC
        """,
    )
    abstract fun observeAll(): Flow<List<CollectionWithCount>>

    @Query("SELECT * FROM collections WHERE id = :id")
    abstract fun observe(id: Long): Flow<CollectionEntity?>

    @Query("SELECT * FROM collection_items WHERE collection_id = :id ORDER BY added_at DESC")
    abstract fun observeItems(id: Long): Flow<List<CollectionItemEntity>>

    /** The collections [itemId] of [kind] is in. */
    @Query("SELECT collection_id FROM collection_items WHERE kind = :kind AND item_id = :itemId")
    abstract fun observeMembership(kind: ItemKind, itemId: String): Flow<List<Long>>

    @Insert
    abstract suspend fun insert(collection: CollectionEntity): Long

    @Query("UPDATE collections SET name = :name, updated_at = :now WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String, now: Instant)

    @Query("UPDATE collections SET updated_at = :now WHERE id IN (:ids)")
    protected abstract suspend fun touch(ids: List<Long>, now: Instant)

    /** Deletes the collection; what was in it stays in the library. */
    @Query("DELETE FROM collections WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertItems(items: List<CollectionItemEntity>)

    @Query("DELETE FROM collection_items WHERE collection_id = :collectionId AND kind = :kind AND item_id = :itemId")
    protected abstract suspend fun deleteItem(collectionId: Long, kind: ItemKind, itemId: String)

    /** Takes a deleted route, recording or place out of every collection. */
    @Query("DELETE FROM collection_items WHERE kind = :kind AND item_id = :itemId")
    abstract suspend fun forget(kind: ItemKind, itemId: String)

    /** Adds each of [items] to the collection (things already there keep their date). */
    @Transaction
    open suspend fun add(collectionId: Long, items: List<Pair<ItemKind, String>>, now: Instant) {
        insertItems(items.map { (kind, id) -> CollectionItemEntity(collectionId, kind, id, now) })
        touch(listOf(collectionId), now)
    }

    @Transaction
    open suspend fun remove(collectionId: Long, items: List<Pair<ItemKind, String>>, now: Instant) {
        items.forEach { (kind, id) -> deleteItem(collectionId, kind, id) }
        touch(listOf(collectionId), now)
    }

    /** Puts one thing in exactly [collectionIds]: added where it's missing, taken out of the others. */
    @Transaction
    open suspend fun setMembership(kind: ItemKind, itemId: String, collectionIds: Set<Long>, now: Instant) {
        val before = membership(kind, itemId).toSet()
        (before - collectionIds).forEach { deleteItem(it, kind, itemId) }
        insertItems((collectionIds - before).map { CollectionItemEntity(it, kind, itemId, now) })
        touch((before xor collectionIds).toList(), now)
    }

    @Query("SELECT collection_id FROM collection_items WHERE kind = :kind AND item_id = :itemId")
    protected abstract suspend fun membership(kind: ItemKind, itemId: String): List<Long>

    /** Every saved trail with its list, most recently saved first (a trail on both lists comes twice). */
    @Query(
        """
        SELECT trails.*, saved_trails.list AS saved_list, saved_trails.saved_at AS saved_at
        FROM saved_trails JOIN trails ON trails.id = saved_trails.trail_id
        ORDER BY saved_trails.saved_at DESC
        """,
    )
    abstract fun observeSavedTrails(): Flow<List<SavedTrailRow>>

    private infix fun Set<Long>.xor(other: Set<Long>): Set<Long> = (this - other) + (other - this)
}
