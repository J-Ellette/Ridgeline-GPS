/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

// --- Photo journal (Session 23G) ---------------------------------------------------------------------

/** How a photo got its place on the track. */
enum class PhotoPlacement {
    /** Taken from the Record tab: where the hiker was at that moment. */
    CAMERA,

    /** The photo's own location (EXIF GPS). */
    PHOTO_GPS,

    /** No location in the photo: placed where the track was at the time it was taken. */
    TRACK_TIME,

    /** Taken outside the hike's time, without a location: kept, but not on the map. */
    NOT_PLACED,
}

/**
 * A photo from a hike, kept in the app's private storage ([file], relative to the app's files folder).
 * Nothing is uploaded unless the hiker shares it or turns on photo backup (Pro); a shared copy has its
 * location removed unless the hiker keeps it.
 */
data class HikePhoto(
    val id: Long = 0,
    val recordingId: Long,
    val file: String,
    val point: GeoPoint?,
    val takenAt: Instant,
    val placedBy: PhotoPlacement,
    /** Kept with the account by photo backup (Session W3, Pro). */
    val backedUp: Boolean = false,
)

object PhotoPlacing {
    /** A photo taken this long before the start or after the end still belongs to the hike. */
    val SLACK: Duration = Duration.ofMinutes(15)

    /** Does [time] fall in the hike that [track] recorded (with [SLACK] either side)? */
    fun inHike(track: List<TrackPoint>, time: Instant): Boolean {
        val first = track.minOfOrNull { it.timestamp } ?: return false
        val last = track.maxOf { it.timestamp }
        return !time.isBefore(first.minus(SLACK)) && !time.isAfter(last.plus(SLACK))
    }

    /** Where the track was at [time]: between the two points either side of it, or its end within [SLACK]. */
    fun atTime(track: List<TrackPoint>, time: Instant): GeoPoint? {
        if (track.isEmpty() || !inHike(track, time)) return null
        val sorted = track.sortedBy { it.timestamp }
        if (!time.isAfter(sorted.first().timestamp)) return sorted.first().point
        if (!time.isBefore(sorted.last().timestamp)) return sorted.last().point
        val i = sorted.indexOfFirst { it.timestamp.isAfter(time) }
        val a = sorted[i - 1]
        val b = sorted[i]
        val span = Duration.between(a.timestamp, b.timestamp).toMillis().toDouble()
        val t = if (span <= 0) 0.0 else Duration.between(a.timestamp, time).toMillis() / span
        return GeoPoint(
            a.point.latitude + (b.point.latitude - a.point.latitude) * t,
            a.point.longitude + (b.point.longitude - a.point.longitude) * t,
        )
    }

    /** Where a photo goes: its own location, else the track's at the time, else nowhere. */
    fun place(track: List<TrackPoint>, takenAt: Instant, photoPoint: GeoPoint?): Pair<GeoPoint?, PhotoPlacement> = when {
        photoPoint != null -> photoPoint to PhotoPlacement.PHOTO_GPS
        else -> atTime(track, takenAt)?.let { it to PhotoPlacement.TRACK_TIME } ?: (null to PhotoPlacement.NOT_PLACED)
    }
}

// --- Hike timeline (Session 23G) ---------------------------------------------------------------------

/** The weather forecast for the hike's start, as the phone had it then (never fetched afterwards). */
data class HikeWeather(
    val recordingId: Long,
    val at: Instant,
    val temperatureC: Double,
    val summary: String,
    val windKmh: Double?,
    val precipitationChance: Int?,
)

/** One moment of a hike's story, in time order; [point] is where it happened (null for an unplaced photo). */
sealed interface Moment {
    val time: Instant
    val point: GeoPoint?

    data class Start(override val time: Instant, override val point: GeoPoint) : Moment
    data class Finish(override val time: Instant, override val point: GeoPoint) : Moment

    /** Passed a named place: a peak ([summit] when it's the hike's high point), water, a viewpoint, a shelter. */
    data class Place(
        override val time: Instant,
        override val point: GeoPoint,
        val name: String,
        val category: PoiCategory,
        val summit: Boolean = false,
    ) : Moment

    /** The highest point, where no named peak is. */
    data class HighPoint(override val time: Instant, override val point: GeoPoint, val elevationMeters: Double) : Moment
    data class Marker(override val time: Instant, override val point: GeoPoint, val label: String, val kind: MarkerKind) : Moment
    data class Photo(override val time: Instant, override val point: GeoPoint?, val photo: HikePhoto) : Moment

    /** The track stops and starts again [meters] away (paused, or no GPS): drawn dashed, never guessed. */
    data class Gap(override val time: Instant, override val point: GeoPoint, val to: GeoPoint, val meters: Double, val duration: Duration) : Moment
    data class Weather(override val time: Instant, override val point: GeoPoint?, val weather: HikeWeather) : Moment
}

/**
 * Builds a hike's timeline from what the phone already has (Session 23G): the track, its markers and photos,
 * named places it passed, the forecast recorded at the start, and the high point from the track's heights.
 */
object HikeTimeline {
    /** Named places the timeline mentions. Junctions aren't named in the data, so they aren't in it. */
    val PLACES = setOf(
        PoiCategory.PEAK, PoiCategory.SPRING, PoiCategory.DRINKING_WATER, PoiCategory.VIEWPOINT, PoiCategory.SHELTER,
        PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.FIRE_LOOKOUT, PoiCategory.TRAILHEAD_PARKING, PoiCategory.STREAM_CROSSING,
        PoiCategory.WARMING_HUT, PoiCategory.YURT, PoiCategory.RANGER_STATION, PoiCategory.WATERFALL, PoiCategory.MOUNTAIN_PASS,
    )

    /** Passing within this of a place counts (more for a peak, whose point is the very top). */
    const val PASS_METERS = 40.0
    const val PEAK_PASS_METERS = 100.0

    /** A trailhead this near the start or the end is where the hike began or ended, not a moment of its own. */
    const val ENDS_METERS = 250.0

    /** A named peak this near the high point is the summit. */
    const val SUMMIT_METERS = 150.0

    /** The high point is only worth a moment with at least this much climb. */
    const val MIN_CLIMB_FOR_HIGH_POINT = 60.0

    /** Gaps shorter than this aren't worth showing. */
    const val MIN_GAP_METERS = 50.0

    fun build(
        track: List<TrackPoint>,
        markers: List<FieldMarker> = emptyList(),
        photos: List<HikePhoto> = emptyList(),
        places: List<Poi> = emptyList(),
        weather: HikeWeather? = null,
        ascentMeters: Double = 0.0,
    ): List<Moment> {
        val sorted = track.sortedBy { it.timestamp }
        if (sorted.isEmpty()) return photos.map { Moment.Photo(it.takenAt, it.point, it) }.sortedBy { it.time }
        val out = ArrayList<Moment>()
        val first = sorted.first()
        val last = sorted.last()
        out += Moment.Start(first.timestamp, first.point)
        weather?.let { out += Moment.Weather(it.at.coerceAtLeast(first.timestamp), first.point, it) }

        // High point, from the track's heights.
        val top = sorted.filter { it.point.elevationMeters != null }.maxByOrNull { it.point.elevationMeters!! }

        // Places passed: the moment of closest approach, once each.
        val passed = places.filter { it.category in PLACES && it.name.isNotBlank() }.mapNotNull { poi ->
            val near = sorted.minByOrNull { distanceMeters(it.point, poi.point) } ?: return@mapNotNull null
            val d = distanceMeters(near.point, poi.point)
            val limit = if (poi.category == PoiCategory.PEAK) PEAK_PASS_METERS else PASS_METERS
            if (d > limit) return@mapNotNull null
            if (poi.category == PoiCategory.TRAILHEAD_PARKING &&
                (distanceMeters(poi.point, first.point) <= ENDS_METERS || distanceMeters(poi.point, last.point) <= ENDS_METERS)
            ) {
                return@mapNotNull null
            }
            near to poi
        }.distinctBy { (_, poi) -> poi.name.lowercase() + poi.category }
        val summitPeak = top?.let { t ->
            passed.filter { (_, poi) -> poi.category == PoiCategory.PEAK && distanceMeters(poi.point, t.point) <= SUMMIT_METERS }
                .minByOrNull { (_, poi) -> distanceMeters(poi.point, t.point) }?.second
        }
        passed.forEach { (at, poi) -> out += Moment.Place(at.timestamp, poi.point, poi.name, poi.category, summit = poi == summitPeak) }
        if (top != null && summitPeak == null && ascentMeters >= MIN_CLIMB_FOR_HIGH_POINT) {
            out += Moment.HighPoint(top.timestamp, top.point, top.point.elevationMeters!!)
        }

        markers.forEach { out += Moment.Marker(it.time, it.point, it.label, it.kind) }
        photos.forEach { out += Moment.Photo(it.takenAt, it.point, it) }
        gaps(sorted).forEach { out += it }
        out += Moment.Finish(last.timestamp, last.point)
        // Start first and Finish last even when a photo's clock is a little off.
        return out.sortedWith(compareBy<Moment>({ it !is Moment.Start }, { it is Moment.Finish }, { it.time }))
    }

    /** Where the track breaks between segments, with how far and how long. */
    fun gaps(track: List<TrackPoint>): List<Moment.Gap> {
        val sorted = track.sortedBy { it.timestamp }
        return sorted.zipWithNext().mapNotNull { (a, b) ->
            if (a.segment == b.segment) return@mapNotNull null
            val d = distanceMeters(a.point, b.point)
            if (d < MIN_GAP_METERS) null else Moment.Gap(a.timestamp, a.point, b.point, d, Duration.between(a.timestamp, b.timestamp))
        }
    }

    private fun Instant.coerceAtLeast(other: Instant): Instant = if (isBefore(other)) other else this
}

// --- Trail completion and Your map (Session 23G) -----------------------------------------------------

/**
 * Points of the hiker's tracks, filed in a grid for "is any track within [radiusMeters] of here?". Tracks
 * are filled in every [DENSIFY_METERS] within a segment (never across a gap), so sparse battery-saver fixes
 * still cover the trail between them.
 */
class CoverageIndex(private val radiusMeters: Double = Coverage.WITHIN_METERS) {
    private val latCell = radiusMeters / METERS_PER_DEGREE
    private val cells = HashMap<Long, MutableList<GeoPoint>>()
    var size: Int = 0
        private set

    /** Adds a track (one segment per list). */
    fun addSegments(segments: List<List<GeoPoint>>) {
        for (seg in segments) {
            if (seg.size == 1) put(seg[0])
            seg.zipWithNext { a, b ->
                val d = distanceMeters(a, b)
                val steps = ceil(d / DENSIFY_METERS).toInt().coerceIn(1, MAX_STEPS)
                for (k in 0 until steps) {
                    val t = k.toDouble() / steps
                    put(GeoPoint(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t))
                }
            }
            seg.lastOrNull()?.let(::put)
        }
    }

    /** Adds a recording's points, split where its segment changes. */
    fun addTrack(points: List<TrackPoint>) {
        addSegments(points.sortedBy { it.timestamp }.groupBy { it.segment }.values.map { seg -> seg.map { it.point } })
    }

    fun near(p: GeoPoint): Boolean {
        val iy = floor(p.latitude / latCell).toLong()
        // A point within reach may be filed under the next latitude band's grid: look in both.
        val widths = setOf(lonCell(p.latitude - latCell), lonCell(p.latitude), lonCell(p.latitude + latCell))
        for (lonCell in widths) {
            val ix = floor(p.longitude / lonCell).toLong()
            for (dy in -1L..1L) for (dx in -1L..1L) {
                val list = cells[key(ix + dx, iy + dy)] ?: continue
                for (q in list) if (abs(q.latitude - p.latitude) <= latCell * 1.01 && distanceMeters(p, q) <= radiusMeters) return true
            }
        }
        return false
    }

    private fun put(p: GeoPoint) {
        val k = key(floor(p.longitude / lonCell(p.latitude)).toLong(), floor(p.latitude / latCell).toLong())
        cells.getOrPut(k) { ArrayList(4) } += p
        size++
    }

    /** Degrees of longitude a cell spans: wide enough to be [radiusMeters] across at this latitude band. */
    private fun lonCell(latitude: Double): Double {
        // Banded by 5 degrees of latitude so neighbouring points share the same grid.
        val band = (floor(abs(latitude) / 5.0) + 1) * 5.0
        return latCell / cos(Math.toRadians(band.coerceAtMost(85.0)))
    }

    private fun key(x: Long, y: Long): Long = (x shl 32) xor (y and 0xFFFFFFFFL)

    private companion object {
        /** A little under a degree's true length, so a cell is never narrower than the radius. */
        const val METERS_PER_DEGREE = 111_000.0
        const val DENSIFY_METERS = 10.0
        const val MAX_STEPS = 2_000
    }
}

/** How much of a line the hiker's tracks cover (Session 23G). */
object Coverage {
    /** A trail's point counts as walked with a track this near it. */
    const val WITHIN_METERS = 30.0

    /** A trail is done once this share of it is walked. */
    const val DONE_SHARE = 0.9

    /** Trails are checked at points this far apart. */
    const val SPACING_METERS = 25.0
    const val MAX_SAMPLES = 4_000

    /** The points [lines] are checked at, every [spacingMeters] along each. */
    fun samples(lines: List<List<GeoPoint>>, spacingMeters: Double = SPACING_METERS, maxSamples: Int = MAX_SAMPLES): List<GeoPoint> {
        val usable = lines.filter { it.size >= 2 }
        val total = usable.sumOf { l -> l.zipWithNext { a, b -> distanceMeters(a, b) }.sum() }
        if (total <= 0) return emptyList()
        // Long lines get wider spacing so the count stays bounded.
        val spacing = maxOf(spacingMeters, total / maxSamples)
        return usable.flatMap { l -> ProfileSampling.positions(l, spacing, maxSamples).map { it.second } }
    }

    /** The trail's lines: its main line and any branches. */
    fun trailLines(trail: Trail): List<List<GeoPoint>> = (listOf(trail.geometry) + trail.branches).filter { it.size >= 2 }

    /** Which of [samples] [index] covers. */
    fun covered(samples: List<GeoPoint>, index: CoverageIndex): BooleanArray = BooleanArray(samples.size) { index.near(samples[it]) }

    fun share(bits: BooleanArray): Double = if (bits.isEmpty()) 0.0 else bits.count { it }.toDouble() / bits.size

    /** Packs [bits] for the database, one bit each. */
    fun pack(bits: BooleanArray): ByteArray {
        val out = ByteArray((bits.size + 7) / 8)
        bits.forEachIndexed { i, b -> if (b) out[i / 8] = (out[i / 8].toInt() or (1 shl (i % 8))).toByte() }
        return out
    }

    fun unpack(bytes: ByteArray, size: Int): BooleanArray = BooleanArray(size) { i -> i / 8 < bytes.size && (bytes[i / 8].toInt() shr (i % 8)) and 1 == 1 }
}

/** How much of a trail this phone's hikes have walked; [doneRecordingId] is the hike that finished it. */
data class TrailProgress(
    val trailId: String,
    val share: Double,
    val doneRecordingId: Long? = null,
    val doneAt: Instant? = null,
) {
    val done: Boolean get() = doneAt != null
}

/** Progress along a long-distance route or a historic journey: metres walked, and parts done. */
data class LineProgress(val walkedMeters: Double, val totalMeters: Double, val partsDone: Int, val parts: Int) {
    val share: Double get() = if (totalMeters <= 0) 0.0 else (walkedMeters / totalMeters).coerceIn(0.0, 1.0)
}

object LineProgresses {
    /**
     * How much of each part (a section, a journey's segment) is walked. [radiusFor] says how near a track must
     * be for each part: a historic line placed only roughly is given more room than one on today's trail.
     */
    fun of(parts: List<Pair<List<GeoPoint>, Double>>, tracks: List<List<List<GeoPoint>>>, spacingMeters: Double = 100.0): LineProgress {
        val indexes = HashMap<Double, CoverageIndex>()
        fun index(radius: Double) = indexes.getOrPut(radius) { CoverageIndex(radius).also { i -> tracks.forEach(i::addSegments) } }
        var walked = 0.0
        var total = 0.0
        var done = 0
        for ((line, radius) in parts) {
            val length = line.zipWithNext { a, b -> distanceMeters(a, b) }.sum()
            total += length
            if (length <= 0) continue
            val samples = Coverage.samples(listOf(line), spacingMeters, 2_000)
            if (samples.isEmpty() || tracks.isEmpty()) continue
            val share = Coverage.share(Coverage.covered(samples, index(radius)))
            walked += share * length
            if (share >= Coverage.DONE_SHARE) done++
        }
        return LineProgress(walked, total, done, parts.size)
    }

    /** How near a track must be to a historic segment, by how sure its line is. */
    fun historicRadius(confidence: Confidence): Double = when (confidence) {
        Confidence.VERIFIED -> 50.0
        Confidence.HIGH -> 150.0
        Confidence.RECONSTRUCTED -> 400.0
        Confidence.APPROXIMATE -> 1_000.0
    }
}

/** Trails near [from] that the hiker has never walked (under [NEVER_SHARE] covered), nearest first. */
object NotYetHiked {
    const val NEVER_SHARE = 0.1
    const val NEAR_METERS = 40_000.0

    fun of(trails: List<Trail>, progress: Map<String, TrailProgress>, from: GeoPoint, limit: Int = 100): List<Pair<Trail, Double>> =
        trails.filter { (progress[it.id]?.share ?: 0.0) < NEVER_SHARE && it.geometry.size >= 2 }
            .map { t -> t to nearestMeters(t, from) }
            .filter { it.second <= NEAR_METERS }
            .sortedBy { it.second }
            .take(limit)

    private fun nearestMeters(t: Trail, from: GeoPoint): Double = (listOf(t.start) + t.geometry.filterIndexed { i, _ -> i % 10 == 0 } + t.geometry.last())
        .minOf { distanceMeters(it, from) }
}
