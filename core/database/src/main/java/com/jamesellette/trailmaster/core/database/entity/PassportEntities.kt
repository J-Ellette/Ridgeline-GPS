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

/**
 * What one recording walked of one trail (Session E03, version 29): which of the trail's points, checked as in
 * Session 23G, it came within 30 m of. Kept per recording so deleting one hike leaves what the others walked;
 * deleted with its recording.
 */
@Entity(
    tableName = "passport_coverage",
    primaryKeys = ["recording_id", "trail_id"],
    foreignKeys = [ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("trail_id")],
)
class PassportCoverageEntity(
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    @ColumnInfo(name = "trail_id") val trailId: String,
    val samples: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val bits: ByteArray,
)

/** A summit one recording reached (Session E03): within 150 m of a peak. */
@Entity(
    tableName = "passport_summits",
    primaryKeys = ["recording_id", "poi_id"],
    foreignKeys = [ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("poi_id")],
)
data class PassportSummitEntity(
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    @ColumnInfo(name = "poi_id") val poiId: String,
)

/**
 * A recording the passport has worked out (Session E03), and against what: its [signature] changes when the
 * recording is edited or replaced, or the trail files change, and it's worked out again.
 */
@Entity(
    tableName = "passport_counted",
    foreignKeys = [ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
)
data class PassportCountedEntity(
    @PrimaryKey @ColumnInfo(name = "recording_id") val recordingId: Long,
    val signature: String,
)
