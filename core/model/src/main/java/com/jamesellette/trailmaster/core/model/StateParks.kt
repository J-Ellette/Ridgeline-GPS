/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.LocalDate

/**
 * A state's park agency (Session SP1): its own site, where to book a campsite and its fees or passes page. Null
 * [booking] or [fees] means the state's site has none we could find. No prices: they change every season.
 */
data class StateParkAgency(
    /** Two-letter state code, as the trail files use ("OK"). */
    val code: String,
    val name: String,
    val site: String,
    val booking: String?,
    val fees: String?,
    /** When the links were last confirmed on the state's own site; null if not yet. */
    val checked: LocalDate?,
)

/** The 50 state park agencies, shipped in the app so the name shows with no signal (`state_parks.tsv`). */
object StateParks {
    val all: Map<String, StateParkAgency> by lazy {
        val text = StateParks::class.java.getResourceAsStream("/state_parks.tsv")?.bufferedReader()?.use { it.readText() }
        if (text == null) emptyMap() else parse(text)
    }

    /** Reads the list: tab-separated, a header row, `#` comments. A malformed row is left out. */
    fun parse(text: String): Map<String, StateParkAgency> {
        val lines = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
        if (lines.isEmpty()) return emptyMap()
        val head = lines.first().split('\t')
        return lines.drop(1).mapNotNull { line ->
            val cells = head.zip(line.split('\t')).toMap()
            val code = cells["code"]?.trim()?.uppercase().orEmpty()
            val name = cells["agency"]?.trim().orEmpty()
            val site = cells["site"]?.trim().orEmpty()
            if (code.length != 2 || name.isEmpty() || !site.startsWith("https://")) return@mapNotNull null
            StateParkAgency(
                code = code,
                name = name,
                site = site,
                booking = cells["booking"]?.trim()?.takeIf { it.startsWith("https://") },
                fees = cells["fees"]?.trim()?.takeIf { it.startsWith("https://") },
                checked = cells["checked"]?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            )
        }.associateBy { it.code }
    }

    /**
     * The state a trail's start is in, from the trail files it came from: [states] are those files' codes with the
     * area each covers. A trail across a state line is in both files; it goes by the one whose area holds its start,
     * the smallest if several do (their areas are rectangles, so neighbours overlap). Null if none does.
     */
    fun stateOf(start: GeoPoint, states: List<Pair<String, BoundingBox>>): String? = when {
        states.size == 1 -> states.single().first
        else -> states.filter { start in it.second }
            .minByOrNull { (_, b) -> (b.north - b.south) * (b.east - b.west) }?.first
    }

    /** The agency to show on a trail page: only on state park land, never city, county or regional parks. */
    fun forTrail(trail: Trail, state: String?, agencies: Map<String, StateParkAgency> = all): StateParkAgency? =
        if (trail.landManager != LandManager.STATE_PARK || state == null) null else agencies[state.uppercase()]
}
