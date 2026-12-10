/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater

// --- Trip report pages (Session W2) -------------------------------------------------------------------

/** One line of a shared report's timeline: what the phone shows, already in words. */
data class ReportMoment(
    val time: Instant,
    /** start, finish, place, summit, high, marker, photo, gap or weather: the page colours it by this. */
    val kind: String,
    val text: String,
    val at: GeoPoint? = null,
    /** Which of the report's photos (1-based), for a Pro page. */
    val photo: Int? = null,
)

/** A photo on a Pro report page: its number (its file is "<n>.jpg"), and its place only if the hiker kept it. */
data class ReportPhoto(val n: Int, val takenAt: Instant?, val at: GeoPoint?)

/**
 * A hike as a trip report page shows it (Session W2): the line, the numbers, the timeline and, on a Pro page,
 * photos. The same JSON goes in a free link (deflated, after "#") or to the server for a Pro page; the page
 * (share.ridgelinegps.com/h) reads both.
 */
data class TripReportDoc(
    val title: String,
    val start: Instant,
    val end: Instant?,
    /** The hiker's time zone, so the page shows the times as they were on the trail. */
    val zone: String,
    val metric: Boolean,
    val distanceMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    val movingSeconds: Long,
    /** The track, one list per stretch between gaps. */
    val segments: List<List<GeoPoint>>,
    val moments: List<ReportMoment>,
    val photos: List<ReportPhoto> = emptyList(),
)

object TripReports {
    const val HOST = "share.ridgelinegps.com"
    const val MAX_PHOTOS = 10

    /** Longest free link: short enough for any messaging app, and well under browsers' limits. */
    const val MAX_FREE_LINK = 8_000

    /** Points kept on a Pro page's line (the server takes up to 5,000). */
    const val PRO_POINTS = 4_000
    private const val FREE_POINTS = 800
    private const val MAX_MOMENTS = 200

    /** The page colours a timeline line by its kind. */
    fun kindOf(m: Moment): String = when (m) {
        is Moment.Start -> "start"
        is Moment.Finish -> "finish"
        is Moment.Place -> if (m.summit) "summit" else "place"
        is Moment.HighPoint -> "high"
        is Moment.Marker -> "marker"
        is Moment.Photo -> "photo"
        is Moment.Gap -> "gap"
        is Moment.Weather -> "weather"
    }

    /** The report as JSON, its line simplified to at most [maxPoints] points in all. */
    fun json(doc: TripReportDoc, maxPoints: Int = PRO_POINTS): String {
        val segments = fit(doc.segments, maxPoints)
        val out = StringBuilder(4096)
        out.append("{\"v\":1")
        out.append(",\"title\":").str(doc.title.trim().take(120).ifEmpty { "Hike" })
        out.append(",\"start\":").append(doc.start.epochSecond)
        doc.end?.let { out.append(",\"end\":").append(it.epochSecond) }
        out.append(",\"zone\":").str(doc.zone)
        out.append(",\"units\":").str(if (doc.metric) "metric" else "imperial")
        out.append(",\"distance\":").append(Math.round(doc.distanceMeters))
        out.append(",\"ascent\":").append(Math.round(doc.ascentMeters))
        out.append(",\"descent\":").append(Math.round(doc.descentMeters))
        out.append(",\"moving\":").append(doc.movingSeconds)
        out.append(",\"segments\":[")
        segments.forEachIndexed { i, s -> if (i > 0) out.append(','); out.str(PolylineCodec.encode(s)) }
        out.append("],\"moments\":[")
        doc.moments.take(MAX_MOMENTS).forEachIndexed { i, m ->
            if (i > 0) out.append(',')
            out.append("{\"t\":").append(m.time.epochSecond)
            out.append(",\"kind\":").str(m.kind)
            out.append(",\"text\":").str(m.text.take(200))
            m.at?.let { out.append(",\"at\":").point(it) }
            m.photo?.let { out.append(",\"photo\":").append(it) }
            out.append('}')
        }
        out.append("],\"photos\":[")
        doc.photos.take(MAX_PHOTOS).forEachIndexed { i, p ->
            if (i > 0) out.append(',')
            out.append("{\"n\":").append(p.n)
            p.takenAt?.let { out.append(",\"t\":").append(it.epochSecond) }
            p.at?.let { out.append(",\"at\":").point(it) }
            out.append('}')
        }
        out.append("]}")
        return out.toString()
    }

    /**
     * A free trip report: everything in the link after "#", so nothing is stored anywhere. No photos; the
     * line is simplified, and then the timeline shortened, until the link fits in [MAX_FREE_LINK].
     */
    fun freeLink(doc: TripReportDoc): String {
        val base = doc.copy(photos = emptyList(), moments = doc.moments.filter { it.kind != "photo" }.map { it.copy(photo = null) })
        var points = FREE_POINTS
        var moments = base.moments.size
        while (true) {
            val link = "https://$HOST/h#1." + pack(json(base.copy(moments = base.moments.take(moments)), points))
            if (link.length <= MAX_FREE_LINK || (points <= 50 && moments == 0)) return link
            if (points > 50) points = (points * 0.7).toInt().coerceAtLeast(50) else moments /= 2
        }
    }

    /** A Pro page's address. */
    fun pageLink(id: String): String = "https://$HOST/h/$id"

    /** The JSON in a free link, or null if it isn't one (for tests and for opening one in the app later). */
    fun readFreeLink(link: String): String? = runCatching {
        val marker = "https://$HOST/h#1."
        if (!link.startsWith(marker)) return null
        val bytes = Base64.getUrlDecoder().decode(link.removePrefix(marker))
        val inflater = Inflater(true)
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!inflater.finished()) {
            val n = inflater.inflate(buffer)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buffer, 0, n)
            if (out.size() > 200_000) return null
        }
        inflater.end()
        out.toString(Charsets.UTF_8)
    }.getOrNull()

    private fun pack(json: String): String {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(json.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** The segments, each simplified more and more until they hold at most [maxPoints] points in all. */
    internal fun fit(segments: List<List<GeoPoint>>, maxPoints: Int): List<List<GeoPoint>> {
        val flat = segments.map { s -> s.map { GeoPoint(it.latitude, it.longitude) } }.filter { it.size >= 2 }
        var out = flat
        var tolerance = 3.0
        while (out.sumOf { it.size } > maxPoints && tolerance < 100_000) {
            out = flat.map { Sketches.simplify(it, tolerance) }
            tolerance *= 1.6
        }
        return out
    }

    private fun StringBuilder.str(s: String): StringBuilder {
        append('"')
        for (c in s) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c < ' ' || c == ' ' || c == ' ' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> append(c)
            }
        }
        return append('"')
    }

    private fun StringBuilder.point(p: GeoPoint): StringBuilder =
        append(String.format(Locale.ROOT, "[%.6f,%.6f]", p.latitude, p.longitude))
}
