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

/** A long-distance route from the long-distance routes file (AT, PCT, CDT, ...). */
@Entity(tableName = "long_distance_routes")
data class LongDistanceRouteEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "official_name") val officialName: String?,
    @ColumnInfo(name = "length_m") val lengthMeters: Double,
    @ColumnInfo(name = "ascent_m") val ascentMeters: Double,
    @ColumnInfo(name = "descent_m") val descentMeters: Double,
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
    @ColumnInfo(name = "profile_spacing_m") val profileSpacingMeters: Double,
    @ColumnInfo(name = "agency_match") val agencyMatch: Double?,
    /** The route's trail miles, alternates and resupply towns as the routes file has them (JSON; Session 17C). */
    val extras: String? = null,
)

/**
 * One section of a route, in order from the route's start. Its line is an encoded polyline running in
 * the route's direction; its profile is whole metres, comma-separated.
 */
@Entity(
    tableName = "long_distance_sections",
    primaryKeys = ["route_id", "idx"],
    indices = [Index("trail_id")],
)
data class LongDistanceSectionEntity(
    @ColumnInfo(name = "route_id") val routeId: String,
    val idx: Int,
    @ColumnInfo(name = "trail_id") val trailId: String,
    val name: String,
    @ColumnInfo(name = "length_m") val lengthMeters: Double,
    @ColumnInfo(name = "ascent_m") val ascentMeters: Double,
    @ColumnInfo(name = "descent_m") val descentMeters: Double,
    @ColumnInfo(name = "gap_before_m") val gapBeforeMeters: Double,
    @ColumnInfo(name = "geometry_polyline") val geometryPolyline: String,
    val profile: String,
)

/**
 * The user's stages for a route and their direction. [cuts] are distances along the route
 * (comma-separated metres); null means the stages are the route's sections. Kept when the routes
 * file is updated or removed: it's the user's own plan.
 */
@Entity(tableName = "stage_plans")
data class StagePlanEntity(
    @PrimaryKey @ColumnInfo(name = "route_id") val routeId: String,
    val reversed: Boolean,
    val cuts: String?,
)
