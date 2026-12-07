/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * The emergency number to dial (Session 23B), by the country the phone's network or SIM is in. 112 works on
 * GSM phones across most of the world and is redirected in many countries, so it's the fallback.
 */
object EmergencyNumbers {
    const val FALLBACK = "112"

    /** Ambulance or the general emergency line, where it isn't 112. Kept to numbers that are well established. */
    private val BY_COUNTRY: Map<String, String> = buildMap {
        // North America and the NANP territories, and others on 911.
        listOf("us", "ca", "mx", "pr", "gu", "vi", "as", "mp", "pa", "ph", "uy", "py", "do", "sv", "cr").forEach { put(it, "911") }
        listOf("gb", "hk", "my", "bd").forEach { put(it, "999") }
        put("sg", "995")
        put("au", "000")
        put("nz", "111")
        listOf("jp", "kr", "tw").forEach { put(it, "119") }
        put("cn", "120")
        put("br", "192")
        put("co", "123")
        put("ch", "144")
        put("il", "101")
    }

    /** The number for a two-letter country code ("US", "nz"); [FALLBACK] when unknown or blank. */
    fun forCountry(countryIso: String?): String = BY_COUNTRY[countryIso?.trim()?.lowercase()] ?: FALLBACK
}

/** The kinds of help the First aid screen lists, nearest first within each. */
enum class HelpKind(val categories: Set<PoiCategory>) {
    HOSPITAL(setOf(PoiCategory.HOSPITAL)),
    URGENT_CARE(setOf(PoiCategory.URGENT_CARE)),
    RANGER(setOf(PoiCategory.RANGER_STATION)),
    RESCUE(setOf(PoiCategory.RESCUE_BASE)),
}

/** A place that can help, how far it is in a straight line, and its phone number if OSM has one. */
data class NearbyHelp(val poi: Poi, val kind: HelpKind, val distanceMeters: Double, val phone: String?)

object FirstAidHelp {
    /** How many of each kind the screen lists. */
    const val PER_KIND = 3

    /** A phone number from a POI's tags (phone, contact:phone, emergency:phone), first of several. */
    fun phone(poi: Poi): String? = listOf("emergency:phone", "phone", "contact:phone")
        .firstNotNullOfOrNull { poi.details[it]?.takeIf(String::isNotBlank) }
        ?.split(';')?.first()?.trim()

    /** The nearest [PER_KIND] of each kind to [from], in [HelpKind] order. */
    fun nearest(from: GeoPoint, pois: List<Poi>): List<NearbyHelp> = HelpKind.entries.flatMap { kind ->
        pois.filter { it.category in kind.categories }
            .map { NearbyHelp(it, kind, distanceMeters(from, it.point), phone(it)) }
            .sortedBy { it.distanceMeters }
            .take(PER_KIND)
    }
}
