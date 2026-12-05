/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Month

/** The species that matter for safety (Session 21A), grouped as a hiker thinks of them. */
enum class WatchKind(
    /** Scientific names: a whole genus ("Crotalus") or one species ("Ursus arctos"). */
    vararg val names: String,
) {
    RATTLESNAKES("Crotalus", "Sistrurus"),
    COPPERHEADS_AND_COTTONMOUTHS("Agkistrodon"),
    CORAL_SNAKES("Micrurus", "Micruroides"),
    BLACK_BEARS("Ursus americanus"),
    GRIZZLY_BEARS("Ursus arctos"),
    MOUNTAIN_LIONS("Puma concolor"),
    MOOSE("Alces alces"),
    BISON("Bison bison"),
    POISON_IVY("Toxicodendron radicans", "Toxicodendron rydbergii"),
    POISON_OAK("Toxicodendron diversilobum", "Toxicodendron pubescens"),
    POISON_SUMAC("Toxicodendron vernix"),
    BARK_SCORPIONS("Centruroides"),
    WIDOW_SPIDERS("Latrodectus"),
    TICKS("Ixodes", "Dermacentor", "Amblyomma");

    fun matches(scientificName: String): Boolean =
        names.any { scientificName == it || scientificName.startsWith("$it ") }
}

/**
 * "Watch for: rattlesnakes reported nearby": a [kind] of safety-relevant species reported near the trail
 * ([observations] iNaturalist records within 100 m) in the season at hand. Reported nearby, never a
 * promise that they're there or that nothing else is.
 */
data class WatchFor(val kind: WatchKind, val observations: Int, val months: List<Month>) {
    companion object {
        /**
         * The kinds reported near the trail in [month] or the months either side, most-reported first. Species
         * with no month recorded count all year, since their absence isn't evidence of anything.
         */
        fun of(species: List<TrailSpecies>, month: Month): List<WatchFor> {
            val season = setOf(month.minus(1), month, month.plus(1))
            return WatchKind.entries.mapNotNull { kind ->
                val found = species.filter { s ->
                    kind.matches(s.species.scientificName) && (s.monthBits == 0 || season.any(s::seenIn))
                }
                if (found.isEmpty()) return@mapNotNull null
                WatchFor(kind, found.sumOf { it.observations }, found.flatMap { it.months }.distinct().sorted())
            }.sortedByDescending { it.observations }
        }
    }
}
