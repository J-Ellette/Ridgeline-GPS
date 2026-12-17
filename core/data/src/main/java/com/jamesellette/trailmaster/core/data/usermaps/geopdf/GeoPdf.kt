/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps.geopdf

import com.jamesellette.trailmaster.core.model.BoundingBox
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Why a PDF can't be used as a map. */
class GeoPdfException(val reason: Reason, val detail: String? = null) : Exception(detail ?: reason.name) {
    enum class Reason {
        /** Not a PDF we can read. */
        UNREADABLE,

        /** Password-protected. */
        ENCRYPTED,

        /** A PDF with no map coordinates in it. */
        NOT_GEOREFERENCED,

        /** Coordinates in a projection we don't have ([detail] names it). */
        UNKNOWN_PROJECTION,

        /** Coordinates that don't agree with each other. */
        BAD_COORDINATES,
    }
}

data class Pt(val x: Double, val y: Double)

/** x' = a x + b y + c, y' = d x + e y + f. */
data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun apply(x: Double, y: Double) = Pt(a * x + b * y + c, d * x + e * y + f)
    fun apply(p: Pt) = apply(p.x, p.y)
    val det: Double get() = a * e - b * d

    fun inverse(): Affine {
        val det = det
        if (det == 0.0 || det.isNaN()) throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Flat transform")
        return Affine(e / det, -b / det, (b * f - c * e) / det, -d / det, a / det, (c * d - a * f) / det)
    }

    /** This, then [next]. */
    fun then(next: Affine) = Affine(
        next.a * a + next.b * d, next.a * b + next.b * e, next.a * c + next.b * f + next.c,
        next.d * a + next.e * d, next.d * b + next.e * e, next.d * c + next.e * f + next.f,
    )

    companion object {
        /** The least-squares affine taking [from] to [to] (at least three points, not in a line). */
        fun fit(from: List<Pt>, to: List<Pt>): Affine {
            require(from.size == to.size)
            if (from.size < 3) throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Too few points")
            // Centre the points for a better-conditioned solve.
            val cx = from.sumOf { it.x } / from.size
            val cy = from.sumOf { it.y } / from.size
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            for (p in from) {
                val x = p.x - cx
                val y = p.y - cy
                sxx += x * x; sxy += x * y; syy += y * y
            }
            val det = sxx * syy - sxy * sxy
            if (abs(det) < 1e-12 * (sxx * syy).coerceAtLeast(1e-300)) throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Points in a line")
            fun solve(value: (Pt) -> Double): DoubleArray {
                val mean = to.sumOf(value) / to.size
                var sxv = 0.0; var syv = 0.0
                from.forEachIndexed { i, p ->
                    val v = value(to[i]) - mean
                    sxv += (p.x - cx) * v; syv += (p.y - cy) * v
                }
                val ca = (sxv * syy - syv * sxy) / det
                val cb = (syv * sxx - sxv * sxy) / det
                return doubleArrayOf(ca, cb, mean - ca * cx - cb * cy)
            }
            val x = solve { it.x }
            val y = solve { it.y }
            return Affine(x[0], x[1], x[2], y[0], y[1], y[2])
        }
    }
}

/**
 * A map page from a GeoPDF: where each latitude and longitude falls on the page. Page positions are in
 * "render space", as Android's PDF renderer draws a page: points from the top-left corner.
 */
class GeoPdfMap internal constructor(
    val pageIndex: Int,
    /** Page size in points, as drawn. */
    val pageWidth: Double,
    val pageHeight: Double,
    val projection: Projection,
    private val projToRender: Affine,
    /** The map's frame on the page (the collar and legend are outside it). */
    val frame: List<Pt>,
    val title: String?,
    val author: String?,
    /** How far apart the file's own control points are from the fitted page, in metres (0 for a CTM). */
    val residualMeters: Double,
) {
    private val renderToProj = projToRender.inverse()

    /** The page position (render space) of WGS84 [lat], [lon]. */
    fun toPage(lat: Double, lon: Double): Pt {
        val ll = if (projection.datum == Datum.NAD27) Nad27.fromWgs84(lat, lon) else doubleArrayOf(lat, lon)
        val p = projection.forward(ll[0], ll[1])
        return projToRender.apply(p[0], p[1])
    }

    /** WGS84 latitude and longitude at page position [p], or null if it's off the projection. */
    fun toLatLon(p: Pt): DoubleArray? {
        val q = renderToProj.apply(p)
        val ll = projection.inverse(q.x, q.y) ?: return null
        return if (projection.datum == Datum.NAD27) Nad27.toWgs84(ll[0], ll[1]) else ll
    }

    /** The frame's extent in WGS84, from points along its edges. */
    val bounds: BoundingBox by lazy {
        val pts = densify(frame, 16).mapNotNull { toLatLon(it) }
        if (pts.isEmpty()) throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Frame off the projection")
        BoundingBox(pts.minOf { it[0] }, pts.minOf { it[1] }, pts.maxOf { it[0] }, pts.maxOf { it[1] })
    }

    /** Ground metres per page point at the middle of the map. */
    val metersPerPoint: Double by lazy {
        val c = Pt(frame.sumOf { it.x } / frame.size, frame.sumOf { it.y } / frame.size)
        val a = toLatLon(c) ?: return@lazy 0.0
        val bx = toLatLon(Pt(c.x + 10, c.y)) ?: return@lazy 0.0
        val by = toLatLon(Pt(c.x, c.y + 10)) ?: return@lazy 0.0
        (distance(a, bx) + distance(a, by)) / 20
    }

    internal fun withFrame(frame: List<Pt>) = GeoPdfMap(pageIndex, pageWidth, pageHeight, projection, projToRender, frame, title, author, residualMeters)

    /** The map's scale as printed, such as 24,000 for 1:24,000. */
    val scale: Int get() = (metersPerPoint / (0.0254 / 72)).roundToInt()

    /** Ground width and height of the map, in metres. */
    val sizeMeters: Pair<Double, Double> get() = bounds.let { b ->
        val midLat = (b.south + b.north) / 2
        distance(doubleArrayOf(midLat, b.west), doubleArrayOf(midLat, b.east)) to distance(doubleArrayOf(b.south, b.west), doubleArrayOf(b.north, b.west))
    }

    companion object {
        internal fun distance(a: DoubleArray, b: DoubleArray): Double {
            val p1 = Math.toRadians(a[0])
            val p2 = Math.toRadians(b[0])
            val dp = p2 - p1
            val dl = Math.toRadians(b[1] - a[1])
            val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * 6_371_008.8 * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }

        fun densify(poly: List<Pt>, perEdge: Int): List<Pt> = poly.indices.flatMap { i ->
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            (0 until perEdge).map { k -> val t = k.toDouble() / perEdge; Pt(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t) }
        }
    }
}

/**
 * Finds the map in a GeoPDF. Two kinds of georeferencing are read:
 *  - ISO 32000 geospatial measure (Adobe's extension, now ISO 32000-2 section 12.10): a page's /VP
 *    viewports with a /Measure of subtype /GEO, giving control points (/GPTS latitude-longitude,
 *    /LPTS in the viewport) and the coordinate system (/GCS, as WKT or an EPSG code). US Topo,
 *    FSTopo and Esri's exports use this.
 *  - OGC GeoPDF (OGC 08-139, TerraGo): a page's /LGIDict with a /Projection, /CTM or /Registration,
 *    and the map's /Neatline.
 * When a page has several (insets, a locator map), the largest is the map.
 */
object GeoPdf {
    fun read(doc: PdfDocument): GeoPdfMap {
        if (doc.encrypted) throw GeoPdfException(GeoPdfException.Reason.ENCRYPTED)
        val pages = doc.pages()
        var unknown: String? = null
        val found = ArrayList<Pair<Double, () -> GeoPdfMap>>()
        pages.forEachIndexed { index, page ->
            val box = pageBox(doc, page)
            val rotate = ((doc.resolve(page["Rotate"]) as? Double)?.toInt() ?: 0).let { ((it % 360) + 360) % 360 }
            val toRender = userToRender(box, rotate)
            val (w, h) = if (rotate == 90 || rotate == 270) box.height to box.width else box.width to box.height
            (doc.resolve(page["VP"]) as? List<*>)?.forEach { vp ->
                val v = doc.dict(vp) ?: return@forEach
                val measure = doc.dict(v["Measure"]) ?: return@forEach
                if ((doc.resolve(measure["Subtype"]) as? PdfName)?.name != "GEO") return@forEach
                val bbox = numbers(doc, v["BBox"])?.takeIf { it.size >= 4 && it[0] != it[2] && it[1] != it[3] } ?: return@forEach
                found.add(abs((bbox[2] - bbox[0]) * (bbox[3] - bbox[1])) to {
                    try {
                        isoViewport(doc, index, w, h, toRender, bbox, measure)
                    } catch (e: GeoPdfException) {
                        if (e.reason == GeoPdfException.Reason.UNKNOWN_PROJECTION) unknown = e.detail
                        throw e
                    }
                })
            }
            val lgi = when (val l = doc.resolve(page["LGIDict"])) {
                is List<*> -> l.mapNotNull { doc.dict(it) }
                else -> listOfNotNull(doc.dict(l))
            }
            lgi.forEach { d ->
                if (doc.dict(d["Projection"]) == null) return@forEach
                val neat = numbers(doc, d["Neatline"])?.let(::polygon)
                val area = neat?.let { polygonArea(it) } ?: (box.width * box.height)
                found.add(area to { lgiDict(doc, index, w, h, toRender, box, d) })
            }
        }
        if (found.isEmpty()) throw GeoPdfException(GeoPdfException.Reason.NOT_GEOREFERENCED)
        // The biggest first; fall back to another only if it's nearly as big (not a locator inset).
        var last: GeoPdfException? = null
        val biggest = found.maxOf { it.first }
        for ((_, make) in found.filter { it.first >= biggest / 4 }.sortedByDescending { it.first }) {
            try {
                val map = make()
                map.bounds // checks the frame is on the projection
                return quadCollar(map)
            } catch (e: GeoPdfException) {
                last = e
            }
        }
        if (unknown != null) throw GeoPdfException(GeoPdfException.Reason.UNKNOWN_PROJECTION, unknown)
        throw last ?: GeoPdfException(GeoPdfException.Reason.NOT_GEOREFERENCED)
    }

    private data class Rect(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
        val width get() = x1 - x0
        val height get() = y1 - y0
    }

    private fun rect(doc: PdfDocument, value: Any?): Rect? {
        val n = numbers(doc, value) ?: return null
        if (n.size < 4) return null
        val r = Rect(minOf(n[0], n[2]), minOf(n[1], n[3]), maxOf(n[0], n[2]), maxOf(n[1], n[3]))
        return r.takeIf { it.width > 0 && it.height > 0 }
    }

    private fun pageBox(doc: PdfDocument, page: Map<String, Any?>): Rect {
        val media = rect(doc, page["MediaBox"]) ?: Rect(0.0, 0.0, 612.0, 792.0)
        val crop = rect(doc, page["CropBox"]) ?: return media
        // The renderer shows the crop box, clipped to the media box.
        return Rect(maxOf(crop.x0, media.x0), maxOf(crop.y0, media.y0), minOf(crop.x1, media.x1), minOf(crop.y1, media.y1))
            .takeIf { it.width > 0 && it.height > 0 } ?: media
    }

    /** PDF user space (origin bottom-left, y up) to render space (origin top-left, y down), after /Rotate. */
    private fun userToRender(b: Rect, rotate: Int): Affine = when (rotate) {
        90 -> Affine(0.0, 1.0, -b.y0, 1.0, 0.0, -b.x0)
        180 -> Affine(-1.0, 0.0, b.x1, 0.0, 1.0, -b.y0)
        270 -> Affine(0.0, -1.0, b.y1, -1.0, 0.0, b.x1)
        else -> Affine(1.0, 0.0, -b.x0, 0.0, -1.0, b.y1)
    }

    /** Numbers from an array, including numbers written as strings (as LGIDict often does). */
    private fun numbers(doc: PdfDocument, value: Any?): List<Double>? {
        val list = doc.resolve(value) as? List<*> ?: return null
        return list.map { number(doc, it) ?: return null }
    }

    private fun number(doc: PdfDocument, value: Any?): Double? = when (val v = doc.resolve(value)) {
        is Double -> v
        is PdfString -> v.text().trim().toDoubleOrNull()
        is PdfName -> v.name.toDoubleOrNull()
        else -> null
    }

    private fun text(doc: PdfDocument, value: Any?): String? = when (val v = doc.resolve(value)) {
        is PdfString -> v.text().trim()
        is PdfName -> v.name
        is Double -> if (v == floor(v)) v.toInt().toString() else v.toString()
        else -> null
    }

    private fun polygon(n: List<Double>): List<Pt>? = n.chunked(2).filter { it.size == 2 }.map { Pt(it[0], it[1]) }
        .let { pts -> if (pts.size > 2 && pts.first() == pts.last()) pts.dropLast(1) else pts }
        .takeIf { it.size >= 3 }

    internal fun polygonArea(p: List<Pt>): Double = abs(p.indices.sumOf { i -> val a = p[i]; val b = p[(i + 1) % p.size]; a.x * b.y - b.x * a.y }) / 2

    private fun isoViewport(
        doc: PdfDocument, pageIndex: Int, w: Double, h: Double, toRender: Affine,
        bbox: List<Double>, measure: Map<String, Any?>,
    ): GeoPdfMap {
        val gpts = numbers(doc, measure["GPTS"]) ?: throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "No GPTS")
        val bounds = numbers(doc, measure["Bounds"])
        val lpts = numbers(doc, measure["LPTS"]) ?: bounds ?: throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "No LPTS")
        if (gpts.size != lpts.size || gpts.size < 6) throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Unpaired points")
        // Unit-square positions in the viewport, to render space. The unit square runs from the BBox's
        // first corner to its second as written: US Topo writes top-left first, so there (0, 0) is the top.
        val unitToUser = Affine(bbox[2] - bbox[0], 0.0, bbox[0], 0.0, bbox[3] - bbox[1], bbox[1])
        val unitToRender = unitToUser.then(toRender)
        val latLon = gpts.chunked(2).map { doubleArrayOf(it[0], it[1]) }
        val page = lpts.chunked(2).map { unitToRender.apply(it[0], it[1]) }
        val gcs = doc.dict(measure["GCS"])
        val projection = gcs?.let { projection(doc, it) } ?: Projection.Geographic(Ellipsoid.WGS84, Datum.WGS84)
        val projected = latLon.map { projection.forward(it[0], it[1]).let { p -> Pt(p[0], p[1]) } }
        val fit = Affine.fit(projected, page)
        val frame = bounds?.let(::polygon)?.map { unitToRender.apply(it) }
            ?: listOf(Pt(0.0, 0.0), Pt(1.0, 0.0), Pt(1.0, 1.0), Pt(0.0, 1.0)).map { unitToRender.apply(it) }
        val map = GeoPdfMap(pageIndex, w, h, projection, fit, frame, doc.title, doc.author, 0.0)
        // How well the file's control points agree with one flat fit, in metres.
        val worst = projected.indices.maxOf { i -> val q = fit.apply(projected[i]); hypot(q.x - page[i].x, q.y - page[i].y) }
        val residual = worst * map.metersPerPoint
        if (residual > MAX_RESIDUAL_METERS) {
            throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "Control points disagree by ${residual.roundToInt()} m")
        }
        return GeoPdfMap(pageIndex, w, h, projection, fit, frame, doc.title, doc.author, residual)
    }

    private fun projection(doc: PdfDocument, gcs: Map<String, Any?>): Projection {
        val epsg = number(doc, gcs["EPSG"])?.toInt()
        val wkt = text(doc, gcs["WKT"])
        val errors = ArrayList<String>()
        if (epsg != null) runCatching { return Projection.fromEpsg(epsg) }.onFailure { errors.add(it.message ?: "EPSG:$epsg") }
        if (wkt != null) runCatching { return Projection.fromWkt(wkt) }.onFailure { errors.add(it.message ?: "WKT") }
        if (epsg == null && wkt == null) return Projection.Geographic(Ellipsoid.WGS84, Datum.WGS84)
        throw GeoPdfException(GeoPdfException.Reason.UNKNOWN_PROJECTION, errors.firstOrNull())
    }

    private fun lgiDict(doc: PdfDocument, pageIndex: Int, w: Double, h: Double, toRender: Affine, box: Rect, d: Map<String, Any?>): GeoPdfMap {
        val pd = doc.dict(d["Projection"]) ?: throw GeoPdfException(GeoPdfException.Reason.NOT_GEOREFERENCED)
        val projection = lgiProjection(doc, pd)
        // User space to projected coordinates.
        val userToProj: Affine = numbers(doc, d["CTM"])?.takeIf { it.size == 6 }?.let { m ->
            Affine(m[0], m[2], m[4], m[1], m[3], m[5])
        } ?: run {
            val reg = (doc.resolve(d["Registration"]) as? List<*>)?.mapNotNull { numbers(doc, it)?.takeIf { n -> n.size >= 4 } }
                ?: throw GeoPdfException(GeoPdfException.Reason.BAD_COORDINATES, "No CTM or registration")
            Affine.fit(reg.map { Pt(it[0], it[1]) }, reg.map { Pt(it[2], it[3]) })
        }
        val projToRender = userToProj.inverse().then(toRender)
        val frame = (numbers(doc, d["Neatline"])?.let(::polygon) ?: listOf(Pt(box.x0, box.y0), Pt(box.x1, box.y0), Pt(box.x1, box.y1), Pt(box.x0, box.y1)))
            .map { toRender.apply(it) }
        return GeoPdfMap(pageIndex, w, h, projection, projToRender, frame, doc.title, doc.author, 0.0)
    }

    /** The /Projection dictionary of an OGC GeoPDF (OGC 08-139 annex A, after DIGEST's codes). */
    private fun lgiProjection(doc: PdfDocument, p: Map<String, Any?>): Projection {
        text(doc, p["WKT"])?.let { return Projection.fromWkt(it) }
        val type = text(doc, p["ProjectionType"])?.uppercase() ?: throw GeoPdfException(GeoPdfException.Reason.UNKNOWN_PROJECTION, "No projection type")
        val datum = when (val dv = doc.resolve(p["Datum"])) {
            is Map<*, *> -> Projection.datumOf(text(doc, dv["Description"]) ?: text(doc, (dv["Ellipsoid"] as? Map<*, *>)?.get("Description")) ?: "")
            else -> Projection.datumOf(text(doc, dv) ?: "WGE")
        }
        val el = Projection.ellipsoidOf(datum)
        fun n(key: String, default: Double = 0.0) = number(doc, p[key]) ?: default
        val label = type
        return when (type) {
            "GEOGRAPHIC", "GEO", "GEOG" -> Projection.Geographic(el, datum)
            "UT" -> Projection.utm(n("Zone").toInt(), text(doc, p["Hemisphere"])?.uppercase()?.startsWith("S") == true, datum)
            "TC" -> Projection.TransverseMercator(el, datum, "Transverse Mercator", n("OriginLatitude"), n("CentralMeridian"), n("ScaleFactor", 1.0), n("FalseEasting"), n("FalseNorthing"))
            "LE" -> Projection.LambertConformalConic(el, datum, "Lambert conformal conic", n("StandardParallelOne"), n("StandardParallelTwo"), n("OriginLatitude"), n("CentralMeridian"), 1.0, n("FalseEasting"), n("FalseNorthing"))
            "AC" -> Projection.Albers(el, datum, "Albers equal-area", n("StandardParallelOne"), n("StandardParallelTwo"), n("OriginLatitude"), n("CentralMeridian"), n("FalseEasting"), n("FalseNorthing"))
            "MC" -> Projection.Mercator(el, datum, "Mercator", n("CentralMeridian"), n("ScaleFactor", 1.0), n("FalseEasting"), n("FalseNorthing"), sphere = false)
            else -> throw GeoPdfException(GeoPdfException.Reason.UNKNOWN_PROJECTION, label)
        }
    }

    /**
     * US Topo and FSTopo quads are 7.5 minutes square, but their georeferenced area takes in the collar
     * around the neatline. When the map covers exactly one 7.5-minute cell with a margin of less than
     * half a cell, the frame becomes that cell.
     */
    private fun quadCollar(map: GeoPdfMap): GeoPdfMap {
        val b = map.bounds
        val cell = 0.125
        val lat0 = Math.ceil(b.south / cell - 1e-6) * cell
        val lon0 = Math.ceil(b.west / cell - 1e-6) * cell
        val fits = lat0 + cell <= b.north + 1e-6 && lon0 + cell <= b.east + 1e-6 &&
            b.north - b.south < cell * 1.5 && b.east - b.west < cell * 1.5 &&
            lat0 + 2 * cell > b.north && lon0 + 2 * cell > b.east
        if (!fits) return map
        // The neatline on the NAD83 graticule; WGS84 is within a metre or two of it in the US.
        val corners = listOf(
            doubleArrayOf(lat0 + cell, lon0), doubleArrayOf(lat0 + cell, lon0 + cell),
            doubleArrayOf(lat0, lon0 + cell), doubleArrayOf(lat0, lon0),
        )
        val frame = corners.indices.flatMap { i ->
            val a = corners[i]
            val c = corners[(i + 1) % corners.size]
            (0 until 8).map { k -> val t = k / 8.0; map.toPage(a[0] + (c[0] - a[0]) * t, a[1] + (c[1] - a[1]) * t) }
        }
        return map.withFrame(frame)
    }

    /** Control points may disagree a little (rounding to 5 decimals is about a metre); more means a wrong projection. */
    private const val MAX_RESIDUAL_METERS = 60.0
}
