/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 *
 * The astronomy and constituent maths are ported from ryan-lang/tides (Go), MIT License,
 * Copyright (c) 2023 Ryan Lang, itself after pytides and Schureman's Manual of Harmonic Analysis
 * and Prediction of Tides (US Coast and Geodetic Survey, 1958).
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A reference station's harmonic constants (Session D01): amplitude (m) and Greenwich phase (°) per constituent. */
class TideHarmonics(
    /** Mean sea level above mean lower low water, metres. */
    val z0: Double,
    val constituents: List<String>,
    val amplitudes: DoubleArray,
    val phases: DoubleArray,
)

/**
 * A subordinate station's offsets from its reference station [ref]: minutes added to the high and low tide
 * times, and their heights scaled ([ratio] true) or with feet added.
 */
data class TideOffsets(
    val ref: String,
    val highMinutes: Int,
    val lowMinutes: Int,
    val highHeight: Double,
    val lowHeight: Double,
    val ratio: Boolean,
)

/** A NOAA tide prediction station: a reference station with [harmonics] or a subordinate one with [offsets]. */
class TideStation(
    val id: String,
    val name: String,
    val state: String,
    val point: GeoPoint,
    /** The time zone NOAA's tables for it are in. */
    val zone: String,
    val harmonics: TideHarmonics? = null,
    val offsets: TideOffsets? = null,
) {
    /** "Shelter Cove, CA" */
    val label: String get() = if (state.isBlank()) name.titleCase() else "${name.titleCase()}, $state"

    private fun String.titleCase(): String =
        if (any { it.isLowerCase() }) this else lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
}

/** All the stations from the tide file (tides/v1 on our map host), as of [date]. */
class TideStations(val date: LocalDate, stations: List<TideStation>) {
    val all: List<TideStation> = stations
    private val byId = stations.associateBy { it.id }

    fun byId(id: String): TideStation? = byId[id]

    /** Stations within [maxMeters] of [point], nearest first. */
    fun near(point: GeoPoint, maxMeters: Double, limit: Int = 3): List<Pair<TideStation, Double>> {
        // A quick box first: a degree of latitude is 111 km.
        val dLat = maxMeters / 111_000.0
        return all.asSequence()
            .filter { abs(it.point.latitude - point.latitude) <= dLat }
            .map { it to distanceMeters(point, it.point) }
            .filter { it.second <= maxMeters }
            .sortedBy { it.second }
            .take(limit)
            .toList()
    }
}

/** A high or low tide. */
data class TideExtreme(val time: Instant, val meters: Double, val high: Boolean) {
    val feet: Double get() = meters * Tides.FEET_PER_METER
}

/** A stretch of time with the tide below a height. */
data class TideWindow(val start: Instant, val end: Instant) {
    val duration: Duration get() = Duration.between(start, end)
}

/** The tide at one station over a span of time, above mean lower low water. */
interface TideCurve {
    val from: Instant
    val to: Instant
    fun metersAt(t: Instant): Double

    /** Highs and lows from [from] to [to]. */
    fun extremes(): List<TideExtreme>
}

/** Working out tides from the stations' constants, with no connection (Session D01). */
object Tides {
    const val FEET_PER_METER = 3.28084

    /** Highs and lows just outside the span are needed to draw it, so a curve is worked out over this much more. */
    private val MARGIN: Duration = Duration.ofHours(26)

    /** The tide at [station] from [from] to [to]; null if its reference station isn't in [stations]. */
    fun curve(stations: TideStations, station: TideStation, from: Instant, to: Instant): TideCurve? {
        station.harmonics?.let { return HarmonicCurve(it, from, to) }
        val o = station.offsets ?: return null
        val ref = stations.byId(o.ref)?.harmonics ?: return null
        val refExtremes = HarmonicCurve(ref, from.minus(MARGIN), to.plus(MARGIN)).extremes()
        val moved = refExtremes.map { e ->
            val minutes = if (e.high) o.highMinutes else o.lowMinutes
            val factor = if (e.high) o.highHeight else o.lowHeight
            val meters = if (o.ratio) e.meters * factor else e.meters + factor / FEET_PER_METER
            TideExtreme(e.time.plusSeconds(minutes * 60L), meters, e.high)
        }.sortedBy { it.time }
        return SubordinateCurve(moved, from, to)
    }

    /**
     * When the tide is below [meters] between [from] and [to], to the minute; a window already open at [from]
     * starts there and one still open at [to] ends there.
     */
    fun below(curve: TideCurve, meters: Double, from: Instant = curve.from, to: Instant = curve.to): List<TideWindow> {
        val step = 300L
        val out = mutableListOf<TideWindow>()
        var t = from
        var under = curve.metersAt(t) < meters
        var start: Instant? = if (under) t else null
        while (t < to) {
            val next = minOf(t.plusSeconds(step), to)
            val nowUnder = curve.metersAt(next) < meters
            if (nowUnder != under) {
                val cross = crossing(curve, meters, t, next)
                if (nowUnder) start = cross else start?.let { out += TideWindow(it, cross) }
                under = nowUnder
            }
            t = next
        }
        if (under) start?.let { if (it < to) out += TideWindow(it, to) }
        return out
    }

    private fun crossing(curve: TideCurve, meters: Double, a0: Instant, b0: Instant): Instant {
        var a = a0
        var b = b0
        val aUnder = curve.metersAt(a) < meters
        while (Duration.between(a, b).seconds > 30) {
            val m = a.plusSeconds(Duration.between(a, b).seconds / 2)
            if ((curve.metersAt(m) < meters) == aUnder) a = m else b = m
        }
        return a.plusSeconds(Duration.between(a, b).seconds / 2)
    }
}

/** A reference station's tide from its constants. V0, u and f are taken at the span's start: they barely move in days. */
private class HarmonicCurve(h: TideHarmonics, override val from: Instant, override val to: Instant) : TideCurve {
    private val z0 = h.z0
    private val amp: DoubleArray
    private val speed: DoubleArray // radians per hour
    private val phase0: DoubleArray // radians at [from]

    init {
        val astro = Astro(from)
        val amps = ArrayList<Double>()
        val speeds = ArrayList<Double>()
        val phases = ArrayList<Double>()
        h.constituents.forEachIndexed { i, name ->
            val c = Constituents.byName[name] ?: return@forEachIndexed
            val a = h.amplitudes.getOrElse(i) { 0.0 }
            if (a == 0.0) return@forEachIndexed
            amps += a * c.f(astro)
            speeds += Math.toRadians(c.speed(astro))
            phases += Math.toRadians(c.value(astro) + mod360(c.u(astro)) - h.phases[i])
        }
        amp = amps.toDoubleArray()
        speed = speeds.toDoubleArray()
        phase0 = phases.toDoubleArray()
    }

    private fun hours(t: Instant) = Duration.between(from, t).toMillis() / 3_600_000.0

    override fun metersAt(t: Instant): Double {
        val x = hours(t)
        var sum = z0
        for (i in amp.indices) sum += amp[i] * cos(speed[i] * x + phase0[i])
        return sum
    }

    private fun slopeAt(x: Double): Double {
        var sum = 0.0
        for (i in amp.indices) sum -= amp[i] * speed[i] * sin(speed[i] * x + phase0[i])
        return sum
    }

    override fun extremes(): List<TideExtreme> {
        val out = mutableListOf<TideExtreme>()
        val end = hours(to)
        val step = 0.1
        var x = 0.0
        var s = slopeAt(x)
        while (x < end) {
            val nx = minOf(x + step, end)
            val ns = slopeAt(nx)
            if (s > 0 && ns <= 0 || s < 0 && ns >= 0) {
                // Where the slope crosses zero, by halving to about a second.
                var a = x
                var b = nx
                val aRising = s > 0
                while (b - a > 1.0 / 3600) {
                    val m = (a + b) / 2
                    if ((slopeAt(m) > 0) == aRising) a = m else b = m
                }
                val at = from.plusMillis(((a + b) / 2 * 3_600_000).toLong())
                if (at >= from && at <= to) out += TideExtreme(at, metersAt(at), high = aRising)
            }
            x = nx
            s = ns
        }
        return out
    }
}

/** A subordinate station's tide: its own highs and lows, joined by half cosine curves as NOAA does. */
private class SubordinateCurve(private val all: List<TideExtreme>, override val from: Instant, override val to: Instant) : TideCurve {
    override fun metersAt(t: Instant): Double {
        val i = all.indexOfLast { it.time <= t }
        if (i < 0) return all.firstOrNull()?.meters ?: 0.0
        val a = all[i]
        val b = all.getOrNull(i + 1) ?: return a.meters
        val f = Duration.between(a.time, t).toMillis().toDouble() / Duration.between(a.time, b.time).toMillis().coerceAtLeast(1)
        return a.meters + (b.meters - a.meters) * (1 - cos(PI * f)) / 2
    }

    override fun extremes(): List<TideExtreme> = all.filter { it.time >= from && it.time <= to }
}

private fun mod360(a: Double): Double = ((a % 360) + 360) % 360

/** The astronomical arguments at a moment, in degrees and degrees per hour (Schureman's s, h, p, N, p1...). */
private class Astro(t: Instant) {
    private val jd = t.toEpochMilli() / 86_400_000.0 + 2_440_587.5
    private val centuries = (jd - 2_451_545.0) / 36_525

    private fun value(c: DoubleArray) = mod360(poly(c, centuries))
    private fun speed(c: DoubleArray) = dpoly(c, centuries) / (24 * 365.25 * 100)

    val s = value(LUNAR_LONGITUDE)
    val h = value(SOLAR_LONGITUDE)
    val p = value(LUNAR_PERIGEE)
    val n = value(LUNAR_NODE)
    val pp = value(SOLAR_PERIGEE)
    val omega = value(OBLIQUITY)
    val i = LUNAR_INCLINATION

    /** T + h - s, and the rest of the Doodson arguments, with their speeds. */
    val values: DoubleArray
    val speeds: DoubleArray

    init {
        val hour = (jd - floor(jd)) * 360.0
        values = doubleArrayOf(hour + h - s, s, h, p, n, pp, 90.0)
        speeds = doubleArrayOf(
            15.0 + speed(SOLAR_LONGITUDE) - speed(LUNAR_LONGITUDE), speed(LUNAR_LONGITUDE), speed(SOLAR_LONGITUDE),
            speed(LUNAR_PERIGEE), speed(LUNAR_NODE), speed(SOLAR_PERIGEE), 0.0,
        )
    }

    private val nR = Math.toRadians(n)
    private val iR = Math.toRadians(i)
    private val omegaR = Math.toRadians(omega)

    /** I: the inclination of the moon's orbit to the equator. */
    val inclination: Double = mod360(Math.toDegrees(acos(cos(iR) * cos(omegaR) - sin(iR) * sin(omegaR) * cos(nR))))

    private val e1 = atan(cos(0.5 * (omegaR - iR)) / cos(0.5 * (omegaR + iR)) * tan(0.5 * nR)) - 0.5 * nR
    private val e2 = atan(sin(0.5 * (omegaR - iR)) / sin(0.5 * (omegaR + iR)) * tan(0.5 * nR)) - 0.5 * nR

    /** ξ */
    val xi: Double = mod360(-(e1 + e2) * 180 / PI)

    /** ν */
    val nu: Double = mod360((e1 - e2) * 180 / PI)

    /** ν′ (Schureman 224) */
    val nup: Double = mod360(
        Math.toDegrees(atan(sin(2 * rad(inclination)) * sin(rad(nu)) / (sin(2 * rad(inclination)) * cos(rad(nu)) + 0.3347))),
    )

    /** ν″ (Schureman 232) */
    val nupp: Double = mod360(
        Math.toDegrees(
            0.5 * atan(
                sin(rad(inclination)).pow(2) * sin(2 * rad(nu)) / (sin(rad(inclination)).pow(2) * cos(2 * rad(nu)) + 0.0727),
            ),
        ),
    )

    /** P = p - ξ */
    val bigP: Double = p - xi

    companion object {
        fun rad(d: Double) = Math.toRadians(d)

        private fun poly(c: DoubleArray, x: Double): Double {
            var r = 0.0
            for (k in c.indices.reversed()) r = r * x + c[k]
            return r
        }

        private fun dpoly(c: DoubleArray, x: Double): Double {
            if (c.size == 1) return 0.0
            var r = 0.0
            for (k in c.indices.reversed()) if (k > 0) r = r * x + k * c[k]
            return r
        }

        private fun sexagesimal(d: Double, m: Double, s: Double) = d + m / 60 + s / 3600

        val LUNAR_INCLINATION = 5.145
        val SOLAR_PERIGEE = doubleArrayOf(280.46645 - 357.5291, 36000.76932 - 35999.0503, 0.0003032 + 0.0001559, 0.00000048)
        val SOLAR_LONGITUDE = doubleArrayOf(280.46645, 36000.76983, 0.0003032)
        val LUNAR_LONGITUDE = doubleArrayOf(218.3164591, 481267.88134236, -0.0013268, 1 / 538841.0 - 1 / 65194000.0)
        val LUNAR_NODE = doubleArrayOf(125.044555, -1934.1361849, 0.0020762, 1 / 467410.0, -1 / 60616000.0)
        val LUNAR_PERIGEE = doubleArrayOf(83.353243, 4069.0137111, -0.0103238, -1 / 80053.0, 1 / 18999000.0)

        /** Meeus 22.3 in U = T/100, rescaled for T. */
        val OBLIQUITY: DoubleArray = listOf(
            sexagesimal(23.0, 26.0, 21.448), sexagesimal(0.0, 0.0, -4680.93), sexagesimal(0.0, 0.0, -1.55),
            sexagesimal(0.0, 0.0, 1999.25), sexagesimal(0.0, 0.0, -51.38), sexagesimal(0.0, 0.0, -249.67),
            sexagesimal(0.0, 0.0, -39.05), sexagesimal(0.0, 0.0, 7.12), sexagesimal(0.0, 0.0, 27.87),
            sexagesimal(0.0, 0.0, 5.79), sexagesimal(0.0, 0.0, 2.45),
        ).mapIndexed { k, v -> v * 1e-2.pow(k) }.toDoubleArray()
    }
}

/** A tidal constituent: its argument (V), speed, and node corrections u (degrees) and f (a factor). */
private interface Constituent {
    fun value(a: Astro): Double
    fun speed(a: Astro): Double
    fun u(a: Astro): Double
    fun f(a: Astro): Double
}

private class Basic(
    private val coefficients: DoubleArray,
    private val uOf: (Astro) -> Double,
    private val fOf: (Astro) -> Double,
) : Constituent {
    override fun value(a: Astro) = coefficients.indices.sumOf { coefficients[it] * a.values[it] }
    override fun speed(a: Astro) = coefficients.indices.sumOf { coefficients[it] * a.speeds[it] }
    override fun u(a: Astro) = uOf(a)
    override fun f(a: Astro) = fOf(a)
}

private class Compound(private val members: List<Pair<Constituent, Int>>) : Constituent {
    override fun value(a: Astro) = members.sumOf { (c, k) -> c.value(a) * k }
    override fun speed(a: Astro) = members.sumOf { (c, k) -> c.speed(a) * k }
    override fun u(a: Astro) = members.sumOf { (c, k) -> c.u(a) * k }
    override fun f(a: Astro) = members.fold(1.0) { acc, (c, k) -> acc * c.f(a).pow(abs(k)) }
}

/** NOAA's 37 constituents (Schureman, Table 2 and the node factor equations). */
private object Constituents {
    private fun r(d: Double) = Math.toRadians(d)
    private fun Astro.om() = r(omega)
    private fun Astro.ii() = r(i)
    private fun Astro.bigI() = r(inclination)

    private val uZero: (Astro) -> Double = { 0.0 }
    private val fUnity: (Astro) -> Double = { 1.0 }

    private val fMm: (Astro) -> Double = { a ->
        val mean = (2 / 3.0 - sin(a.om()).pow(2)) * (1 - 1.5 * sin(a.ii()).pow(2))
        (2 / 3.0 - sin(a.bigI()).pow(2)) / mean
    }
    private val fMf: (Astro) -> Double = { a ->
        val mean = sin(a.om()).pow(2) * cos(0.5 * a.ii()).pow(4)
        sin(a.bigI()).pow(2) / mean
    }
    private val fO1: (Astro) -> Double = { a ->
        val mean = sin(a.om()) * cos(0.5 * a.om()).pow(2) * cos(0.5 * a.ii()).pow(4)
        sin(a.bigI()) * cos(0.5 * a.bigI()).pow(2) / mean
    }
    private val fJ1: (Astro) -> Double = { a ->
        val mean = sin(2 * a.om()) * (1 - 1.5 * sin(a.ii()).pow(2))
        sin(2 * a.bigI()) / mean
    }
    private val fOO1: (Astro) -> Double = { a ->
        val mean = sin(a.om()) * sin(0.5 * a.om()).pow(2) * cos(0.5 * a.ii()).pow(4)
        sin(a.bigI()) * sin(0.5 * a.bigI()).pow(2) / mean
    }
    private val fM2: (Astro) -> Double = { a ->
        val mean = cos(0.5 * a.om()).pow(4) * cos(0.5 * a.ii()).pow(4)
        cos(0.5 * a.bigI()).pow(4) / mean
    }
    private val fK1: (Astro) -> Double = { a ->
        val nu = r(a.nu)
        val mean = 0.5023 * sin(2 * a.om()) * (1 - 1.5 * sin(a.ii()).pow(2)) + 0.1681
        sqrt(0.2523 * sin(2 * a.bigI()).pow(2) + 0.1689 * sin(2 * a.bigI()) * cos(nu) + 0.0283) / mean
    }
    private val fL2: (Astro) -> Double = { a ->
        val p = r(a.bigP)
        val i = a.bigI()
        fM2(a) * sqrt(1 - 12 * tan(0.5 * i).pow(2) * cos(2 * p) + 36 * tan(0.5 * i).pow(4))
    }
    private val fK2: (Astro) -> Double = { a ->
        val nu = r(a.nu)
        val mean = 0.5023 * sin(a.om()).pow(2) * (1 - 1.5 * sin(a.ii()).pow(2)) + 0.0365
        sqrt(0.2523 * sin(a.bigI()).pow(4) + 0.0367 * sin(a.bigI()).pow(2) * cos(2 * nu) + 0.0013) / mean
    }
    private val fM1: (Astro) -> Double = { a ->
        val p = r(a.bigP)
        val i = a.bigI()
        fO1(a) * sqrt(0.25 + 1.5 * cos(i) * cos(2 * p) * cos(0.5 * i).pow(-0.5) + 2.25 * cos(i).pow(2) * cos(0.5 * i).pow(-4))
    }

    private val uMf: (Astro) -> Double = { a -> -2.0 * a.xi }
    private val uO1: (Astro) -> Double = { a -> 2.0 * a.xi - a.nu }
    private val uJ1: (Astro) -> Double = { a -> -a.nu }
    private val uOO1: (Astro) -> Double = { a -> -2.0 * a.xi - a.nu }
    private val uM2: (Astro) -> Double = { a -> 2.0 * a.xi - 2.0 * a.nu }
    private val uK1: (Astro) -> Double = { a -> -a.nup }
    private val uL2: (Astro) -> Double = { a ->
        val i = a.bigI()
        val p = r(a.bigP)
        val rr = Math.toDegrees(atan(sin(2 * p) / ((1 / 6.0) * tan(0.5 * i).pow(-2) - cos(2 * p))))
        2.0 * a.xi - 2.0 * a.nu - rr
    }
    private val uK2: (Astro) -> Double = { a -> -2.0 * a.nupp }
    private val uM1: (Astro) -> Double = { a ->
        val i = a.bigI()
        val p = r(a.bigP)
        val q = Math.toDegrees(atan((5 * cos(i) - 1) / (7 * cos(i) + 1) * tan(p)))
        a.xi - a.nu + q
    }

    private fun b(vararg c: Int, u: (Astro) -> Double = uZero, f: (Astro) -> Double = fUnity) =
        Basic(c.map { it.toDouble() }.toDoubleArray(), u, f)

    private val SA = b(0, 0, 1, 0, 0, 0, 0)
    private val SSA = b(0, 0, 2, 0, 0, 0, 0)
    private val MM = b(0, 1, 0, -1, 0, 0, 0, f = fMm)
    private val MF = b(0, 2, 0, 0, 0, 0, 0, u = uMf, f = fMf)
    private val Q1 = b(1, -2, 0, 1, 0, 0, 1, u = uO1, f = fO1)
    private val O1 = b(1, -1, 0, 0, 0, 0, 1, u = uO1, f = fO1)
    private val K1 = b(1, 1, 0, 0, 0, 0, -1, u = uK1, f = fK1)
    private val J1 = b(1, 2, 0, -1, 0, 0, -1, u = uJ1, f = fJ1)
    private val M1 = b(1, 0, 0, 0, 0, 0, 1, u = uM1, f = fM1)
    private val P1 = b(1, 1, -2, 0, 0, 0, 1)
    private val S1 = b(1, 1, -1, 0, 0, 0, 0)
    private val OO1 = b(1, 3, 0, 0, 0, 0, -1, u = uOO1, f = fOO1)
    private val N2_2 = b(2, -2, 0, 2, 0, 0, 0, u = uM2, f = fM2)
    private val N2 = b(2, -1, 0, 1, 0, 0, 0, u = uM2, f = fM2)
    private val NU2 = b(2, -1, 2, -1, 0, 0, 0, u = uM2, f = fM2)
    private val M2 = b(2, 0, 0, 0, 0, 0, 0, u = uM2, f = fM2)
    private val LAM2 = b(2, 1, -2, 1, 0, 0, 2, u = uM2, f = fM2)
    private val L2 = b(2, 1, 0, -1, 0, 0, 2, u = uL2, f = fL2)
    private val T2 = b(2, 2, -3, 0, 0, 1, 0)
    private val S2 = b(2, 2, -2, 0, 0, 0, 0)
    private val R2 = b(2, 2, -1, 0, 0, -1, 2)
    private val K2 = b(2, 2, 0, 0, 0, 0, 0, u = uK2, f = fK2)
    private val M3 = b(3, 0, 0, 0, 0, 0, 0, u = { a -> 1.5 * uM2(a) }, f = { a -> fM2(a).pow(1.5) })

    private fun c(vararg m: Pair<Constituent, Int>) = Compound(m.toList())

    val byName: Map<String, Constituent> = mapOf(
        "SA" to SA, "SSA" to SSA, "MM" to MM, "MF" to MF,
        "Q1" to Q1, "O1" to O1, "K1" to K1, "J1" to J1, "M1" to M1, "P1" to P1, "S1" to S1, "OO1" to OO1,
        "2N2" to N2_2, "N2" to N2, "NU2" to NU2, "M2" to M2, "LAM2" to LAM2, "L2" to L2, "T2" to T2, "S2" to S2,
        "R2" to R2, "K2" to K2, "M3" to M3,
        "MSF" to c(S2 to 1, M2 to -1),
        "2Q1" to c(N2 to 1, J1 to -1),
        "RHO" to c(NU2 to 1, K1 to -1),
        "MU2" to c(M2 to 2, S2 to -1),
        "2SM2" to c(S2 to 2, M2 to -1),
        "2MK3" to c(M2 to 1, O1 to 1),
        "MK3" to c(M2 to 1, K1 to 1),
        "MN4" to c(M2 to 1, N2 to 1),
        "M4" to c(M2 to 2),
        "MS4" to c(M2 to 1, S2 to 1),
        "S4" to c(S2 to 2),
        "M6" to c(M2 to 3),
        "S6" to c(S2 to 3),
        "M8" to c(M2 to 4),
    )
}
