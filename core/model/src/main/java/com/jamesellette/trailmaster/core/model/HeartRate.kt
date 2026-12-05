/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import kotlin.math.roundToInt

/**
 * One Heart Rate Measurement (Bluetooth SIG Heart Rate Service, characteristic 0x2A37), as a chest
 * strap or an arm band sends it about once a second.
 */
data class HeartRateMeasurement(
    val bpm: Int,
    /** Null when the strap can't tell; false when it's on but not touching skin (the reading is junk). */
    val skinContact: Boolean?,
    /** Energy expended since the strap's last reset, kJ, when the strap sends it. */
    val energyKj: Int? = null,
    /** Beat-to-beat intervals in this packet, milliseconds. */
    val rrIntervalsMs: List<Int> = emptyList(),
) {
    companion object {
        /**
         * Reads a packet: a flags byte (bit 0: 16-bit rate; bits 1-2: skin contact; bit 3: energy
         * present; bit 4: RR intervals present), then the rate, the energy and the intervals (1/1024 s),
         * all little-endian. Null for a packet too short to hold what its flags say.
         */
        fun parse(bytes: ByteArray): HeartRateMeasurement? {
            if (bytes.isEmpty()) return null
            val flags = bytes[0].toInt() and 0xFF
            var i = 1
            fun u8(): Int? = if (i < bytes.size) (bytes[i++].toInt() and 0xFF) else null
            fun u16(): Int? = if (i + 1 < bytes.size) ((bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)).also { i += 2 } else null
            val bpm = (if (flags and 0x01 != 0) u16() else u8()) ?: return null
            val contact = when ((flags shr 1) and 0x03) {
                0x02 -> false // supported, not detected
                0x03 -> true
                else -> null
            }
            val energy = if (flags and 0x08 != 0) (u16() ?: return null) else null
            val rr = buildList {
                if (flags and 0x10 != 0) while (true) add(((u16() ?: break) * 1000.0 / 1024).roundToInt())
            }
            return HeartRateMeasurement(bpm, contact, energy, rr)
        }
    }
}

/**
 * Heart-rate zones as a share of the user's maximum heart rate (Session 19B), the five-zone scheme
 * most watches use: 1 is 50-60 %, 2 is 60-70 %, 3 is 70-80 %, 4 is 80-90 %, 5 is 90 % and up.
 */
object HeartRateZones {
    /** Lower bound of zones 1 to 5, as a fraction of maximum heart rate. */
    val LOWER = listOf(0.5, 0.6, 0.7, 0.8, 0.9)

    /** 1 to 5, or 0 below zone 1 (resting, warming up). */
    fun zone(bpm: Int, maxHeartRate: Int): Int {
        if (maxHeartRate <= 0 || bpm <= 0) return 0
        val share = bpm.toDouble() / maxHeartRate
        return LOWER.indexOfLast { share >= it } + 1
    }

    /** Each zone's bpm range for [maxHeartRate]: zone 5 ends at the maximum. */
    fun ranges(maxHeartRate: Int): List<IntRange> = LOWER.mapIndexed { i, lo ->
        val from = (lo * maxHeartRate).roundToInt()
        val to = if (i == LOWER.lastIndex) maxHeartRate else (LOWER[i + 1] * maxHeartRate).roundToInt() - 1
        from..to
    }

    /** A rough guide for a user who hasn't measured theirs: 220 minus age. */
    fun estimateMax(age: Int): Int = 220 - age
}

/** How hard the hiking is, in the ACSM's intensity bands (Session 19B). */
enum class Exertion {
    EASY,
    MODERATE,
    HARD,
    VERY_HARD,
    ;

    companion object {
        /**
         * From heart rate as a share of maximum: under 64 % easy, under 77 % moderate, under 96 % hard
         * (ACSM's light, moderate and vigorous bands), and above that very hard.
         */
        fun fromHeartRate(bpm: Int, maxHeartRate: Int): Exertion? {
            if (maxHeartRate <= 0 || bpm <= 0) return null
            val share = bpm.toDouble() / maxHeartRate
            return when {
                share < 0.64 -> EASY
                share < 0.77 -> MODERATE
                share < 0.96 -> HARD
                else -> VERY_HARD
            }
        }

        /** From METs (from the walking equation, with no heart rate): under 3 easy, under 6 moderate, under 9 hard. */
        fun fromMets(mets: Double): Exertion = when {
            mets < 3 -> EASY
            mets < 6 -> MODERATE
            mets < 9 -> HARD
            else -> VERY_HARD
        }
    }
}

/** The Record tab's Physical panel (Session 19B): body numbers for the hike so far. */
data class PhysicalStats(
    val averageHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    /** Estimated, from body weight (null without one). */
    val caloriesKcal: Double? = null,
    /** From the phone's step counter, since the recording began (null without it). */
    val steps: Long? = null,
    /** Steps a minute over the last minute. */
    val cadence: Int? = null,
    /** METs over the last minute of moving, from speed and climb. */
    val mets: Double? = null,
)

/**
 * Adds up a recording's heart rate, calories and steps as it goes (Session 19B): the Physical panel's
 * numbers, and the hike's totals when it's saved.
 */
class PhysicalAccumulator(private val weightKg: Double?) {
    private var hrSum = 0L
    private var hrCount = 0
    private var hrMax = 0
    private var kcal = 0.0
    private var last: TrackPoint? = null
    private var stepBase: Long? = null
    private var stepNow: Long? = null
    private var stepsBefore = 0L

    /** (time ms, steps total) for the cadence window. */
    private val stepWindow = ArrayDeque<Pair<Long, Long>>()

    /** Recent (time ms, METs) of moving stretches. */
    private val metWindow = ArrayDeque<Pair<Long, Double>>()

    var stats = PhysicalStats()
        private set

    /** Continues totals saved before a restart. */
    fun restore(averageHeartRate: Int?, maxHeartRate: Int?, heartRateSamples: Int, caloriesKcal: Double?, steps: Long?) {
        if (averageHeartRate != null && heartRateSamples > 0) {
            hrSum = averageHeartRate.toLong() * heartRateSamples
            hrCount = heartRateSamples
        }
        hrMax = maxHeartRate ?: 0
        kcal = caloriesKcal ?: 0.0
        stepsBefore = steps ?: 0
        publish(System.currentTimeMillis())
    }

    /** A heart-rate reading while recording (not paused). */
    fun heartRate(bpm: Int, atMillis: Long) {
        if (bpm !in 25..250) return
        hrSum += bpm
        hrCount++
        hrMax = maxOf(hrMax, bpm)
        publish(atMillis)
    }

    /** A kept track point: calories and METs for the stretch since the last one in the same segment. */
    fun point(p: TrackPoint) {
        val prev = last
        last = p
        if (prev == null || prev.segment != p.segment) return
        val stretch = Calories.stretch(prev, p) ?: return
        if (weightKg != null && weightKg > 0) kcal += stretch.kcalPerKg * weightKg
        val t = p.timestamp.toEpochMilli()
        metWindow.addLast(t to stretch.mets)
        while (metWindow.isNotEmpty() && metWindow.first().first < t - WINDOW_MS) metWindow.removeFirst()
        publish(t)
    }

    /** The phone's step counter (a total since it booted). */
    fun stepCounter(total: Long, atMillis: Long) {
        val base = stepBase ?: total.also { stepBase = it }
        val prev = stepNow ?: base
        if (total < prev) { // the phone restarted and its counter with it: keep what was counted, go on from here
            stepsBefore += prev - base
            stepBase = total
            stepWindow.clear()
        }
        stepNow = total
        stepWindow.addLast(atMillis to total)
        while (stepWindow.size > 1 && stepWindow.first().first < atMillis - WINDOW_MS) stepWindow.removeFirst()
        publish(atMillis)
    }

    /** Called when paused: the stretch across the pause isn't walking. */
    fun breakStretch() {
        last = null
        metWindow.clear()
        stepWindow.clear()
        // Steps taken while paused don't count: the next reading starts a new base.
        val base = stepBase
        val now = stepNow
        if (base != null && now != null) stepsBefore += now - base
        stepBase = null
        stepNow = null
    }

    /** Heart-rate samples behind the average (saved, so a restart can carry the average on). */
    val heartRateSamples: Int get() = hrCount

    private fun publish(now: Long) {
        val steps = stepNow?.let { now0 -> stepsBefore + now0 - (stepBase ?: now0) } ?: stepsBefore.takeIf { it > 0 }
        val cadence = if (stepWindow.size >= 2) {
            val (t0, s0) = stepWindow.first()
            val (t1, s1) = stepWindow.last()
            if (t1 - t0 >= 20_000) ((s1 - s0) * 60_000.0 / (t1 - t0)).roundToInt() else null
        } else {
            null
        }
        stats = PhysicalStats(
            averageHeartRate = if (hrCount > 0) (hrSum.toDouble() / hrCount).roundToInt() else null,
            maxHeartRate = hrMax.takeIf { it > 0 },
            caloriesKcal = kcal.takeIf { weightKg != null && weightKg > 0 },
            steps = steps,
            cadence = cadence,
            mets = metWindow.takeIf { it.isNotEmpty() && metWindow.last().first >= now - WINDOW_MS }?.map { it.second }?.average(),
        )
    }

    private companion object {
        const val WINDOW_MS = 60_000L
    }
}
