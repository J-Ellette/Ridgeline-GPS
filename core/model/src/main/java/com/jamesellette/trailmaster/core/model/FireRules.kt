/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.LocalDate

/**
 * A fire restriction stage as the agencies name them (Session X6). Stage 1 usually means campfires only in
 * developed sites' rings; Stage 2, no fires at all; a closure, keep out. Each order says what it covers, so the
 * app always sends people to the order: it never says something is allowed.
 */
enum class FireStage(val rank: Int, val code: String) {
    NONE(0, "none"),

    /** A standing order all year (often fireworks, exploding targets, some places' campfires). */
    YEAR_ROUND(1, "yearround"),

    /** An order the source doesn't give a stage (a burn ban, a target shooting order, a campfire rule). */
    OTHER(2, "other"),
    STAGE_1(3, "1"),
    STAGE_2(4, "2"),

    /** Stage 3: the area is closed. */
    CLOSURE(5, "3"),
    ;

    /** Stage 1 and up: campfires are banned outside developed sites at least. */
    val bansCampfires: Boolean get() = rank >= STAGE_1.rank

    companion object {
        fun of(code: String): FireStage = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

/** One of the agency layers the file is built from: who publishes it, where it speaks for, and how it went. */
data class FireRuleSource(
    val id: String,
    val name: String,
    val owner: String,
    val covers: String,
    /** True when it speaks only for state and private land (its silence says nothing about federal land). */
    val stateLandsOnly: Boolean,
    val url: String,
    /** The layer's own last edit, when it says. */
    val updated: LocalDate?,
    /** False when the last run couldn't fetch it: its areas are from [lastGoodCheck]. */
    val ok: Boolean,
    /** For a failed source, its last good check (null: it never had one). */
    val lastGoodCheck: Instant?,
)

/** An area under one order (or, with [FireStage.NONE], where a source lists none). Rings are flat lon, lat pairs. */
class FireRuleArea(
    val source: String,
    val stage: FireStage,
    val title: String?,
    val what: String?,
    val where: String?,
    val unit: String?,
    val since: LocalDate?,
    val until: LocalDate?,
    val link: String?,
    private val west: Double,
    private val south: Double,
    private val east: Double,
    private val north: Double,
    /** Flat lon, lat pairs per ring. */
    val rings: List<DoubleArray>,
) {
    private class Ring(val xy: DoubleArray) {
        private val indices = xy.indices step 2
        val left = indices.minOf { xy[it] }
        val right = indices.maxOf { xy[it] }
        val bottom = indices.minOf { xy[it + 1] }
        val top = indices.maxOf { xy[it + 1] }
        val size = (right - left) * (top - bottom)

        fun encloses(other: Ring) = left <= other.left && right >= other.right &&
            bottom <= other.bottom && top >= other.top

        fun crosses(a: GeoPoint, b: GeoPoint): Boolean {
            val x = a.longitude
            val y = a.latitude
            val u = b.longitude
            val v = b.latitude
            if (maxOf(x, u) < left || minOf(x, u) > right || maxOf(y, v) < bottom || minOf(y, v) > top) return false
            var j = xy.size - 2
            for (i in indices) {
                val dx = xy[i] - xy[j]
                val dy = xy[i + 1] - xy[j + 1]
                val det = (u - x) * dy - (v - y) * dx
                if (det != 0.0) {
                    val rx = xy[j] - x
                    val ry = xy[j + 1] - y
                    val t = (rx * dy - ry * dx) / det
                    val s = (rx * (v - y) - ry * (u - x)) / det
                    if (t in 0.0..1.0 && s in 0.0..1.0) return true
                }
                j = i
            }
            return false
        }
    }

    private val parts by lazy { rings.map(::Ring) }

    /** GeoJSON groups holes with their shell. An island inside a hole starts a new polygon. */
    fun polygons(): List<List<DoubleArray>> {
        val ordered = parts.sortedByDescending { it.size }
        val depths = IntArray(ordered.size)
        val shells = mutableMapOf<Int, MutableList<DoubleArray>>()
        for ((i, ring) in ordered.withIndex()) {
            val parent = (i - 1 downTo 0).firstOrNull { j ->
                val outer = ordered[j]
                outer.size > ring.size && outer.encloses(ring) && inRing(outer.xy, ring.xy[0], ring.xy[1])
            }
            if (parent != null) depths[i] = depths[parent] + 1
            if (parent == null || depths[i] % 2 == 0) shells[i] = mutableListOf(ring.xy)
            else shells.getValue(parent).add(ring.xy)
        }
        return shells.values.toList()
    }

    /** Inside when an odd number of rings hold it: holes and parts both work. */
    fun contains(p: GeoPoint): Boolean {
        val x = p.longitude
        val y = p.latitude
        if (x < west || x > east || y < south || y > north) return false
        return parts.count { x in it.left..it.right && y in it.bottom..it.top && inRing(it.xy, x, y) } % 2 == 1
    }

    /** A continuous route either starts inside or has to cross a boundary to enter. */
    fun intersects(line: List<GeoPoint>): Boolean {
        if (line.isEmpty()) return false
        if (contains(line.first())) return true
        for (i in 1 until line.size) {
            val a = line[i - 1]
            val b = line[i]
            if (maxOf(a.longitude, b.longitude) < west || minOf(a.longitude, b.longitude) > east ||
                maxOf(a.latitude, b.latitude) < south || minOf(a.latitude, b.latitude) > north) continue
            if (parts.any { it.crosses(a, b) }) return true
        }
        return false
    }

    /** Whether the order is in effect on [today] (an order past its end is left out even before the next file). */
    fun inEffect(today: LocalDate): Boolean = (since == null || !since.isAfter(today)) && (until == null || !until.isBefore(today))

    private fun inRing(r: DoubleArray, x: Double, y: Double): Boolean {
        var inside = false
        val n = r.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = r[2 * i]
            val yi = r[2 * i + 1]
            val xj = r[2 * j]
            val yj = r[2 * j + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

/** An order in effect at a place, with the source it came from. */
data class FireRestriction(val area: FireRuleArea, val source: FireRuleSource) {
    val stage: FireStage get() = area.stage
}

/**
 * What the file says about a place or a line. [restrictions] are the orders in effect there, worst first;
 * [noneFrom] are sources that cover it and list none; [failed] are sources that cover it but couldn't be checked
 * on the last run (their areas are the last good ones). Nothing at all: no source covers it.
 */
data class FireRulesHere(
    val restrictions: List<FireRestriction>,
    val noneFrom: List<FireRuleSource>,
    val failed: List<FireRuleSource>,
    /** When the file's content was built, and when our job last confirmed it (null: not known). */
    val version: Instant,
    val checked: Instant?,
) {
    val covered: Boolean get() = restrictions.isNotEmpty() || noneFrom.isNotEmpty() || failed.isNotEmpty()
    val worst: FireStage? get() = restrictions.maxOfOrNull { it.stage.rank }?.let { r -> FireStage.entries.first { it.rank == r } }
    val campfireBan: Boolean get() = restrictions.any { it.stage.bansCampfires }
    val closure: Boolean get() = restrictions.any { it.stage == FireStage.CLOSURE }

    /** The time the answer is as of: the last confirmation, else when the content was built. */
    val asOf: Instant get() = checked ?: version
}

/** The day's fire restrictions file (firerules/v1 on our map host, made by tools/mapbuild/firerules.py). */
class FireRules(val version: Instant, val sources: List<FireRuleSource>, val areas: List<FireRuleArea>) {
    private val byId = sources.associateBy { it.id }

    /** What's known at [p] on [today]. */
    fun at(p: GeoPoint, today: LocalDate, checked: Instant? = null): FireRulesHere = collect(listOf(p), today, checked)

    /** What's known along [line] on [today]. */
    fun along(line: List<GeoPoint>, today: LocalDate, checked: Instant? = null): FireRulesHere = collect(line, today, checked)

    private fun collect(points: List<GeoPoint>, today: LocalDate, checked: Instant?): FireRulesHere {
        val hit = areas.filter { a -> a.inEffect(today) && a.intersects(points) }
        val restrictions = hit.filter { it.stage != FireStage.NONE }
            .mapNotNull { a -> byId[a.source]?.let { FireRestriction(a, it) } }
            .distinctBy { listOf(it.source.id, it.area.title, it.area.unit, it.area.link, it.stage) }
            .sortedWith(compareByDescending<FireRestriction> { it.stage.rank }.thenBy { it.source.name })
        val noneFrom = hit.filter { it.stage == FireStage.NONE }.mapNotNull { byId[it.source] }.filter { it.ok }.distinct()
        val failed = hit.mapNotNull { byId[it.source] }.filter { !it.ok }.distinct()
        return FireRulesHere(restrictions, noneFrom, failed, version, checked)
    }
}
