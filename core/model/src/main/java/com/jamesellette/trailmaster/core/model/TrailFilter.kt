/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/** Loop, or a line you hike one way (a shuttle) or out and back. */
enum class TrailForm { LOOP, LINE }

/**
 * What the Explore filters ask for. Empty sets and nulls mean "any". Car-free requires a known stop. Otherwise, unknown data never hides a
 * trail: a trail whose dog rule isn't known still shows under "Allows dogs".
 */
data class TrailFilter(
    val maxLengthMeters: Double? = null,
    val maxMinutes: Int? = null,
    val maxAscentMeters: Double? = null,
    val forms: Set<TrailForm> = emptySet(),
    val difficulties: Set<Difficulty> = emptySet(),
    val landManagers: Set<LandManager> = emptySet(),
    /** Hide trails where dogs are known not to be allowed. */
    val dogsAllowed: Boolean = false,
    /** Hide trails known to need a permit. */
    val noPermit: Boolean = false,
    val carFree: Boolean = false,
) {
    /** How many filters are set (for the badge on the filter button). */
    val count: Int
        get() = listOf(
            maxLengthMeters != null,
            maxMinutes != null,
            maxAscentMeters != null,
            forms.isNotEmpty(),
            difficulties.isNotEmpty(),
            landManagers.isNotEmpty(),
            dogsAllowed,
            noPermit,
            carFree,
        ).count { it }

    val isEmpty: Boolean get() = count == 0

    fun matches(trail: Trail): Boolean {
        if (maxLengthMeters != null && trail.lengthMeters > maxLengthMeters) return false
        if (maxAscentMeters != null && trail.ascentMeters > maxAscentMeters) return false
        if (maxMinutes != null && HikeTime.minutes(trail.lengthMeters, trail.ascentMeters) > maxMinutes) return false
        if (forms.isNotEmpty() && trail.form !in forms) return false
        if (difficulties.isNotEmpty() && trail.difficulty !in difficulties) return false
        if (landManagers.isNotEmpty() && trail.landManager !in landManagers) return false
        if (dogsAllowed && trail.dogsAllowed == false) return false
        if (carFree && trail.transitRoutes == null) return false
        if (noPermit && trail.permitRequired == true) return false
        return true
    }

    companion object {
        /** The land managers the filter offers, in the order shown. */
        val OFFERED_LAND_MANAGERS = listOf(
            LandManager.NATIONAL_PARK,
            LandManager.NATIONAL_FOREST,
            LandManager.BLM,
            LandManager.STATE_PARK,
            LandManager.FISH_AND_WILDLIFE,
            LandManager.LOCAL_PARK,
        )
    }
}

val Trail.form: TrailForm get() = if (shape == TrailShape.LOOP) TrailForm.LOOP else TrailForm.LINE

/**
 * Moving time for a hike, by Naismith's rule as most guidebooks use it: 3 mph (4.8 km/h) on the
 * flat plus an hour for every 2,000 ft (610 m) of climb. Breaks aren't included.
 */
object HikeTime {
    const val METERS_PER_MINUTE = 4828.0 / 60
    const val CLIMB_METERS_PER_MINUTE = 609.6 / 60

    fun minutes(lengthMeters: Double, ascentMeters: Double): Int =
        Math.round(lengthMeters / METERS_PER_MINUTE + ascentMeters / CLIMB_METERS_PER_MINUTE).toInt()
}
