/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Month

/** How the app groups species (from GBIF's classification). Unknown values read as [OTHER_ANIMAL]. */
enum class SpeciesGroup { BIRD, MAMMAL, REPTILE, AMPHIBIAN, FISH, INSECT, ARACHNID, MOLLUSC, OTHER_ANIMAL, PLANT, FUNGUS }

/**
 * A species, identified by its scientific name (GBIF's taxon keys are changing, so they aren't stored).
 */
data class Species(
    val scientificName: String,
    /** English name, if GBIF has one. */
    val commonName: String?,
    val group: SpeciesGroup,
) {
    val displayName: String get() = commonName ?: scientificName
    val inaturalistUrl: String get() = "https://www.inaturalist.org/taxa/search?q=" + java.net.URLEncoder.encode(scientificName, "UTF-8")
}

/**
 * A species reported near a trail: iNaturalist research-grade observations (CC0 or CC BY, via GBIF)
 * within 100 m of it. "Reported nearby", never a promise either way.
 */
data class TrailSpecies(
    val species: Species,
    val observations: Int,
    /** Bit 0 is January. */
    val monthBits: Int,
) {
    fun seenIn(month: Month): Boolean = monthBits and (1 shl (month.value - 1)) != 0
    val months: List<Month> get() = Month.entries.filter(::seenIn)
}
