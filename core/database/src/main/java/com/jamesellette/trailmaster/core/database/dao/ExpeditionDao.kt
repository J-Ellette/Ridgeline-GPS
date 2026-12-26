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
import com.jamesellette.trailmaster.core.database.entity.ExpeditionCorrectionEntity
import com.jamesellette.trailmaster.core.database.entity.ExpeditionDayEntity
import com.jamesellette.trailmaster.core.database.entity.ExpeditionEntity
import kotlinx.coroutines.flow.Flow

/** Expeditions, their days and the journal's corrections (Session E02). */
@Dao
abstract class ExpeditionDao {
    @Query("SELECT * FROM expeditions ORDER BY start_date DESC, id DESC")
    abstract fun observeAll(): Flow<List<ExpeditionEntity>>

    @Query("SELECT * FROM expeditions WHERE id = :id")
    abstract fun observe(id: Long): Flow<ExpeditionEntity?>

    @Query("SELECT * FROM expeditions WHERE id = :id")
    abstract suspend fun get(id: Long): ExpeditionEntity?

    /** The one on the trail, if any: the most recently started. */
    @Query("SELECT * FROM expeditions WHERE status = 'ACTIVE' ORDER BY started_at DESC LIMIT 1")
    abstract fun observeActive(): Flow<ExpeditionEntity?>

    @Query("SELECT * FROM expeditions WHERE status = 'ACTIVE' ORDER BY started_at DESC LIMIT 1")
    abstract suspend fun active(): ExpeditionEntity?

    @Query("SELECT * FROM expeditions WHERE route_id = :routeId ORDER BY id DESC")
    abstract fun observeForRoute(routeId: Long): Flow<List<ExpeditionEntity>>

    @Query("SELECT * FROM expedition_days WHERE expedition_id = :id ORDER BY number")
    abstract fun observeDays(id: Long): Flow<List<ExpeditionDayEntity>>

    @Query("SELECT * FROM expedition_days WHERE expedition_id = :id ORDER BY number")
    abstract suspend fun days(id: Long): List<ExpeditionDayEntity>

    @Query("SELECT * FROM expedition_days ORDER BY expedition_id, number")
    abstract fun observeAllDays(): Flow<List<ExpeditionDayEntity>>

    @Query("SELECT * FROM expedition_corrections WHERE expedition_id = :id")
    abstract fun observeCorrections(id: Long): Flow<List<ExpeditionCorrectionEntity>>

    @Insert
    protected abstract suspend fun insert(expedition: ExpeditionEntity): Long

    @Update
    abstract suspend fun update(expedition: ExpeditionEntity)

    @Insert
    protected abstract suspend fun insertDays(days: List<ExpeditionDayEntity>)

    @Query("DELETE FROM expedition_days WHERE expedition_id = :id")
    protected abstract suspend fun clearDays(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun setCorrection(correction: ExpeditionCorrectionEntity)

    @Query("DELETE FROM expedition_corrections WHERE expedition_id = :id AND item_kind = :kind AND item_id = :itemId")
    abstract suspend fun clearCorrection(id: Long, kind: String, itemId: Long)

    @Query("DELETE FROM expeditions WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Transaction
    open suspend fun create(expedition: ExpeditionEntity, days: List<ExpeditionDayEntity>): Long {
        val id = insert(expedition)
        insertDays(days.map { it.copy(expeditionId = id) })
        return id
    }

    /** The expedition and all its days, replaced together. */
    @Transaction
    open suspend fun save(expedition: ExpeditionEntity, days: List<ExpeditionDayEntity>) {
        update(expedition)
        clearDays(expedition.id)
        insertDays(days.map { it.copy(expeditionId = expedition.id) })
    }
}
