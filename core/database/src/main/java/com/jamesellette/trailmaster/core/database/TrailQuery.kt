/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.database

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeTime
import com.jamesellette.trailmaster.core.model.TrailFilter
import com.jamesellette.trailmaster.core.model.TrailForm
import com.jamesellette.trailmaster.core.model.TrailShape
import kotlin.math.cos

/** How [TrailQuery] orders what it finds. */
enum class TrailOrder {
    /**
     * For drawing an area: trails that lie mostly inside it first (the ones you're looking at), then
     * the ones passing through, longest first. Long trails then don't crowd out short local ones.
     */
    IN_AREA,

    /** Nearest start to a point first. */
    NEAREST,
}

/** Builds the Explore query: trails in an area and/or matching words, passing a [TrailFilter]. */
object TrailQuery {
    fun build(
        filter: TrailFilter = TrailFilter(),
        area: BoundingBox? = null,
        /** A safe FTS4 MATCH expression (see FtsQuery in :core:data), or null for no text search. */
        ftsQuery: String? = null,
        order: TrailOrder = TrailOrder.IN_AREA,
        near: GeoPoint? = null,
        limit: Int = 200,
    ): SupportSQLiteQuery {
        val where = mutableListOf<String>()
        val args = mutableListOf<Any>()
        val from = if (ftsQuery != null) {
            where += "trails_fts MATCH ?"
            args += ftsQuery
            "trails JOIN trails_fts ON trails.rowid = trails_fts.rowid"
        } else {
            "trails"
        }
        if (area != null) {
            where += "trails.north >= ? AND trails.south <= ? AND trails.east >= ? AND trails.west <= ?"
            args.addAll(listOf(area.south, area.north, area.west, area.east))
        }
        filter.maxLengthMeters?.let {
            where += "trails.length_m <= ?"
            args += it
        }
        filter.maxAscentMeters?.let {
            where += "trails.ascent_m <= ?"
            args += it
        }
        filter.maxMinutes?.let {
            // HikeTime.minutes, rounded the same way, so the list and the label agree.
            where += "ROUND(trails.length_m / ? + trails.ascent_m / ?) <= ?"
            args.addAll(listOf(HikeTime.METERS_PER_MINUTE, HikeTime.CLIMB_METERS_PER_MINUTE, it))
        }
        if (filter.forms.size == 1) {
            where += if (filter.forms.single() == TrailForm.LOOP) "trails.shape = ?" else "trails.shape != ?"
            args += TrailShape.LOOP.name
        }
        if (filter.difficulties.isNotEmpty()) {
            where += "trails.difficulty IN (${filter.difficulties.joinToString { "?" }})"
            args.addAll(filter.difficulties.map { it.name })
        }
        if (filter.landManagers.isNotEmpty()) {
            where += "trails.land_manager IN (${filter.landManagers.joinToString { "?" }})"
            args.addAll(filter.landManagers.map { it.name })
        }
        // Unknown (NULL) passes: missing data never hides a trail.
        if (filter.dogsAllowed) where += "(trails.dogs_allowed IS NULL OR trails.dogs_allowed != 0)"
        if (filter.carFree) where += "trails.transit_routes IS NOT NULL"
        if (filter.noPermit) where += "(trails.permit_required IS NULL OR trails.permit_required = 0)"

        val orderBy = when {
            order == TrailOrder.NEAREST && near != null -> {
                // Flat-earth distance is plenty for ordering; squeeze longitude by the latitude.
                val k = cos(Math.toRadians(near.latitude))
                args.addAll(listOf(near.latitude, near.latitude, near.longitude, k, near.longitude, k))
                "(trails.start_lat - ?) * (trails.start_lat - ?) + " +
                    "((trails.start_lon - ?) * ?) * ((trails.start_lon - ?) * ?), trails.name"
            }
            area != null -> {
                // Share of the trail's box inside the area, then length.
                args.addAll(listOf(area.north, area.south, area.east, area.west))
                "(MAX(0, MIN(trails.north, ?) - MAX(trails.south, ?)) * MAX(0, MIN(trails.east, ?) - MAX(trails.west, ?))) / " +
                    "((trails.north - trails.south + 1e-6) * (trails.east - trails.west + 1e-6)) DESC, trails.length_m DESC"
            }
            else -> "trails.name"
        }
        args += limit
        val sql = buildString {
            append("SELECT trails.* FROM ").append(from)
            if (where.isNotEmpty()) append(" WHERE ").append(where.joinToString(" AND "))
            append(" ORDER BY ").append(orderBy)
            append(" LIMIT ?")
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }
}
