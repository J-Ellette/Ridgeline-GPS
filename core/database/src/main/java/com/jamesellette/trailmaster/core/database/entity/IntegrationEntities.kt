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
import androidx.room.PrimaryKey
import java.time.Instant

/**
 * A trail ID that a newer trail file merged into another trail (a copy, or a piece of a split trail),
 * so saved trails, offline maps and old links still reach it (Session 14B).
 */
@Entity(tableName = "trail_aliases", indices = [Index("trail_id")])
data class TrailAliasEntity(
    @PrimaryKey @ColumnInfo(name = "alias_id") val aliasId: String,
    @ColumnInfo(name = "trail_id") val trailId: String,
)

/**
 * The user's consent for one connected app: when it was given and, after disconnecting, withdrawn.
 * A provider is connected while [revokedAt] is null. Sign-in details are never stored here: they are
 * encrypted with a key in the Android Keystore (CredentialStore).
 */
@Entity(tableName = "integration_consents")
data class IntegrationConsentEntity(
    @PrimaryKey @ColumnInfo(name = "provider_id") val providerId: String,
    @ColumnInfo(name = "granted_at") val grantedAt: Instant,
    @ColumnInfo(name = "revoked_at") val revokedAt: Instant?,
    /** Which wording of the provider's consent text the user agreed to. */
    @ColumnInfo(name = "consent_version") val consentVersion: Int,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Instant?,
    @ColumnInfo(name = "last_error") val lastError: String?,
)

/** A sync waiting to run (it runs when there's a connection, and is retried until it succeeds). */
@Entity(tableName = "sync_jobs", indices = [Index("provider_id")])
data class SyncJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "provider_id") val providerId: String,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    val attempts: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
)

/** An activity already brought in from a provider, so it isn't brought in twice. */
@Entity(tableName = "synced_activities", primaryKeys = ["provider_id", "external_id"])
data class SyncedActivityEntity(
    @ColumnInfo(name = "provider_id") val providerId: String,
    @ColumnInfo(name = "external_id") val externalId: String,
    val name: String,
    /** It matched a hike already on the phone (same start time and length), so it wasn't added again. */
    val duplicate: Boolean,
    @ColumnInfo(name = "synced_at") val syncedAt: Instant,
)

/**
 * A hike being sent to a connected app (Session 19B: Strava), or sent already. One row per hike and
 * app, so a hike goes once: [externalId] is set when the app has it, and it's never sent again.
 */
@Entity(tableName = "exports", primaryKeys = ["provider_id", "recording_id"], indices = [Index("recording_id")])
data class ExportEntity(
    @ColumnInfo(name = "provider_id") val providerId: String,
    @ColumnInfo(name = "recording_id") val recordingId: Long,
    /** QUEUED, PROCESSING (the app has the file and is still reading it), DONE or FAILED. */
    val state: String,
    /** The app's reference for a file it's still processing (Strava's upload ID). */
    val ref: String? = null,
    /** The app's ID for the hike once it's there (Strava's activity ID), for "View on Strava". */
    @ColumnInfo(name = "external_id") val externalId: String? = null,
    /** Why it couldn't go (the app turned the file down); not retried. */
    val error: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
