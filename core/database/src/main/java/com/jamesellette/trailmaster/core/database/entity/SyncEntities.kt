/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import com.jamesellette.trailmaster.core.model.ItemKind

/**
 * A kept thing's lasting ID (Session 23E), the same on every phone and in every backup, beside its row
 * number on this phone. A trail's is its trail ID. The row outlives the thing: once synced, a row whose
 * thing is gone tells sync to delete it from the account too.
 */
@Entity(
    tableName = "sync_ids",
    primaryKeys = ["kind", "local_id"],
    indices = [Index(value = ["kind", "uid"], unique = true)],
)
data class SyncIdEntity(
    val kind: ItemKind,
    @ColumnInfo(name = "local_id") val localId: String,
    val uid: String,
    /** What the thing looked like when last sent to or read from the account; null if never synced. */
    @ColumnInfo(name = "synced_fingerprint") val syncedFingerprint: String? = null,
    /** The account's time for its copy (epoch ms), so a copy already here isn't read again. */
    @ColumnInfo(name = "server_updated") val serverUpdated: Long? = null,
)
