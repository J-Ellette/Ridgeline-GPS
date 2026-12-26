/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/**
 * The Personal Trail Passport (Session E03): a private geographic history built on the phone from the hiker's
 * own recordings, imported tracks and trails marked done by hand. It extends Session 23G's coverage: what each
 * recording walked of each trail is kept on its own, so a hike counts as a visit every time, the ground counts
 * once, and deleting one hike leaves what the others walked. Nothing here is shared or ranked.
 */
enum class AccomplishmentSource {
    /** Recorded in the app. */
    RECORDED,

    /** From a GPX/KML/FIT file or a connected app. */
    IMPORTED,

    /** Marked done by hand (the Done list) with no track that covers it. */
    MANUAL,
}

/** A hike as the passport needs it. */
data class PassportHike(
    val id: Long,
    val name: String,
    val startedAt: Instant,
    val distanceMeters: Double,
    val source: AccomplishmentSource,
)

/**
 * A trail on the phone with the points its coverage is checked at (Session 23G's samples, every 25 m or so,
 * main line and branches). [regionCode] is its state; [parkName] the national park it's in, when known.
 */
data class PassportTrail(
    val id: String,
    val name: String,
    val samples: List<GeoPoint>,
    val lengthMeters: Double,
    val regionCode: String? = null,
    val landManager: LandManager = LandManager.UNKNOWN,
    val parkName: String? = null,
    /** On the Done list (Session 12A). */
    val markedDone: Boolean = false,
    /** Session 23G finished it with a hike, earlier. */
    val doneByHike: Boolean = false,
) {
    /** Ground each sample stands for. */
    val sampleMeters: Double get() = if (samples.isEmpty()) 0.0 else lengthMeters / samples.size
}

/** Which of a trail's samples one hike came near. */
class HikeCoverage(val recordingId: Long, val trailId: String, val bits: BooleanArray)

/** One time a hike walked a trail. */
data class TrailVisit(val recordingId: Long, val at: Instant, val walkedMeters: Double, val source: AccomplishmentSource)

data class TrailPassport(
    val trail: PassportTrail,
    /** Every hike that walked enough of it to count, oldest first. */
    val visits: List<TrailVisit>,
    /** Share of the trail walked, all hikes together. */
    val share: Double,
    /** Ground walked, all hikes together: each point once however often it was walked. */
    val coveredMeters: Double,
    /** Done: walked (90% or more), or marked done by hand. */
    val done: Boolean,
    /** When the hikes together first passed 90%; null if they haven't. */
    val doneAt: Instant?,
    /** How it's done: by recordings, imported tracks, or only by hand. */
    val source: AccomplishmentSource?,
    /** Part of what was walked could equally belong to a trail running alongside: the share of it that could. */
    val ambiguousShare: Double,
    /** Done by a hike before, but the trail's line has moved since (a reroute) and the hikes no longer cover 90%. */
    val rerouted: Boolean,
) {
    val firstVisit: TrailVisit? get() = visits.firstOrNull()
    val repeats: Int get() = (visits.size - 1).coerceAtLeast(0)
}

/** A summit and every hike that reached it. */
data class SummitVisits(val poi: Poi, val visits: List<TrailVisit>) {
    val first: TrailVisit? get() = visits.firstOrNull()
}

/** Progress along a long line: a National Scenic Trail or a historic journey. */
data class LinePassport(val id: String, val name: String, val progress: LineProgress)

/** Trails, ground and completion in one state (or one park). */
data class AreaPassport(
    val code: String,
    val name: String,
    val trailsVisited: Int,
    val trailsDone: Int,
    /** Trails of the area on the phone. */
    val trailsTotal: Int,
    val uniqueMeters: Double,
    val firstVisit: Instant?,
)

data class YearPassport(
    val year: Int,
    val hikes: Int,
    val recorded: Int,
    val imported: Int,
    val distanceMeters: Double,
    /** Trail ground walked for the first time this year. */
    val newTrailMeters: Double,
    val trailsFirstVisited: Int,
    val repeatVisits: Int,
    val trailsDone: Int,
    val summitsFirst: Int,
    val summitRepeats: Int,
    val states: List<String>,
    val parks: List<String>,
)

/** The whole passport. */
data class PassportReport(
    val trails: List<TrailPassport>,
    /** Trail ground walked at least once, counted once where trails share it. */
    val uniqueMeters: Double,
    /** Of [uniqueMeters], ground that could belong to either of two trails running side by side. */
    val uncertainMeters: Double,
    val states: List<AreaPassport>,
    val parks: List<AreaPassport>,
    val summits: List<SummitVisits>,
    val scenicTrails: List<LinePassport>,
    val journeys: List<LinePassport>,
    val years: List<YearPassport>,
    val hikes: Int,
    val recordedHikes: Int,
    val importedHikes: Int,
) {
    val visitedTrails: List<TrailPassport> get() = trails.filter { it.visits.isNotEmpty() || it.done }
}

object Passport {
    /** A hike visits a trail when it walks this much of it, or all of a shorter trail (most of it: 75%). */
    const val VISIT_METERS = 200.0
    const val VISIT_SHARE = 0.75

    /** Two trails' points this close are the same ground (a shared stretch, a copy): counted once. */
    const val SAME_GROUND_METERS = 12.0

    /** A walked point this close to another trail's walked point, but not the same ground, is ambiguous. */
    const val SIDE_BY_SIDE_METERS = Coverage.WITHIN_METERS

    /** A summit counts with a track this near it (as the hike timeline's summit, Session 23G). */
    const val SUMMIT_METERS = HikeTimeline.SUMMIT_METERS

    /** National Scenic Trails, by the words their names carry (11 designated by Congress). */
    val SCENIC_TRAILS = listOf(
        "Appalachian", "Pacific Crest", "Continental Divide", "Ice Age", "North Country", "Florida",
        "Natchez Trace", "Potomac Heritage", "Arizona", "Pacific Northwest", "New England",
    )

    /** A trail with its samples (Session 23G's, main line and branches) and length. */
    fun trail(
        trail: Trail,
        regionCode: String? = null,
        parkName: String? = null,
        markedDone: Boolean = false,
        doneByHike: Boolean = false,
    ): PassportTrail {
        val lines = Coverage.trailLines(trail)
        return PassportTrail(
            id = trail.id,
            name = trail.name,
            samples = Coverage.samples(lines),
            lengthMeters = lines.sumOf { l -> l.zipWithNext { a, b -> distanceMeters(a, b) }.sum() },
            regionCode = regionCode,
            landManager = trail.landManager,
            parkName = parkName,
            markedDone = markedDone,
            doneByHike = doneByHike,
        )
    }

    /** What one hike (its segments, never joined across a gap) walked of each of [trails]; only those it touched. */
    fun coverage(recordingId: Long, segments: List<List<GeoPoint>>, trails: List<PassportTrail>): List<HikeCoverage> {
        if (segments.sumOf { it.size } < 2) return emptyList()
        val index = CoverageIndex().apply { addSegments(segments) }
        return trails.mapNotNull { t ->
            if (t.samples.isEmpty()) return@mapNotNull null
            val bits = Coverage.covered(t.samples, index)
            if (bits.none { it }) null else HikeCoverage(recordingId, t.id, bits)
        }
    }

    /** The peaks a hike came within [SUMMIT_METERS] of. */
    fun summitsReached(segments: List<List<GeoPoint>>, peaks: List<Poi>): List<Poi> {
        if (peaks.isEmpty() || segments.isEmpty()) return emptyList()
        val index = CoverageIndex(SUMMIT_METERS).apply { addSegments(segments) }
        return peaks.filter { it.category == PoiCategory.PEAK && index.near(it.point) }
    }

    fun isScenicTrail(name: String): Boolean = SCENIC_TRAILS.any { name.contains(it, ignoreCase = true) } &&
        !name.contains("JMT", ignoreCase = true) && !name.contains("John Muir", ignoreCase = true)

    /**
     * The passport from [trails] (with their samples), [hikes], what each hike walked ([coverage]), and summits
     * reached ([summits]: each peak with the hikes that came within [SUMMIT_METERS]). [scenic] and [journeys] are
     * progress already worked out along the long lines. [zone] decides which year a hike falls in.
     */
    fun build(
        trails: List<PassportTrail>,
        hikes: List<PassportHike>,
        coverage: List<HikeCoverage>,
        summits: List<Pair<Poi, List<Long>>> = emptyList(),
        scenic: List<LinePassport> = emptyList(),
        journeys: List<LinePassport> = emptyList(),
        regionNames: Map<String, String> = emptyMap(),
        regionTotals: Map<String, Int> = emptyMap(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): PassportReport {
        val hikeById = hikes.associateBy { it.id }
        val byTrail = coverage.filter { it.recordingId in hikeById }.groupBy { it.trailId }
        val ground = Ground(trails, byTrail, hikeById)
        val out = trails.map { t ->
            val rows = byTrail[t.id].orEmpty().filter { it.bits.size == t.samples.size }
            val union = BooleanArray(t.samples.size)
            rows.forEach { r -> for (i in union.indices) if (r.bits[i]) union[i] = true }
            val share = Coverage.share(union)
            val visits = rows.mapNotNull { r ->
                val h = hikeById[r.recordingId] ?: return@mapNotNull null
                val walked = r.bits.count { it } * t.sampleMeters
                if (walked >= VISIT_METERS || (t.lengthMeters > 0 && walked / t.lengthMeters >= VISIT_SHARE)) TrailVisit(h.id, h.startedAt, walked, h.source) else null
            }.sortedBy { it.at }
            val doneAt = doneAt(t, rows, hikeById)
            val walkedDone = doneAt != null
            val source = when {
                walkedDone -> doneSource(t, rows, hikeById)
                t.markedDone -> AccomplishmentSource.MANUAL
                else -> null
            }
            TrailPassport(
                trail = t,
                visits = visits,
                share = share,
                coveredMeters = union.count { it } * t.sampleMeters,
                done = walkedDone || t.markedDone,
                doneAt = doneAt,
                source = source,
                ambiguousShare = ground.ambiguousShare(t.id),
                rerouted = t.doneByHike && !walkedDone,
            )
        }
        val hikeSummits = summits.map { (poi, ids) ->
            SummitVisits(poi, ids.mapNotNull { hikeById[it] }.distinctBy { it.id }.sortedBy { it.startedAt }.map { TrailVisit(it.id, it.startedAt, 0.0, it.source) })
        }.filter { it.visits.isNotEmpty() }.sortedBy { it.first!!.at }
        val visited = out.filter { it.visits.isNotEmpty() || it.done }
        fun areas(key: (TrailPassport) -> String?, name: (String) -> String, totals: Map<String, Int>) = visited.groupBy(key).mapNotNull { (k, list) ->
            k ?: return@mapNotNull null
            AreaPassport(
                code = k,
                name = name(k),
                trailsVisited = list.count { it.visits.isNotEmpty() },
                trailsDone = list.count { it.done },
                trailsTotal = totals[k] ?: out.count { key(it) == k },
                uniqueMeters = list.sumOf { ground.uniqueMeters(it.trail.id) },
                firstVisit = list.mapNotNull { it.firstVisit?.at }.minOrNull(),
            )
        }.sortedBy { it.name }
        return PassportReport(
            trails = out,
            uniqueMeters = ground.unique,
            uncertainMeters = ground.uncertain,
            states = areas({ it.trail.regionCode }, { regionNames[it] ?: it }, regionTotals),
            parks = areas({ t -> t.trail.parkName?.takeIf { t.trail.landManager == LandManager.NATIONAL_PARK } }, { it }, emptyMap()),
            summits = hikeSummits,
            scenicTrails = scenic.filter { it.progress.walkedMeters > 0 },
            journeys = journeys.filter { it.progress.walkedMeters > 0 },
            years = years(hikes, out, hikeSummits, ground, regionNames, zone),
            hikes = hikes.size,
            recordedHikes = hikes.count { it.source == AccomplishmentSource.RECORDED },
            importedHikes = hikes.count { it.source == AccomplishmentSource.IMPORTED },
        )
    }

    /** When the hikes, in date order, first together walked 90% of [t]. */
    private fun doneAt(t: PassportTrail, rows: List<HikeCoverage>, hikes: Map<Long, PassportHike>): Instant? {
        if (t.samples.isEmpty()) return null
        val union = BooleanArray(t.samples.size)
        for (r in rows.sortedBy { hikes[it.recordingId]?.startedAt }) {
            for (i in union.indices) if (r.bits[i]) union[i] = true
            if (Coverage.share(union) >= Coverage.DONE_SHARE) return hikes[r.recordingId]?.startedAt
        }
        return null
    }

    /** Done by recordings when they alone reach 90%; else imported tracks played a part. */
    private fun doneSource(t: PassportTrail, rows: List<HikeCoverage>, hikes: Map<Long, PassportHike>): AccomplishmentSource {
        val recorded = rows.filter { hikes[it.recordingId]?.source == AccomplishmentSource.RECORDED }
        val union = BooleanArray(t.samples.size)
        recorded.forEach { r -> for (i in union.indices) if (r.bits[i]) union[i] = true }
        return if (Coverage.share(union) >= Coverage.DONE_SHARE) AccomplishmentSource.RECORDED else AccomplishmentSource.IMPORTED
    }

    private fun years(
        hikes: List<PassportHike>,
        trails: List<TrailPassport>,
        summits: List<SummitVisits>,
        ground: Ground,
        regionNames: Map<String, String>,
        zone: ZoneId,
    ): List<YearPassport> {
        fun year(t: Instant) = t.atZone(zone).year
        val years = (hikes.map { year(it.startedAt) } + ground.newByYear(zone).keys).toSortedSet()
        val newByYear = ground.newByYear(zone)
        return years.map { y ->
            val inYear = hikes.filter { year(it.startedAt) == y }
            val visits = trails.flatMap { t -> t.visits.filter { year(it.at) == y }.map { t to it } }
            val firsts = trails.filter { t -> t.firstVisit?.let { year(it.at) == y } == true }
            YearPassport(
                year = y,
                hikes = inYear.size,
                recorded = inYear.count { it.source == AccomplishmentSource.RECORDED },
                imported = inYear.count { it.source == AccomplishmentSource.IMPORTED },
                distanceMeters = inYear.sumOf { it.distanceMeters },
                newTrailMeters = newByYear[y] ?: 0.0,
                trailsFirstVisited = firsts.size,
                repeatVisits = visits.size - firsts.size,
                trailsDone = trails.count { t -> t.doneAt?.let { year(it) == y } == true },
                summitsFirst = summits.count { s -> s.first?.let { year(it.at) == y } == true },
                summitRepeats = summits.sumOf { s -> s.visits.drop(1).count { year(it.at) == y } },
                states = visits.mapNotNull { it.first.trail.regionCode }.distinct().map { regionNames[it] ?: it }.sorted(),
                parks = visits.mapNotNull { (t, _) -> t.trail.parkName?.takeIf { t.trail.landManager == LandManager.NATIONAL_PARK } }.distinct().sorted(),
            )
        }.sortedByDescending { it.year }
    }

    /**
     * The walked ground across all trails. Every walked sample is filed in a grid; one within [SAME_GROUND_METERS]
     * of a sample already counted is the same ground (two trails sharing a stretch, a merged copy, an alias)
     * and isn't counted again. One within [SIDE_BY_SIDE_METERS] of another trail's walked sample, but not the
     * same ground, is ambiguous: the track could have been on either, so it's counted once and also as
     * [uncertain], and both trails show the doubt. Each sample keeps the date it was first walked, for the year it was new ground.
     */
    private class Ground(trails: List<PassportTrail>, byTrail: Map<String, List<HikeCoverage>>, hikes: Map<Long, PassportHike>) {
        private class Spot(val trailId: String, val point: GeoPoint, val meters: Double, var first: Instant, var ambiguous: Boolean = false, val counted: Boolean)

        /** Wide enough for the widest "side by side" (long trails are sampled more sparsely). */
        private val cell = maxOf(SIDE_BY_SIDE_METERS, (trails.maxOfOrNull { it.sampleMeters } ?: 0.0) / 2 + 18.0) / 111_000.0
        private val grid = HashMap<Long, MutableList<Spot>>()
        private val walkedPerTrail = HashMap<String, Int>()
        private val ambiguousPerTrail = HashMap<String, Int>()
        private val uniquePerTrail = HashMap<String, Double>()
        var unique = 0.0
            private set
        var uncertain = 0.0
            private set
        private val spots = ArrayList<Spot>()

        init {
            for (t in trails.sortedBy { it.id }) {
                val rows = byTrail[t.id].orEmpty().filter { it.bits.size == t.samples.size }
                if (rows.isEmpty()) continue
                for (i in t.samples.indices) {
                    val first = rows.filter { it.bits[i] }.mapNotNull { hikes[it.recordingId]?.startedAt }.minOrNull() ?: continue
                    walkedPerTrail.merge(t.id, 1, Int::plus)
                    add(t, t.samples[i], first)
                }
            }
            for (s in spots) if (s.counted) {
                unique += s.meters
                if (s.ambiguous) uncertain += s.meters
                uniquePerTrail.merge(s.trailId, s.meters, Double::plus)
            }
        }

        private fun add(t: PassportTrail, p: GeoPoint, first: Instant) {
            // Samples are spaced along each line, so the same ground on two trails can be up to half a spacing
            // apart: "same" allows for that, and "side by side" starts beyond it.
            val same = maxOf(SAME_GROUND_METERS, t.sampleMeters / 2 + 3.0)
            val beside = maxOf(SIDE_BY_SIDE_METERS, same + 15.0)
            val near = nearby(p)
            val match = near.firstOrNull { distanceMeters(it.point, p) <= same }
            if (match != null) {
                if (first.isBefore(match.first)) match.first = first
                return
            }
            val alongside = near.filter { it.trailId != t.id && distanceMeters(it.point, p) <= beside }
            if (alongside.isNotEmpty()) {
                // Two lines side by side, one stretch of walking: counted once, as the first trail's, and both
                // trails are marked as possibly the other.
                ambiguousPerTrail.merge(t.id, 1, Int::plus)
                for (b in alongside) if (!b.ambiguous) {
                    b.ambiguous = true
                    ambiguousPerTrail.merge(b.trailId, 1, Int::plus)
                }
                spots += Spot(t.id, p, t.sampleMeters, first, ambiguous = true, counted = false)
                file(spots.last())
                return
            }
            spots += Spot(t.id, p, t.sampleMeters, first, counted = true)
            file(spots.last())
        }

        private fun key(x: Long, y: Long) = (x shl 32) xor (y and 0xFFFFFFFFL)
        private fun lonCell(lat: Double) = cell / cos(Math.toRadians(((floor(abs(lat) / 5.0) + 1) * 5.0).coerceAtMost(85.0)))

        private fun file(s: Spot) {
            val k = key(floor(s.point.longitude / lonCell(s.point.latitude)).toLong(), floor(s.point.latitude / cell).toLong())
            grid.getOrPut(k) { ArrayList(2) } += s
        }

        private fun nearby(p: GeoPoint): List<Spot> {
            val iy = floor(p.latitude / cell).toLong()
            val out = ArrayList<Spot>()
            for (w in setOf(lonCell(p.latitude - cell), lonCell(p.latitude), lonCell(p.latitude + cell))) {
                val ix = floor(p.longitude / w).toLong()
                for (dy in -1L..1L) for (dx in -1L..1L) grid[key(ix + dx, iy + dy)]?.let { list -> list.forEach { if (it !in out) out += it } }
            }
            return out
        }

        fun ambiguousShare(trailId: String): Double {
            val walked = walkedPerTrail[trailId] ?: return 0.0
            return ((ambiguousPerTrail[trailId] ?: 0).toDouble() / walked).coerceIn(0.0, 1.0)
        }

        fun uniqueMeters(trailId: String): Double = uniquePerTrail[trailId] ?: 0.0

        fun newByYear(zone: ZoneId): Map<Int, Double> = spots.filter { it.counted }.groupBy { it.first.atZone(zone).year }
            .mapValues { (_, list) -> list.sumOf { it.meters } }
    }

    /** The annual summary as plain text, for sharing or saving: no ranking, nothing about anyone else. */
    fun summaryText(year: YearPassport, units: UnitFormatter, labels: SummaryLabels): String = buildString {
        appendLine(labels.title.format(year.year))
        appendLine(labels.hikes.format(year.hikes, year.recorded, year.imported))
        appendLine(labels.distance.format(units.distance(year.distanceMeters).toString()))
        appendLine(labels.newGround.format(units.distance(year.newTrailMeters).toString()))
        appendLine(labels.trails.format(year.trailsFirstVisited, year.repeatVisits, year.trailsDone))
        appendLine(labels.summits.format(year.summitsFirst, year.summitRepeats))
        if (year.states.isNotEmpty()) appendLine(labels.states.format(year.states.joinToString(", ")))
        if (year.parks.isNotEmpty()) appendLine(labels.parks.format(year.parks.joinToString(", ")))
        append(labels.footer)
    }

    /** The summary's wording, from the app's strings (each a format with the values in order). */
    data class SummaryLabels(
        val title: String,
        val hikes: String,
        val distance: String,
        val newGround: String,
        val trails: String,
        val summits: String,
        val states: String,
        val parks: String,
        val footer: String,
    )
}
