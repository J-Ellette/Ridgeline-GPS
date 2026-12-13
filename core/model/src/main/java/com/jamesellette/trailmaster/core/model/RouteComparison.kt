/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration

/**
 * One route or trail in a comparison (Session 23H). Figures are null until worked out (the profile is
 * measured on the phone) or when they can't be known, like a trail's scrambles before it's followed.
 */
data class CompareItem(
    val ref: ItemRef,
    val name: String,
    val line: List<GeoPoint>,
    val lengthMeters: Double,
    val ascentMeters: Double,
    val descentMeters: Double,
    val profile: ElevationProfile? = null,
    val steepestPercent: Double? = null,
    val movingTime: Duration? = null,
    val scrambleMeters: Double? = null,
    val difficulty: Difficulty? = null,
    val water: Int? = null,
    val camps: Int? = null,
    /** Lines of the conditions summary that warn (23F), and the summary itself for the details. */
    val warnings: Int? = null,
    val summary: List<SummaryLine> = emptyList(),
    /** Share of the line with downloaded maps, 0..1. */
    val downloaded: Double? = null,
)

/** The rows of the comparison table, in order. */
enum class CompareRow { DISTANCE, CLIMB, DESCENT, STEEPEST, TIME, SCRAMBLES, DIFFICULTY, WATER, CAMPS, CONDITIONS, DOWNLOADED }

/** Which value in each row is best, to mark it: the easier, the better supplied, the better prepared. */
object RouteComparison {
    const val MIN_ITEMS = 2
    const val MAX_ITEMS = 4

    /** The value an item has in [row], as a number where lower or higher is better (see [higherIsBetter]). */
    fun value(row: CompareRow, item: CompareItem): Double? = when (row) {
        CompareRow.DISTANCE -> item.lengthMeters
        CompareRow.CLIMB -> item.ascentMeters
        CompareRow.DESCENT -> item.descentMeters
        CompareRow.STEEPEST -> item.steepestPercent
        CompareRow.TIME -> item.movingTime?.seconds?.toDouble()
        CompareRow.SCRAMBLES -> item.scrambleMeters
        CompareRow.DIFFICULTY -> item.difficulty?.ordinal?.toDouble()
        CompareRow.WATER -> item.water?.toDouble()
        CompareRow.CAMPS -> item.camps?.toDouble()
        CompareRow.CONDITIONS -> item.warnings?.toDouble()
        CompareRow.DOWNLOADED -> item.downloaded
    }

    fun higherIsBetter(row: CompareRow): Boolean = row == CompareRow.WATER || row == CompareRow.CAMPS || row == CompareRow.DOWNLOADED

    /**
     * The indexes of [items] with the best value in [row]. Nothing is marked while fewer than two items have
     * a value, or when they're all the same (within a small tolerance, so 4.01 and 4.02 miles tie).
     */
    fun best(row: CompareRow, items: List<CompareItem>): Set<Int> {
        val values = items.mapIndexedNotNull { i, item -> value(row, item)?.let { i to it } }
        if (values.size < 2) return emptySet()
        val tolerance = tolerance(row)
        val target = if (higherIsBetter(row)) values.maxOf { it.second } else values.minOf { it.second }
        val winners = values.filter { kotlin.math.abs(it.second - target) <= tolerance }.map { it.first }.toSet()
        return if (winners.size == values.size) emptySet() else winners
    }

    private fun tolerance(row: CompareRow): Double = when (row) {
        CompareRow.DISTANCE -> 50.0
        CompareRow.CLIMB, CompareRow.DESCENT -> 5.0
        CompareRow.STEEPEST -> 0.5
        CompareRow.TIME -> 60.0
        CompareRow.SCRAMBLES -> 10.0
        CompareRow.DOWNLOADED -> 0.005
        else -> 0.0
    }

    /** Whether a conditions summary line warns: what 23F's card shows in red. */
    fun warns(line: SummaryLine): Boolean = when (line) {
        is SummaryLine.Closures, is SummaryLine.Reported, is SummaryLine.Snow, is SummaryLine.WeatherAlerts, is SummaryLine.ParkWarnings -> true
        is SummaryLine.SnowAlong -> line.snow.snowMeters >= SnowAlong.SNOW_BAD_METERS
        is SummaryLine.Water -> line.dry.isNotEmpty()
        is SummaryLine.Fire -> line.distanceMeters <= RouteConditions.FIRE_WARN_METERS
        else -> false
    }
}
