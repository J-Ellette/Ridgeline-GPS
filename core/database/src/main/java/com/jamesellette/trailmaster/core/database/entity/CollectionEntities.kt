/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.jamesellette.trailmaster.core.model.ItemKind
import java.time.Instant

/** A named collection of routes, recordings, places and trails (Session 23D). */
@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/**
 * One thing in a collection: a route, recording or place by its row ID, or a trail by its ID. The same
 * thing can be in several collections. A trail in a collection is kept on the phone, like a saved one.
 */
@Entity(
    tableName = "collection_items",
    primaryKeys = ["collection_id", "kind", "item_id"],
    foreignKeys = [
        ForeignKey(
            entity = CollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collection_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("kind", "item_id")],
)
data class CollectionItemEntity(
    @ColumnInfo(name = "collection_id") val collectionId: Long,
    val kind: ItemKind,
    @ColumnInfo(name = "item_id") val itemId: String,
    @ColumnInfo(name = "added_at") val addedAt: Instant,
)
