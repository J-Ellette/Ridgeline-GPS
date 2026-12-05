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
import com.jamesellette.trailmaster.core.database.entity.ExportEntity
import com.jamesellette.trailmaster.core.database.entity.IntegrationConsentEntity
import com.jamesellette.trailmaster.core.database.entity.SyncJobEntity
import com.jamesellette.trailmaster.core.database.entity.SyncedActivityEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Connected apps (Session 14B): consents, the sync queue, and what's been synced. */
@Dao
abstract class IntegrationDao {
    @Query("SELECT * FROM integration_consents")
    abstract fun observeConsents(): Flow<List<IntegrationConsentEntity>>

    @Query("SELECT * FROM integration_consents WHERE provider_id = :providerId")
    abstract suspend fun consent(providerId: String): IntegrationConsentEntity?

    @Upsert
    abstract suspend fun upsertConsent(consent: IntegrationConsentEntity)

    @Query("UPDATE integration_consents SET last_synced_at = :at, last_error = NULL WHERE provider_id = :providerId")
    abstract suspend fun markSynced(providerId: String, at: Instant)

    @Query("UPDATE integration_consents SET last_error = :error WHERE provider_id = :providerId")
    abstract suspend fun markError(providerId: String, error: String?)

    @Query("SELECT * FROM sync_jobs ORDER BY created_at")
    abstract fun observeJobs(): Flow<List<SyncJobEntity>>

    @Query("SELECT * FROM sync_jobs WHERE provider_id = :providerId ORDER BY created_at")
    abstract suspend fun jobs(providerId: String): List<SyncJobEntity>

    @Insert
    abstract suspend fun insertJob(job: SyncJobEntity): Long

    @Query("DELETE FROM sync_jobs WHERE id = :id")
    abstract suspend fun deleteJob(id: Long)

    @Query("UPDATE sync_jobs SET attempts = attempts + 1, last_error = :error WHERE id = :id")
    abstract suspend fun failJob(id: Long, error: String?)

    @Query("SELECT external_id FROM synced_activities WHERE provider_id = :providerId AND external_id IN (:externalIds)")
    abstract suspend fun syncedIds(providerId: String, externalIds: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertSynced(activity: SyncedActivityEntity)

    @Query("SELECT COUNT(*) FROM synced_activities WHERE provider_id = :providerId AND duplicate = 0")
    abstract fun observeImportedCount(providerId: String): Flow<Int>

    /** Queues a hike to send; does nothing if it's queued or sent already. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun queueExport(export: ExportEntity): Long

    @Upsert
    abstract suspend fun upsertExport(export: ExportEntity)

    @Query("SELECT * FROM exports WHERE provider_id = :providerId AND state IN ('QUEUED', 'PROCESSING') ORDER BY updated_at")
    abstract suspend fun pendingExports(providerId: String): List<ExportEntity>

    @Query("SELECT * FROM exports WHERE recording_id = :recordingId")
    abstract fun observeExports(recordingId: Long): Flow<List<ExportEntity>>

    @Query("SELECT * FROM exports WHERE state IN ('QUEUED', 'PROCESSING')")
    abstract fun observePendingExports(): Flow<List<ExportEntity>>

    @Query("DELETE FROM exports WHERE provider_id = :providerId AND recording_id = :recordingId")
    abstract suspend fun deleteExport(providerId: String, recordingId: Long)

    @Query("DELETE FROM exports WHERE provider_id = :providerId")
    protected abstract suspend fun deleteExports(providerId: String)

    @Query("DELETE FROM sync_jobs WHERE provider_id = :providerId")
    protected abstract suspend fun deleteJobs(providerId: String)

    @Query("DELETE FROM synced_activities WHERE provider_id = :providerId")
    protected abstract suspend fun deleteSynced(providerId: String)

    @Query("UPDATE integration_consents SET revoked_at = :at, last_error = NULL WHERE provider_id = :providerId")
    protected abstract suspend fun revoke(providerId: String, at: Instant)

    /**
     * Forgets a provider after disconnecting: consent withdrawn, queued syncs, the list of what was
     * synced and what was sent (the app's IDs for the user's hikes) dropped. Hikes it brought in stay
     * (they're the user's own).
     */
    @Transaction
    open suspend fun disconnect(providerId: String, at: Instant) {
        revoke(providerId, at)
        deleteJobs(providerId)
        deleteSynced(providerId)
        deleteExports(providerId)
    }
}
