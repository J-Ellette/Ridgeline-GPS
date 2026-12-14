/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * A burned area (Session M2): a wildfire's perimeter from MTBS (1984 on, larger fires) or, for the newest
 * fires MTBS hasn't assessed yet, NIFC. Two pieces of one fire are equal, so they're counted together.
 */
data class Burn(val name: String, val year: Int, val acres: Long, val source: String)

/** A line through [burn] for [meters], first entering it [firstAlongMeters] from the start. */
data class BurnCrossing(val burn: Burn, val meters: Double, val firstAlongMeters: Double)

/** The burns a line runs through, longest first ([lengthMeters]: the line's length). */
data class BurnsOnLine(val lengthMeters: Double, val crossings: List<BurnCrossing>) {
    val longest: BurnCrossing? get() = crossings.firstOrNull()

    /** Burns from the last [BurnsAlong.RECENT_YEARS] years, newest first. */
    fun recent(year: Int): List<BurnCrossing> = crossings.filter { BurnsAlong.recent(it.burn, year) }.sortedByDescending { it.burn.year }
}

/** How far a line runs through each burned area, from a look every [STEP_METERS]. */
object BurnsAlong {
    const val STEP_METERS = 50.0

    /** Less than this inside a burn isn't counted (a corner clipped, or a burn's ragged edge). */
    const val MIN_METERS = 100.0

    /** Burns this recent mean more deadfall, washouts and flash floods: Good Today notes them. */
    const val RECENT_YEARS = 5

    /** Less of the line than this could be looked at (no signal and no saved tiles): no answer. */
    const val MIN_KNOWN = 0.5

    fun recent(burn: Burn, year: Int): Boolean = year - burn.year in 0..RECENT_YEARS

    /** [burnsAt] gives the burns at a point, or null if that can't be known now. */
    fun of(line: List<GeoPoint>, burnsAt: (GeoPoint) -> List<Burn>?): BurnsOnLine? {
        if (line.isEmpty()) return null
        var known = 0.0
        val meters = LinkedHashMap<Burn, Double>()
        val first = HashMap<Burn, Double>()
        val total = LineSamples.forEach(line, STEP_METERS) { p, along, weight ->
            val here = burnsAt(p) ?: return@forEach
            known += weight
            for (burn in here.toSet()) {
                meters[burn] = (meters[burn] ?: 0.0) + weight
                first.putIfAbsent(burn, along)
            }
        }
        if (total > 0.0 && known / total < MIN_KNOWN) return null
        if (total == 0.0 && known == 0.0) return null
        val crossings = meters.filter { it.value >= MIN_METERS }
            .map { (burn, m) -> BurnCrossing(burn, minOf(m, total), first.getValue(burn)) }
            .sortedWith(compareByDescending<BurnCrossing> { it.meters }.thenByDescending { it.burn.year })
        return BurnsOnLine(total, crossings)
    }
}

/** Points along a line at a fixed spacing. */
internal object LineSamples {
    /**
     * Calls [look] for a point every [step] metres from the start, with its distance along and the length it
     * stands for (the stretch up to the next one). A line of no length is looked at once, with weight 0.
     * Returns the line's length.
     */
    inline fun forEach(line: List<GeoPoint>, step: Double, look: (GeoPoint, Double, Double) -> Unit): Double {
        if (line.isEmpty()) return 0.0
        val cumulative = DoubleArray(line.size)
        for (i in 1 until line.size) cumulative[i] = cumulative[i - 1] + distanceMeters(line[i - 1], line[i])
        val total = cumulative.last()
        if (total <= 0.0) {
            look(line[0], 0.0, 0.0)
            return 0.0
        }
        var i = 1
        var along = 0.0
        while (along < total) {
            while (cumulative[i] < along) i++
            val a = line[i - 1]
            val b = line[i]
            val d = cumulative[i] - cumulative[i - 1]
            val t = if (d > 0) (along - cumulative[i - 1]) / d else 0.0
            look(GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t), along, minOf(step, total - along))
            along += step
        }
        return total
    }
}
