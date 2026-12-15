/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * Historical Hikes and Treks (Session 23C): real journeys from public-domain books, on the map where they
 * happened. The categories are those of `Historic_trails.md`, in its order; the app lists them so.
 */
enum class HistoricCategory {
    JOHN_MUIR, APPALACHIAN, ROCKIES, CALIFORNIA, PACIFIC_NORTHWEST, SOUTHWEST, ALASKA, OVERLAND, EXPLORATION,
    PLAINS, SOUTH, HAWAII, CAMPING, ROUTES, PERIODICALS,
}

/** How sure the line is (the tiers of `Historic_trails.md`); drawn solid, dashed or dotted. */
enum class Confidence(val code: String) {
    /** On an established trail that follows the old route. */
    VERIFIED("verified"),

    /** Fixed by period maps, rivers, passes or landmarks. */
    HIGH("high"),

    /** Worked out from the text and the lie of the land. */
    RECONSTRUCTED("reconstructed"),

    /** Only the general corridor is known. */
    APPROXIMATE("approximate"),
    ;

    companion object {
        fun of(code: String): Confidence = entries.firstOrNull { it.code == code } ?: APPROXIMATE
    }
}

/** A dated passage at the place it describes. [point] is null for a stop nobody can place (listed, not drawn). */
data class StoryStop(
    val id: String,
    val name: String,
    val date: String,
    val point: GeoPoint?,
    /** How the stop was placed on the map. */
    val placed: String,
    val chapter: String,
    val passage: String,
)

/** One stretch of the historic line, from one stop to the next, with how sure it is and why. */
data class HistoricSegment(
    val fromStop: String,
    val toStop: String,
    val confidence: Confidence,
    val why: String,
    val line: List<GeoPoint>,
) {
    val lengthMeters: Double get() = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
}

/** A part of a long journey that can be walked on its own, from one stop to another. */
data class HistoricSection(val name: String, val fromStop: String, val toStop: String)

/** A point of the "walk it today" route; [stopId] when it's one of the story's stops. */
data class WalkPoint(val name: String, val point: GeoPoint, val stopId: String? = null)

/**
 * How to walk a journey today: a route on today's public trails and roads through [points], routed on the
 * phone. Every journey has one; a journey nobody can walk today isn't mapped (owner, Dec 7).
 */
data class WalkToday(val name: String, val note: String, val differs: String, val points: List<WalkPoint>)

/**
 * How a place looked then, drawn beside the journey (Session H07): for example where a glacier's ice front
 * stood the year of the trip, against today's shoreline on the map. [lines] may be several pieces (one per
 * glacier); [note] says where the line comes from.
 */
data class ThenLine(val name: String, val note: String, val lines: List<List<GeoPoint>>) {
    companion object {
        /** The map draws then lines in their own look, beside the confidence tiers' codes. */
        const val TIER = "then"
    }
}

/**
 * "How they did it" (Session H13): a short passage from a period camping manual about how a journey like
 * this one was done, such as Nessmuk on a light canoe. History, not advice: the page says so.
 */
data class HowTheyDidIt(
    /** What the passage is about, in a few words ("A light canoe"). */
    val about: String,
    val author: String,
    val book: String,
    val published: Int,
    val url: String,
    val chapter: String,
    val passage: String,
)

data class HistoricJourney(
    val id: String,
    val title: String,
    val author: String,
    val book: String,
    val published: Int,
    val edition: String,
    val publicDomain: String,
    val url: String,
    val travelled: String,
    val year: Int,
    /** How it was travelled, in words ("foot and boat"). */
    val method: String,
    val categories: List<HistoricCategory>,
    val summary: String,
    /** Whose land it was, and anything the reader should know about the source; may be blank. */
    val context: String,
    val lengthMeters: Double,
    val stops: List<StoryStop>,
    val segments: List<HistoricSegment>,
    val sections: List<HistoricSection>,
    val walkToday: WalkToday,
    /** Part of the Pro collection (Version 2, Sessions H01-H15): a Free account sees its summary only. */
    val pro: Boolean = false,
    /** How places on the way looked then (Session H07); most journeys have none. */
    val thenLines: List<ThenLine> = emptyList(),
    /** Passages from the camping manuals (Session H13); most journeys have none. */
    val how: List<HowTheyDidIt> = emptyList(),
) {
    /** The whole historic line. */
    val line: List<GeoPoint> get() = segments.flatMapIndexed { i, s -> if (i == 0) s.line else s.line.drop(1) }

    val bounds: BoundingBox? get() = BoundingBox.of(line + stops.mapNotNull { it.point })

    fun stop(id: String): StoryStop? = stops.firstOrNull { it.id == id }
}

object HistoricJourneys {
    /**
     * The categories that have journeys, in `Historic_trails.md`'s order, each with its journeys oldest
     * first. A journey is under every category it belongs to; a category with none isn't listed.
     */
    fun byCategory(journeys: List<HistoricJourney>): List<Pair<HistoricCategory, List<HistoricJourney>>> =
        HistoricCategory.entries.mapNotNull { c ->
            journeys.filter { c in it.categories }.sortedBy { it.year }.takeIf { it.isNotEmpty() }?.let { c to it }
        }

    /** The segments of [section], in order; empty if its stops aren't on the line in that order. */
    fun segments(journey: HistoricJourney, section: HistoricSection): List<HistoricSegment> {
        val start = journey.segments.indexOfFirst { it.fromStop == section.fromStop }
        val end = journey.segments.indexOfFirst { it.toStop == section.toStop }
        return if (start < 0 || end < start) emptyList() else journey.segments.subList(start, end + 1)
    }

    /** How far along the line each placed stop is, in metres from the start. */
    fun stopDistances(journey: HistoricJourney): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        var run = 0.0
        journey.segments.firstOrNull()?.let { out[it.fromStop] = 0.0 }
        for (s in journey.segments) {
            run += s.lengthMeters
            out[s.toStop] = run
        }
        return out
    }

    /** Journeys whose title, author, book or a stop's name contains [text] (case ignored). */
    fun search(journeys: List<HistoricJourney>, text: String): List<HistoricJourney> {
        val q = text.trim()
        if (q.isEmpty()) return emptyList()
        return journeys.filter { j ->
            listOf(j.title, j.author, j.book).any { it.contains(q, ignoreCase = true) } || j.stops.any { it.name.contains(q, ignoreCase = true) }
        }
    }
}
