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
import java.time.Instant

/**
 * A multi-day expedition (Session E02, version 28). It keeps the route's ID but no foreign key: the record and
 * its journal outlive the route being deleted, since its days are a snapshot.
 */
@Entity(tableName = "expeditions", indices = [Index("route_id"), Index("status")])
data class ExpeditionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "route_id") val routeId: Long,
    val name: String,
    /** ISO date, the first day. */
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "time_zone") val timeZone: String,
    /** Minutes after midnight that each day's walking is planned to start. */
    @ColumnInfo(name = "depart_minutes") val departMinutes: Int,
    /** An [com.jamesellette.trailmaster.core.model.ExpeditionStatus] name. */
    val status: String,
    @ColumnInfo(name = "current_day") val currentDay: Int,
    @ColumnInfo(name = "last_along_m") val lastAlongMeters: Double?,
    @ColumnInfo(name = "last_along_at") val lastAlongAt: Instant?,
    /** Reviewed check kinds, comma-separated. */
    val reviewed: String,
    @ColumnInfo(name = "started_at") val startedAt: Instant?,
    @ColumnInfo(name = "finished_at") val finishedAt: Instant?,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** A day of an expedition, as planned (Session E02). */
@Entity(
    tableName = "expedition_days",
    primaryKeys = ["expedition_id", "number"],
    foreignKeys = [ForeignKey(entity = ExpeditionEntity::class, parentColumns = ["id"], childColumns = ["expedition_id"], onDelete = ForeignKey.CASCADE)],
)
data class ExpeditionDayEntity(
    @ColumnInfo(name = "expedition_id") val expeditionId: Long,
    val number: Int,
    val name: String,
    @ColumnInfo(name = "from_m") val fromMeters: Double,
    @ColumnInfo(name = "to_m") val toMeters: Double,
    @ColumnInfo(name = "camp_name") val campName: String?,
    @ColumnInfo(name = "camp_lat") val campLat: Double?,
    @ColumnInfo(name = "camp_lon") val campLon: Double?,
    @ColumnInfo(name = "camp_poi_id") val campPoiId: String?,
    @ColumnInfo(name = "delay_days") val delayDays: Int,
    @ColumnInfo(name = "moving_s") val movingSeconds: Long?,
    @ColumnInfo(name = "start_lat") val startLat: Double?,
    @ColumnInfo(name = "start_lon") val startLon: Double?,
)

/**
 * The hiker's correction to the journal (Session E02): a recording, marker or photo moved to [day], or with
 * null left out. The item itself is never changed.
 */
@Entity(
    tableName = "expedition_corrections",
    primaryKeys = ["expedition_id", "item_kind", "item_id"],
    foreignKeys = [ForeignKey(entity = ExpeditionEntity::class, parentColumns = ["id"], childColumns = ["expedition_id"], onDelete = ForeignKey.CASCADE)],
)
data class ExpeditionCorrectionEntity(
    @ColumnInfo(name = "expedition_id") val expeditionId: Long,
    /** A [com.jamesellette.trailmaster.core.model.JournalKind] name. */
    @ColumnInfo(name = "item_kind") val itemKind: String,
    @ColumnInfo(name = "item_id") val itemId: Long,
    val day: Int?,
)
