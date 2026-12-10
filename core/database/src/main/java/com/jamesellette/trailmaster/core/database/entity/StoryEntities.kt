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
 * A photo from a hike (Session 23G, version 22). The file is in the app's private storage; deleted with the hike.
 * Photo backup (Session W3, version 23) gives it a lasting [backupUid] and notes when the account has it.
 */
@Entity(
    tableName = "hike_photos",
    foreignKeys = [ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recording_id"), Index(value = ["backup_uid"], unique = true)],
)
data class HikePhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    /** Relative to the app's files folder. */
    val file: String,
    val lat: Double?,
    val lon: Double?,
    @ColumnInfo(name = "taken_at") val takenAt: Instant,
    /** A [com.jamesellette.trailmaster.core.model.PhotoPlacement] name. */
    @ColumnInfo(name = "placed_by") val placedBy: String,
    /** Its ID on the account (a UUID), made when it's first backed up or brought from the account (W3). */
    @ColumnInfo(name = "backup_uid") val backupUid: String? = null,
    /** The account has this photo: sent from here, or brought from there (W3). */
    @ColumnInfo(name = "backed_up", defaultValue = "0") val backedUp: Boolean = false,
)

/** A backed-up photo deleted on this phone, to delete from the account at the next photo backup (Session W3). */
@Entity(tableName = "photo_backup_deletions")
data class PhotoBackupDeletionEntity(@PrimaryKey val uid: String)

/** The forecast for a hike's start as the phone had it then (Session 23G), for the timeline. */
@Entity(
    tableName = "hike_weather",
    foreignKeys = [ForeignKey(entity = RecordingEntity::class, parentColumns = ["id"], childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
)
data class HikeWeatherEntity(
    @PrimaryKey @ColumnInfo(name = "recording_id") val recordingId: Long,
    val at: Instant,
    @ColumnInfo(name = "temperature_c") val temperatureC: Double,
    val summary: String,
    @ColumnInfo(name = "wind_kmh") val windKmh: Double?,
    @ColumnInfo(name = "precipitation_chance") val precipitationChance: Int?,
)

/**
 * How much of a trail this phone's hikes have walked (Session 23G): which of its points, checked every
 * 25 m, a track came within 30 m of ([bits], one bit each, [samples] of them), so later hikes add to it.
 */
@Entity(tableName = "trail_progress", indices = [Index("done_at")])
class TrailProgressEntity(
    @PrimaryKey @ColumnInfo(name = "trail_id") val trailId: String,
    val samples: Int,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val bits: ByteArray,
    val share: Double,
    @ColumnInfo(name = "done_recording_id") val doneRecordingId: Long?,
    @ColumnInfo(name = "done_at") val doneAt: Instant?,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/** A hike already counted in [TrailProgressEntity] (Session 23G). */
@Entity(tableName = "progress_counted")
data class ProgressCountedEntity(@PrimaryKey @ColumnInfo(name = "recording_id") val recordingId: Long)
