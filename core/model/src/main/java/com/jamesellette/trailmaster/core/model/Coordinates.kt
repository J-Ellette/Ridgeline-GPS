/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How coordinates are shown and copied (Session 18B). */
enum class CoordinateFormat {
    /** 40.01500, -105.27050 */
    DECIMAL,
    /** 40°00′54.0″ N 105°16′13.8″ W */
    DMS,
    /** 13T 476887 4429365 */
    UTM,
    /** 13T DE 76887 29365 */
    MGRS,
}

/** Which north the compass and headings use (Session 18B). */
enum class NorthReference { TRUE, MAGNETIC }

/** A UTM position on the WGS84 ellipsoid. */
data class Utm(val zone: Int, val band: Char, val easting: Double, val northing: Double)

/**
 * Formats a point in each [CoordinateFormat]. UTM uses the Krüger series to the usual
 * millimetre accuracy, with Norway's and Svalbard's zone exceptions; outside 80° S to 84° N
 * (UTM's limits) UTM and MGRS fall back to degrees, minutes and seconds.
 */
object Coordinates {
    fun format(point: GeoPoint, format: CoordinateFormat): String = when (format) {
        CoordinateFormat.DECIMAL -> decimal(point)
        CoordinateFormat.DMS -> dms(point)
        CoordinateFormat.UTM -> utm(point)?.let { u -> "%d%c %d %d".format(Locale.ROOT, u.zone, u.band, floor(u.easting).toLong(), floor(u.northing).toLong()) } ?: dms(point)
        CoordinateFormat.MGRS -> mgrs(point) ?: dms(point)
    }

    fun decimal(point: GeoPoint): String = "%.5f, %.5f".format(Locale.ROOT, point.latitude, point.longitude)

    fun dms(point: GeoPoint): String =
        "${dms(point.latitude, if (point.latitude >= 0) 'N' else 'S', 2)} ${dms(point.longitude, if (point.longitude >= 0) 'E' else 'W', 3)}"

    private fun dms(value: Double, hemisphere: Char, degreeDigits: Int): String {
        // Round to tenths of a second first, so 59.96″ carries into the minutes instead of showing 60.0″.
        val tenths = Math.round(abs(value) * 36000.0)
        val degrees = tenths / 36000
        val minutes = (tenths % 36000) / 600
        val seconds = (tenths % 600) / 10.0
        return "%0${degreeDigits}d°%02d′%04.1f″ %c".format(Locale.ROOT, degrees, minutes, seconds, hemisphere)
    }

    /** The UTM position, or null outside UTM's latitudes (80° S to 84° N). */
    fun utm(point: GeoPoint): Utm? {
        val lat = point.latitude
        val lon = normalise(point.longitude)
        if (lat < -80.0 || lat > 84.0) return null
        var zone = floor((lon + 180.0) / 6.0).toInt() + 1
        if (zone > 60) zone = 60
        // Southwest Norway, and Svalbard's wide zones.
        if (lat >= 56.0 && lat < 64.0 && lon >= 3.0 && lon < 12.0) zone = 32
        if (lat >= 72.0) {
            zone = when {
                lon >= 0.0 && lon < 9.0 -> 31
                lon >= 9.0 && lon < 21.0 -> 33
                lon >= 21.0 && lon < 33.0 -> 35
                lon >= 33.0 && lon < 42.0 -> 37
                else -> zone
            }
        }
        return utmInZone(point, zone)
    }

    /**
     * The UTM position in [zone] even where the point lies in the next zone (Session 20B: grid lines are
     * drawn a little past a zone's edge and clipped there). Null outside UTM's latitudes.
     */
    fun utmInZone(point: GeoPoint, zone: Int): Utm? {
        val lat = point.latitude
        if (lat < -80.0 || lat > 84.0) return null
        val (easting, northing) = transverseMercator(lat, normalise(point.longitude), centralMeridian(zone))
        return Utm(zone, band(lat), easting, if (lat < 0) northing + 10_000_000.0 else northing)
    }

    /** The longitude down the middle of UTM [zone]. */
    fun centralMeridian(zone: Int): Double = (zone - 1) * 6.0 - 180.0 + 3.0

    /**
     * The point at a UTM position (Session 20B): [northern] for the northern hemisphere, where northings
     * start at the equator; in the southern they carry UTM's 10,000 km false northing.
     */
    fun fromUtm(zone: Int, northern: Boolean, easting: Double, northing: Double): GeoPoint {
        require(zone in 1..60) { "UTM zone $zone" }
        val (lat, lon) = inverseTransverseMercator(easting, if (northern) northing else northing - 10_000_000.0, centralMeridian(zone))
        return GeoPoint(lat.coerceIn(-90.0, 90.0), normalise(lon))
    }

    /**
     * The point an MGRS or USNG reference names ("13T DE 76887 29365", "13TDE7629", "13T DE"), at the middle
     * of the square its precision gives (1 m to 100 km); null if it isn't one.
     */
    fun fromMgrs(text: String): GeoPoint? {
        val m = MGRS.matchEntire(text.uppercase().filterNot { it.isWhitespace() }) ?: return null
        val zone = m.groupValues[1].toInt()
        if (zone !in 1..60) return null
        val band = m.groupValues[2][0]
        val digits = m.groupValues[5]
        if (digits.length % 2 != 0) return null
        val precision = digits.length / 2
        val column = COLUMN_SETS[(zone - 1) % 3].indexOf(m.groupValues[3][0])
        if (column < 0) return null
        val rowLetter = ROW_LETTERS.indexOf(m.groupValues[4][0])
        if (rowLetter < 0) return null
        val row = ((rowLetter - if (zone % 2 == 0) 5 else 0) % 20 + 20) % 20
        val unit = 10.0.pow(5 - precision)
        val half = unit / 2
        val inSquareE = if (precision == 0) 0.0 else digits.substring(0, precision).toDouble() * unit
        val inSquareN = if (precision == 0) 0.0 else digits.substring(precision).toDouble() * unit
        val easting = (column + 1) * 100_000.0 + inSquareE + half
        // Row letters repeat every 2,000 km: the band says which repeat it is.
        val bandIndex = BANDS.indexOf(band)
        val bandSouth = -80.0 + bandIndex * 8.0
        val bandBottom = floor(utmNorthingOnMeridian(bandSouth) / 100_000.0) * 100_000.0
        var northing = row * 100_000.0 + inSquareN + half
        while (northing < bandBottom) northing += 2_000_000.0
        val northern = band >= 'N'
        val point = fromUtm(zone, northern, easting, northing)
        // A square that doesn't fall in its band (a typing slip) isn't a place; squares straddle band edges a little.
        val bandNorth = if (band == 'X') 84.0 else bandSouth + 8.0
        return point.takeIf { it.latitude in (bandSouth - BAND_SLACK)..(bandNorth + BAND_SLACK) }
    }

    /** The point a UTM reference names ("13T 476887 4429365", "13 T 476887mE 4429365mN"), or null. */
    fun fromUtmText(text: String): GeoPoint? {
        val m = UTM_TEXT.matchEntire(text.trim().uppercase()) ?: return null
        val zone = m.groupValues[1].toInt()
        if (zone !in 1..60) return null
        val band = m.groupValues[2][0]
        val easting = m.groupValues[3].toDouble()
        val northing = m.groupValues[4].toDouble()
        if (easting !in 100_000.0..900_000.0 || northing !in 0.0..10_000_000.0) return null
        return fromUtm(zone, band >= 'N', easting, northing)
    }

    /** Northing (with any false northing) of [lat] on a zone's central meridian: the band's lowest. */
    private fun utmNorthingOnMeridian(lat: Double): Double {
        val (_, n) = transverseMercator(lat, 0.0, 0.0)
        return if (lat < 0) n + 10_000_000.0 else n
    }

    /** About 55 km: how far a 100 km square may reach past its band. */
    private const val BAND_SLACK = 0.5
    private val MGRS = Regex("""^(\d{1,2})([C-HJ-NP-X])([A-HJ-NP-Z])([A-HJ-NP-V])(\d{0,10})$""")
    private val UTM_TEXT = Regex("""^(\d{1,2})\s*([C-HJ-NP-X])\s+(\d{5,7}(?:\.\d+)?)\s*(?:M?E)?\s+(\d{1,8}(?:\.\d+)?)\s*(?:M?N)?$""")

    /** The MGRS reference to the metre ("13T DE 76887 29365"), or null outside UTM's latitudes. */
    fun mgrs(point: GeoPoint): String? {
        val u = utm(point) ?: return null
        val e = floor(u.easting).toLong()
        val n = floor(u.northing).toLong()
        // Column letters repeat every three zones (A–H, J–R, S–Z; no I or O), row letters every 2,000 km
        // (A–V without I and O), shifted by 5 letters in even zones.
        val set = (u.zone - 1) % 3
        val column = COLUMN_SETS[set][((e / 100_000) - 1).toInt()]
        val rowIndex = ((n / 100_000) % 20).toInt()
        val row = ROW_LETTERS[(rowIndex + if (u.zone % 2 == 0) 5 else 0) % 20]
        return "%d%c %c%c %05d %05d".format(Locale.ROOT, u.zone, u.band, column, row, e % 100_000, n % 100_000)
    }

    private val COLUMN_SETS = listOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")
    private const val ROW_LETTERS = "ABCDEFGHJKLMNPQRSTUV"
    private const val BANDS = "CDEFGHJKLMNPQRSTUVWX"

    private fun band(lat: Double): Char = if (lat >= 72.0) 'X' else BANDS[floor((lat + 80.0) / 8.0).toInt().coerceIn(0, BANDS.length - 1)]

    private fun normalise(lon: Double): Double {
        var l = (lon + 180.0) % 360.0
        if (l < 0) l += 360.0
        return l - 180.0
    }

    /** Easting and northing (before the southern hemisphere's false northing) by Krüger's series on WGS84. */
    private fun transverseMercator(latDeg: Double, lonDeg: Double, centralDeg: Double): Pair<Double, Double> {
        val a = 6_378_137.0
        val f = 1 / 298.257223563
        val k0 = 0.9996
        val n = f / (2 - f)
        val bigA = a / (1 + n) * (1 + n.pow(2) / 4 + n.pow(4) / 64)
        val alpha = doubleArrayOf(
            n / 2 - 2 * n.pow(2) / 3 + 5 * n.pow(3) / 16,
            13 * n.pow(2) / 48 - 3 * n.pow(3) / 5,
            61 * n.pow(3) / 240,
        )
        val phi = Math.toRadians(latDeg)
        val lambda = Math.toRadians(lonDeg - centralDeg)
        val e = sqrt(f * (2 - f))
        val t = kotlin.math.sinh(atanh(sin(phi)) - e * atanh(e * sin(phi)))
        val xiPrime = kotlin.math.atan2(t, cos(lambda))
        val etaPrime = atanh(sin(lambda) / sqrt(1 + t * t))
        var xi = xiPrime
        var eta = etaPrime
        for (j in 1..3) {
            xi += alpha[j - 1] * sin(2 * j * xiPrime) * kotlin.math.cosh(2 * j * etaPrime)
            eta += alpha[j - 1] * cos(2 * j * xiPrime) * kotlin.math.sinh(2 * j * etaPrime)
        }
        return (500_000.0 + k0 * bigA * eta) to (k0 * bigA * xi)
    }

    /** Latitude and longitude from easting and northing (without false northing), Krüger's series on WGS84. */
    private fun inverseTransverseMercator(easting: Double, northing: Double, centralDeg: Double): Pair<Double, Double> {
        val a = 6_378_137.0
        val f = 1 / 298.257223563
        val k0 = 0.9996
        val n = f / (2 - f)
        val bigA = a / (1 + n) * (1 + n.pow(2) / 4 + n.pow(4) / 64)
        val beta = doubleArrayOf(
            n / 2 - 2 * n.pow(2) / 3 + 37 * n.pow(3) / 96,
            n.pow(2) / 48 + n.pow(3) / 15,
            17 * n.pow(3) / 480,
        )
        val delta = doubleArrayOf(
            2 * n - 2 * n.pow(2) / 3 - 2 * n.pow(3),
            7 * n.pow(2) / 3 - 8 * n.pow(3) / 5,
            56 * n.pow(3) / 15,
        )
        val xi = northing / (k0 * bigA)
        val eta = (easting - 500_000.0) / (k0 * bigA)
        var xiPrime = xi
        var etaPrime = eta
        for (j in 1..3) {
            xiPrime -= beta[j - 1] * sin(2 * j * xi) * kotlin.math.cosh(2 * j * eta)
            etaPrime -= beta[j - 1] * cos(2 * j * xi) * kotlin.math.sinh(2 * j * eta)
        }
        val chi = kotlin.math.asin(sin(xiPrime) / kotlin.math.cosh(etaPrime))
        var phi = chi
        for (j in 1..3) phi += delta[j - 1] * sin(2 * j * chi)
        val lambda = kotlin.math.atan2(kotlin.math.sinh(etaPrime), cos(xiPrime))
        return Math.toDegrees(phi) to centralDeg + Math.toDegrees(lambda)
    }

    private fun atanh(x: Double) = 0.5 * kotlin.math.ln((1 + x) / (1 - x))
}
