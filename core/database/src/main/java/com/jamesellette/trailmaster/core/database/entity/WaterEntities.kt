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
 * A community water report (Session 23F, version 21): the phone's copy of reports read from the server, so
 * the POI sheet and trail pages show them offline, and this account's reports waiting for signal.
 */
@Entity(tableName = "water_reports", indices = [Index("lat", "lon"), Index("poi_id"), Index("observed_at")])
data class WaterReportEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "poi_id") val poiId: String?,
    val lat: Double,
    val lon: Double,
    /** "flowing", "low" or "dry". */
    val status: String,
    val note: String,
    @ColumnInfo(name = "observed_at") val observedAt: Instant,
    @ColumnInfo(name = "reported_at") val reportedAt: Instant,
    val synced: Boolean,
    val mine: Boolean,
    /** The field marker a report was made from (this phone only), so it isn't offered again. */
    @ColumnInfo(name = "marker_id") val markerId: Long? = null,
)

/** A Water dry marker the hiker was asked about (Session 23F): shared or turned down, it isn't asked again. */
@Entity(tableName = "water_marker_offers")
data class WaterMarkerOfferEntity(
    @PrimaryKey @ColumnInfo(name = "marker_id") val markerId: Long,
    @ColumnInfo(name = "answered_at") val answeredAt: Instant,
)
