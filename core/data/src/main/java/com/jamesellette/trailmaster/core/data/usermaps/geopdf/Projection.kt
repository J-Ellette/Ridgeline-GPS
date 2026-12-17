/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.usermaps.geopdf

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/** A map file's coordinate system we can't use. */
class ProjectionException(message: String) : Exception(message)

/** An ellipsoid: semi-major axis [a] in metres and flattening [f]. */
data class Ellipsoid(val a: Double, val f: Double) {
    val e2: Double get() = f * (2 - f)
    val e: Double get() = sqrt(e2)

    companion object {
        val WGS84 = Ellipsoid(6378137.0, 1 / 298.257223563)
        val GRS80 = Ellipsoid(6378137.0, 1 / 298.257222101)
        val CLARKE_1866 = Ellipsoid(6378206.4, 1 - 6356583.8 / 6378206.4)
    }
}

/** The datums maps in the US use. NAD83 and WGS84 differ by a metre or two, which doesn't matter here. */
enum class Datum { WGS84, NAD83, NAD27 }

/**
 * A map projection: latitude and longitude in degrees on the map's own datum to x and y in its units
 * (metres, or degrees for a geographic one). Formulas from Snyder, Map Projections: A Working Manual
 * (USGS Professional Paper 1395, 1987), and Karney (2011) for transverse Mercator.
 */
sealed class Projection(val ellipsoid: Ellipsoid, val datum: Datum, val label: String) {
    abstract fun forward(lat: Double, lon: Double): DoubleArray

    /** A rough latitude and longitude for x and y, as a start for [inverse]. */
    protected abstract fun guess(x: Double, y: Double): DoubleArray

    /** Latitude and longitude for x and y, by Newton's method from [guess]; null if it doesn't settle. */
    fun inverse(x: Double, y: Double): DoubleArray? {
        var lat = guess(x, y)[0].coerceIn(-89.0, 89.0)
        var lon = guess(x, y)[1]
        val h = 1e-6
        repeat(30) {
            val f = forward(lat, lon)
            val dx = x - f[0]
            val dy = y - f[1]
            val fLat = forward(lat + h, lon)
            val fLon = forward(lat, lon + h)
            val j11 = (fLat[0] - f[0]) / h
            val j21 = (fLat[1] - f[1]) / h
            val j12 = (fLon[0] - f[0]) / h
            val j22 = (fLon[1] - f[1]) / h
            val det = j11 * j22 - j12 * j21
            if (det == 0.0 || det.isNaN()) return null
            val dLat = (j22 * dx - j12 * dy) / det
            val dLon = (-j21 * dx + j11 * dy) / det
            lat = (lat + dLat.coerceIn(-5.0, 5.0)).coerceIn(-89.9, 89.9)
            lon += dLon.coerceIn(-5.0, 5.0)
            if (abs(dLat) < 1e-10 && abs(dLon) < 1e-10) return doubleArrayOf(lat, lon)
        }
        return doubleArrayOf(lat, lon).takeIf { p -> forward(p[0], p[1]).let { abs(it[0] - x) + abs(it[1] - y) } < 1e-3 * scaleOfUnit() }
    }

    /** About a metre, in this projection's units. */
    protected open fun scaleOfUnit(): Double = 1.0

    /** Degrees: x is longitude, y latitude. */
    class Geographic(ellipsoid: Ellipsoid, datum: Datum) : Projection(ellipsoid, datum, "Latitude and longitude") {
        override fun forward(lat: Double, lon: Double) = doubleArrayOf(lon, lat)
        override fun guess(x: Double, y: Double) = doubleArrayOf(y, x)
        override fun scaleOfUnit() = 1e-5
    }

    class TransverseMercator(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        private val lat0: Double, private val lon0: Double, private val k0: Double,
        private val fe: Double, private val fn: Double,
    ) : Projection(ellipsoid, datum, label) {
        private val n = ellipsoid.f / (2 - ellipsoid.f)
        private val bigA = ellipsoid.a / (1 + n) * (1 + n * n / 4 + n.pow(4) / 64)
        private val alpha = doubleArrayOf(
            n / 2 - 2.0 / 3 * n * n + 5.0 / 16 * n.pow(3) + 41.0 / 180 * n.pow(4),
            13.0 / 48 * n * n - 3.0 / 5 * n.pow(3) + 557.0 / 1440 * n.pow(4),
            61.0 / 240 * n.pow(3) - 103.0 / 140 * n.pow(4),
            49561.0 / 161280 * n.pow(4),
        )
        private val y0 = raw(lat0, lon0)[1]

        private fun raw(lat: Double, lon: Double): DoubleArray {
            val phi = Math.toRadians(lat)
            val lam = Math.toRadians(lon - lon0)
            val e = ellipsoid.e
            val t = sinh(atanh(sin(phi)) - e * atanh(e * sin(phi)))
            val xi = atan2(t, cos(lam))
            val eta = atanh(sin(lam) / sqrt(1 + t * t))
            var x = eta
            var y = xi
            for (j in 1..4) {
                x += alpha[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta)
                y += alpha[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta)
            }
            return doubleArrayOf(k0 * bigA * x, k0 * bigA * y)
        }

        override fun forward(lat: Double, lon: Double): DoubleArray {
            val r = raw(lat, lon)
            return doubleArrayOf(fe + r[0], fn + r[1] - y0)
        }

        override fun guess(x: Double, y: Double): DoubleArray {
            val lat = lat0 + (y - fn) / (k0 * DEGREE)
            return doubleArrayOf(lat, lon0 + (x - fe) / (k0 * DEGREE * cos(Math.toRadians(lat.coerceIn(-80.0, 80.0)))))
        }
    }

    /** Mercator; with [sphere] true, the "auxiliary sphere" (Web Mercator) form on a sphere of radius a. */
    class Mercator(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        private val lon0: Double, private val k0: Double, private val fe: Double, private val fn: Double,
        private val sphere: Boolean,
    ) : Projection(ellipsoid, datum, label) {
        override fun forward(lat: Double, lon: Double): DoubleArray {
            val phi = Math.toRadians(lat)
            val a = ellipsoid.a
            val e = if (sphere) 0.0 else ellipsoid.e
            val x = fe + a * k0 * Math.toRadians(lon - lon0)
            val y = fn + a * k0 * (asinh(tan(phi)) - e * atanh(e * sin(phi)))
            return doubleArrayOf(x, y)
        }

        override fun guess(x: Double, y: Double) = doubleArrayOf(
            Math.toDegrees(atan(sinh((y - fn) / (ellipsoid.a * k0)))),
            lon0 + Math.toDegrees((x - fe) / (ellipsoid.a * k0)),
        )
    }

    class LambertConformalConic(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        lat1: Double, lat2: Double, private val lat0Of: Double, private val lon0: Double, k0: Double,
        private val fe: Double, private val fn: Double,
    ) : Projection(ellipsoid, datum, label) {
        private val n: Double
        private val big: Double
        private val rho0: Double

        init {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val m1 = m(p1)
            val t1 = t(p1)
            n = if (abs(lat1 - lat2) < 1e-10) sin(p1) else (ln(m1) - ln(m(p2))) / (ln(t1) - ln(t(p2)))
            big = ellipsoid.a * m1 / (n * t1.pow(n)) * k0
            rho0 = big * t(Math.toRadians(lat0Of)).pow(n)
        }

        private fun m(phi: Double) = cos(phi) / sqrt(1 - ellipsoid.e2 * sin(phi) * sin(phi))
        private fun t(phi: Double): Double {
            val e = ellipsoid.e
            return tan(PI / 4 - phi / 2) / ((1 - e * sin(phi)) / (1 + e * sin(phi))).pow(e / 2)
        }

        override fun forward(lat: Double, lon: Double): DoubleArray {
            val rho = big * t(Math.toRadians(lat)).pow(n)
            val theta = n * Math.toRadians(lon - lon0)
            return doubleArrayOf(fe + rho * sin(theta), fn + rho0 - rho * cos(theta))
        }

        override fun guess(x: Double, y: Double): DoubleArray {
            val dx = x - fe
            val dy = rho0 - (y - fn)
            val rho = sqrt(dx * dx + dy * dy) * (if (n < 0) -1 else 1)
            val theta = atan2(dx * (if (n < 0) -1 else 1), dy * (if (n < 0) -1 else 1))
            return doubleArrayOf(lat0Of + (rho0 - rho) / DEGREE, lon0 + Math.toDegrees(theta / n))
        }
    }

    class Albers(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        lat1: Double, lat2: Double, private val lat0Of: Double, private val lon0: Double,
        private val fe: Double, private val fn: Double,
    ) : Projection(ellipsoid, datum, label) {
        private val n: Double
        private val c: Double
        private val rho0: Double

        init {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val m1 = m(p1)
            val m2 = m(p2)
            val q1 = q(p1)
            n = if (abs(lat1 - lat2) < 1e-10) sin(p1) else (m1 * m1 - m2 * m2) / (q(p2) - q1)
            c = m1 * m1 + n * q1
            rho0 = rho(Math.toRadians(lat0Of))
        }

        private fun m(phi: Double) = cos(phi) / sqrt(1 - ellipsoid.e2 * sin(phi) * sin(phi))
        private fun q(phi: Double): Double {
            val e = ellipsoid.e
            val s = sin(phi)
            return (1 - ellipsoid.e2) * (s / (1 - ellipsoid.e2 * s * s) - 1 / (2 * e) * ln((1 - e * s) / (1 + e * s)))
        }
        private fun rho(phi: Double) = ellipsoid.a * sqrt(c - n * q(phi)) / n

        override fun forward(lat: Double, lon: Double): DoubleArray {
            val r = rho(Math.toRadians(lat))
            val theta = n * Math.toRadians(lon - lon0)
            return doubleArrayOf(fe + r * sin(theta), fn + rho0 - r * cos(theta))
        }

        override fun guess(x: Double, y: Double): DoubleArray {
            val dx = x - fe
            val dy = rho0 - (y - fn)
            val rho = sqrt(dx * dx + dy * dy) * (if (n < 0) -1 else 1)
            val theta = atan2(dx * (if (n < 0) -1 else 1), dy * (if (n < 0) -1 else 1))
            return doubleArrayOf(lat0Of + (rho0 - rho) / DEGREE, lon0 + Math.toDegrees(theta / n))
        }
    }

    class EquidistantConic(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        lat1: Double, lat2: Double, private val lat0Of: Double, private val lon0: Double,
        private val fe: Double, private val fn: Double,
    ) : Projection(ellipsoid, datum, label) {
        private val n: Double
        private val g: Double
        private val rho0: Double

        init {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val m1 = m(p1)
            n = if (abs(lat1 - lat2) < 1e-10) sin(p1) else ellipsoid.a * (m1 - m(p2)) / (arc(ellipsoid, p2) - arc(ellipsoid, p1))
            g = m1 / n + arc(ellipsoid, p1) / ellipsoid.a
            rho0 = ellipsoid.a * g - arc(ellipsoid, Math.toRadians(lat0Of))
        }

        private fun m(phi: Double) = cos(phi) / sqrt(1 - ellipsoid.e2 * sin(phi) * sin(phi))

        override fun forward(lat: Double, lon: Double): DoubleArray {
            val r = ellipsoid.a * g - arc(ellipsoid, Math.toRadians(lat))
            val theta = n * Math.toRadians(lon - lon0)
            return doubleArrayOf(fe + r * sin(theta), fn + rho0 - r * cos(theta))
        }

        override fun guess(x: Double, y: Double): DoubleArray {
            val dx = x - fe
            val dy = rho0 - (y - fn)
            val rho = sqrt(dx * dx + dy * dy) * (if (n < 0) -1 else 1)
            val theta = atan2(dx * (if (n < 0) -1 else 1), dy * (if (n < 0) -1 else 1))
            return doubleArrayOf(lat0Of + (rho0 - rho) / DEGREE, lon0 + Math.toDegrees(theta / n))
        }
    }

    /** Plate carrée: equal spacing of meridians and parallels; on the ellipsoid when [ellipsoidal]. */
    class EquidistantCylindrical(
        ellipsoid: Ellipsoid, datum: Datum, label: String,
        lat1: Double, private val lon0: Double, private val fe: Double, private val fn: Double,
        private val ellipsoidal: Boolean,
    ) : Projection(ellipsoid, datum, label) {
        private val scale = Math.toRadians(lat1).let { p ->
            if (ellipsoidal) ellipsoid.a * cos(p) / sqrt(1 - ellipsoid.e2 * sin(p) * sin(p)) else ellipsoid.a * cos(p)
        }

        override fun forward(lat: Double, lon: Double): DoubleArray {
            val phi = Math.toRadians(lat)
            val y = if (ellipsoidal) arc(ellipsoid, phi) else ellipsoid.a * phi
            return doubleArrayOf(fe + scale * Math.toRadians(lon - lon0), fn + y)
        }

        override fun guess(x: Double, y: Double) = doubleArrayOf((y - fn) / DEGREE, lon0 + Math.toDegrees((x - fe) / scale))
    }

    companion object {
        /** About a degree of latitude, in metres. */
        private const val DEGREE = 111_132.0

        /** Length of the meridian from the equator to [phi] (radians), in metres. */
        internal fun arc(el: Ellipsoid, phi: Double): Double {
            val e2 = el.e2
            val e4 = e2 * e2
            val e6 = e4 * e2
            return el.a * (
                (1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * phi -
                    (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * sin(2 * phi) +
                    (15 * e4 / 256 + 45 * e6 / 1024) * sin(4 * phi) -
                    (35 * e6 / 3072) * sin(6 * phi)
                )
        }

        fun utm(zone: Int, south: Boolean, datum: Datum): Projection {
            if (zone !in 1..60) throw ProjectionException("UTM zone $zone")
            return TransverseMercator(
                ellipsoidOf(datum), datum, "UTM zone $zone${if (south) "S" else "N"}",
                0.0, zone * 6.0 - 183.0, 0.9996, 500_000.0, if (south) 10_000_000.0 else 0.0,
            )
        }

        fun ellipsoidOf(datum: Datum) = when (datum) {
            Datum.WGS84 -> Ellipsoid.WGS84
            Datum.NAD83 -> Ellipsoid.GRS80
            Datum.NAD27 -> Ellipsoid.CLARKE_1866
        }

        /** From an EPSG code: geographic, Web Mercator and UTM on NAD27, NAD83 and WGS84. */
        fun fromEpsg(code: Int): Projection = when (code) {
            4326 -> Geographic(Ellipsoid.WGS84, Datum.WGS84)
            4269 -> Geographic(Ellipsoid.GRS80, Datum.NAD83)
            4267 -> Geographic(Ellipsoid.CLARKE_1866, Datum.NAD27)
            3857, 900913, 102100, 102113 -> Mercator(Ellipsoid.WGS84, Datum.WGS84, "Web Mercator", 0.0, 1.0, 0.0, 0.0, sphere = true)
            in 26901..26923 -> utm(code - 26900, false, Datum.NAD83)
            in 26701..26722 -> utm(code - 26700, false, Datum.NAD27)
            in 32601..32660 -> utm(code - 32600, false, Datum.WGS84)
            in 32701..32760 -> utm(code - 32700, true, Datum.WGS84)
            else -> throw ProjectionException("EPSG:$code")
        }

        /** From OGC WKT (version 1, as Esri and GDAL write it, or the main parts of version 2). */
        fun fromWkt(wkt: String): Projection {
            val root = Wkt.parse(wkt)
            val geog = if (root.name in GEOG_NAMES) root else root.child(GEOG_NAMES) ?: throw ProjectionException("No geographic system")
            val datumNode = geog.child(setOf("DATUM", "GEODETICDATUM", "TRF"))
            val spheroid = datumNode?.child(setOf("SPHEROID", "ELLIPSOID")) ?: geog.child(setOf("SPHEROID", "ELLIPSOID"))
            val datumName = (datumNode?.text ?: "") + " " + (geog.text ?: "")
            val datum = datumOf(datumName)
            val ellipsoid = spheroid?.numbers()?.takeIf { it.size >= 2 && it[0] > 6_000_000 }?.let { (a, inv) ->
                Ellipsoid(a, if (inv == 0.0) 0.0 else 1 / inv)
            } ?: ellipsoidOf(datum)
            if (root.name in GEOG_NAMES) return Geographic(ellipsoid, datum)
            if (root.name !in PROJ_NAMES) throw ProjectionException(root.name)
            val method = (root.child(setOf("PROJECTION", "METHOD")) ?: root.child(setOf("CONVERSION"))?.child(setOf("METHOD")))?.text
                ?: throw ProjectionException("No projection")
            val params = HashMap<String, Double>()
            fun collect(node: Wkt.Node) {
                node.children.forEach { child ->
                    if (child.name == "PARAMETER") child.text?.let { k -> child.numbers().firstOrNull()?.let { params[key(k)] = it } }
                    if (child.name == "CONVERSION") collect(child)
                }
            }
            collect(root)
            // The linear unit: the last UNIT directly in the projected system (metres if none).
            val unit = root.children.lastOrNull { it.name in setOf("UNIT", "LENGTHUNIT") }?.numbers()?.firstOrNull() ?: 1.0
            fun p(vararg names: String, default: Double = 0.0) = names.firstNotNullOfOrNull { params[key(it)] } ?: default
            val fe = p("false_easting", "easting_at_false_origin", "easting_at_projection_centre") * unit
            val fn = p("false_northing", "northing_at_false_origin", "northing_at_projection_centre") * unit
            val lon0 = p("central_meridian", "longitude_of_origin", "longitude_of_center", "longitude_of_natural_origin", "longitude_of_false_origin")
            val lat0 = p("latitude_of_origin", "latitude_of_center", "latitude_of_natural_origin", "latitude_of_false_origin")
            val k0 = p("scale_factor", "scale_factor_at_natural_origin", default = 1.0)
            val lat1 = p("standard_parallel_1", "latitude_of_1st_standard_parallel", default = lat0)
            val lat2 = p("standard_parallel_2", "latitude_of_2nd_standard_parallel", default = lat1)
            val label = root.text?.replace('_', ' ')?.trim().orEmpty().ifEmpty { method }
            val proj: Projection = when (key(method)) {
                "transversemercator", "gausskruger", "transversemercatorcomplex" ->
                    TransverseMercator(ellipsoid, datum, label, lat0, lon0, k0, fe, fn)
                "mercator", "mercator1sp", "mercatorvarianta" ->
                    Mercator(ellipsoid, datum, label, lon0, if (params.containsKey(key("standard_parallel_1"))) mercatorScale(ellipsoid, lat1) else k0, fe, fn, sphere = false)
                "mercator2sp", "mercatorvariantb" -> Mercator(ellipsoid, datum, label, lon0, mercatorScale(ellipsoid, lat1), fe, fn, sphere = false)
                "mercatorauxiliarysphere", "popularvisualisationpseudomercator", "popularvisualizationpseudomercator", "pseudomercator" ->
                    Mercator(ellipsoid, datum, label, lon0, 1.0, fe, fn, sphere = true)
                "lambertconformalconic", "lambertconformalconic2sp" -> {
                    // Esri writes one-parallel Lambert with Scale_Factor and the same two parallels.
                    LambertConformalConic(ellipsoid, datum, label, lat1, lat2, lat0, lon0, k0, fe, fn)
                }
                "lambertconformalconic1sp" -> LambertConformalConic(ellipsoid, datum, label, lat0, lat0, lat0, lon0, k0, fe, fn)
                "albers", "albersconicequalarea", "albersequalarea" -> Albers(ellipsoid, datum, label, lat1, lat2, lat0, lon0, fe, fn)
                "equidistantconic" -> EquidistantConic(ellipsoid, datum, label, lat1, lat2, lat0, lon0, fe, fn)
                "equidistantcylindricalellipsoidal" -> EquidistantCylindrical(ellipsoid, datum, label, lat1, lon0, fe, fn, ellipsoidal = true)
                "equidistantcylindrical", "platecarree", "equirectangular" -> EquidistantCylindrical(ellipsoid, datum, label, lat1, lon0, fe, fn, ellipsoidal = false)
                else -> throw ProjectionException(method.replace('_', ' '))
            }
            return if (unit == 1.0) proj else Scaled(proj, 1 / unit)
        }

        private fun mercatorScale(el: Ellipsoid, lat1: Double): Double {
            val p = Math.toRadians(lat1)
            return cos(p) / sqrt(1 - el.e2 * sin(p) * sin(p))
        }

        internal fun datumOf(name: String): Datum {
            val n = name.lowercase().replace(Regex("[^a-z0-9]"), "")
            return when {
                "1927" in n || "nad27" in n || "nas" == n.take(3) -> Datum.NAD27
                "1983" in n || "nad83" in n -> Datum.NAD83
                else -> Datum.WGS84
            }
        }

        private fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

        private val GEOG_NAMES = setOf("GEOGCS", "GEOGCRS", "GEODCRS", "BASEGEOGCRS", "BASEGEODCRS")
        private val PROJ_NAMES = setOf("PROJCS", "PROJCRS")
    }

    /** A projection in feet or other units: worked out in metres, then converted. */
    private class Scaled(private val inner: Projection, private val factor: Double) : Projection(inner.ellipsoid, inner.datum, inner.label) {
        override fun forward(lat: Double, lon: Double): DoubleArray {
            val m = inner.forward(lat, lon)
            return doubleArrayOf(m[0] * factor, m[1] * factor)
        }

        override fun guess(x: Double, y: Double) = inner.inverseGuess(x / factor, y / factor)
        override fun scaleOfUnit() = factor
    }

    /** [guess], for a wrapper. */
    internal fun inverseGuess(x: Double, y: Double) = guess(x, y)
}

/** A small OGC WKT reader: `NAME["text", 1.0, CHILD[...]]`. */
internal object Wkt {
    class Node(val name: String, val text: String?, val values: List<String>, val children: List<Node>) {
        fun child(names: Set<String>): Node? = children.firstOrNull { it.name in names }
        fun numbers(): List<Double> = values.mapNotNull { it.toDoubleOrNull() }
    }

    fun parse(wkt: String): Node {
        var i = 0
        val s = wkt.trim()
        fun space() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun node(depth: Int): Node {
            if (depth > 32) throw ProjectionException("WKT nested too deeply")
            space()
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
            val name = s.substring(start, i).uppercase()
            space()
            if (i >= s.length || (s[i] != '[' && s[i] != '(')) throw ProjectionException("Bad WKT")
            val close = if (s[i] == '[') ']' else ')'
            i++
            var text: String? = null
            val values = ArrayList<String>()
            val children = ArrayList<Node>()
            while (true) {
                space()
                if (i >= s.length) throw ProjectionException("Bad WKT")
                val ch = s[i]
                when {
                    ch == close || ch == ']' || ch == ')' -> { i++; break }
                    ch == ',' -> i++
                    ch == '"' -> {
                        val sb = StringBuilder()
                        i++
                        while (i < s.length) {
                            if (s[i] == '"') {
                                if (i + 1 < s.length && s[i + 1] == '"') { sb.append('"'); i += 2; continue }
                                i++
                                break
                            }
                            sb.append(s[i++])
                        }
                        if (text == null) text = sb.toString() else values.add(sb.toString())
                    }
                    ch.isLetter() -> {
                        val save = i
                        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                        space()
                        if (i < s.length && (s[i] == '[' || s[i] == '(')) {
                            i = save
                            children.add(node(depth + 1))
                        } else {
                            values.add(s.substring(save, i).trim())
                        }
                    }
                    else -> {
                        val st = i
                        while (i < s.length && s[i] != ',' && s[i] != ']' && s[i] != ')') i++
                        values.add(s.substring(st, i).trim())
                    }
                }
            }
            return Node(name, text, values, children)
        }
        return node(0)
    }
}

/**
 * NAD27 to WGS84 and back with the abridged Molodensky formulas and the mean shift for the
 * contiguous US (NIMA TR8350.2: dx -8, dy 160, dz 176 m). Good to about 5-10 m, well inside what
 * a printed map can show.
 */
internal object Nad27 {
    private const val DX = -8.0
    private const val DY = 160.0
    private const val DZ = 176.0

    fun toWgs84(lat: Double, lon: Double) = shift(lat, lon, Ellipsoid.CLARKE_1866, Ellipsoid.WGS84, 1.0)
    fun fromWgs84(lat: Double, lon: Double) = shift(lat, lon, Ellipsoid.WGS84, Ellipsoid.CLARKE_1866, -1.0)

    private fun shift(lat: Double, lon: Double, from: Ellipsoid, to: Ellipsoid, sign: Double): DoubleArray {
        val phi = Math.toRadians(lat)
        val lam = Math.toRadians(lon)
        val a = from.a
        val f = from.f
        val e2 = from.e2
        val da = to.a - from.a
        val df = to.f - from.f
        val dx = DX * sign
        val dy = DY * sign
        val dz = DZ * sign
        val sp = sin(phi)
        val m = a * (1 - e2) / (1 - e2 * sp * sp).pow(1.5)
        val nn = a / sqrt(1 - e2 * sp * sp)
        val dPhi = (-dx * sp * cos(lam) - dy * sp * sin(lam) + dz * cos(phi) + (a * df + f * da) * sin(2 * phi)) / m
        val dLam = (-dx * sin(lam) + dy * cos(lam)) / (nn * cos(phi))
        return doubleArrayOf(lat + Math.toDegrees(dPhi), lon + Math.toDegrees(dLam))
    }
}
