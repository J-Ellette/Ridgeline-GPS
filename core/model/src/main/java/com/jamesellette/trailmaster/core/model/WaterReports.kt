/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant

/** What a hiker saw at a water source (Session 23F). */
enum class WaterStatus(val code: String) {
    FLOWING("flowing"),
    LOW("low"),
    DRY("dry"),
    ;

    companion object {
        fun of(code: String?): WaterStatus? = entries.firstOrNull { it.code == code }
    }
}

/**
 * A community water report (Session 23F): flowing, low or dry, at a spring or tap, as seen at [observedAt].
 * Reports from a field marker keep the marker's time, so [observedAt] can be well before [reportedAt].
 */
data class WaterReport(
    val id: String,
    /** The mapped source it's about, when it was made from one. */
    val poiId: String?,
    val point: GeoPoint,
    val status: WaterStatus,
    val note: String = "",
    val observedAt: Instant,
    val reportedAt: Instant,
    /** False until it has gone up to the server. */
    val synced: Boolean = false,
    val mine: Boolean = false,
)

/** A report the hiker is about to send. */
data class WaterDraft(
    val poi: Poi,
    val status: WaterStatus?,
    val note: String = "",
    val observedAt: Instant,
    /** The field marker it came from, if any (so it's offered only once). */
    val markerId: Long? = null,
)

enum class WaterProblem { NO_STATUS, NOTE_TOO_LONG, TOO_OLD, IN_THE_FUTURE }

/** A Water dry marker from a hike that sits by a mapped water source, ready to offer as a report. */
data class MarkerWaterOffer(val marker: FieldMarker, val poi: Poi, val distanceMeters: Double)

/** The rules for water reports (Session 23F); the server checks the same limits. */
object WaterReports {
    const val MAX_NOTE = 300

    /** Reports age out after this: water changes, and an old "flowing" can mislead. */
    val AGE_OUT: Duration = Duration.ofDays(30)

    /** A report this close to a mapped source is about that source. */
    const val SAME_SOURCE_METERS = 100.0

    /** A Water dry marker this close to a mapped source is offered as a report on it. */
    const val MARKER_NEAR_METERS = 150.0

    val SOURCES: Set<PoiCategory> = PoiGroup.WATER.categories

    fun isSource(poi: Poi): Boolean = poi.category in SOURCES

    fun problems(draft: WaterDraft, now: Instant): List<WaterProblem> = buildList {
        if (draft.status == null) add(WaterProblem.NO_STATUS)
        if (draft.note.trim().length > MAX_NOTE) add(WaterProblem.NOTE_TOO_LONG)
        if (!draft.observedAt.isAfter(now.minus(AGE_OUT))) add(WaterProblem.TOO_OLD)
        if (draft.observedAt.isAfter(now.plus(Duration.ofMinutes(5)))) add(WaterProblem.IN_THE_FUTURE)
    }

    /** Not aged out at [now]. */
    fun current(report: WaterReport, now: Instant): Boolean = report.observedAt.isAfter(now.minus(AGE_OUT))

    /** Whether [report] is about [poi]: made from it, or (from elsewhere) within [SAME_SOURCE_METERS]. */
    fun about(report: WaterReport, poi: Poi): Boolean =
        report.poiId == poi.id || (report.poiId == null && distanceMeters(report.point, poi.point) <= SAME_SOURCE_METERS)

    /** The current reports on [poi], newest seen first. */
    fun forSource(poi: Poi, reports: List<WaterReport>, now: Instant): List<WaterReport> =
        reports.filter { current(it, now) && about(it, poi) }.sortedByDescending { it.observedAt }

    /** The latest current report on each source in [pois] that has one. */
    fun latest(pois: List<Poi>, reports: List<WaterReport>, now: Instant): Map<String, WaterReport> =
        pois.filter(::isSource).mapNotNull { poi -> forSource(poi, reports, now).firstOrNull()?.let { poi.id to it } }.toMap()

    /**
     * Water dry markers from a hike that are by a mapped source, not yet offered and young enough to report:
     * the nearest source for each, at most one offer per source (the newest marker).
     */
    fun markerOffers(markers: List<FieldMarker>, sources: List<Poi>, alreadyOffered: Set<Long>, now: Instant): List<MarkerWaterOffer> {
        val water = sources.filter(::isSource)
        return markers
            .filter { it.kind == MarkerKind.WATER_DRY && it.id !in alreadyOffered && it.time.isAfter(now.minus(AGE_OUT)) }
            .mapNotNull { m ->
                water.map { it to distanceMeters(m.point, it.point) }
                    .filter { it.second <= MARKER_NEAR_METERS }
                    .minByOrNull { it.second }
                    ?.let { (poi, d) -> MarkerWaterOffer(m, poi, d) }
            }
            .groupBy { it.poi.id }.values.map { same -> same.maxBy { it.marker.time } }
            .sortedBy { it.marker.time }
    }
}
