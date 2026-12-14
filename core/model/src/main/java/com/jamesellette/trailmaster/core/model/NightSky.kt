/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * How dark the night sky is (Session M3), estimated from satellite night light (NASA Black Marble) with the
 * light of towns spread over the sky around them. Darkest first, in the order tools/mapbuild/nightsky.py
 * numbers them.
 */
enum class SkyBand(val color: Int) {
    VERY_DARK(0xFF0B1033.toInt()),
    DARK(0xFF26306B.toInt()),
    RURAL(0xFF5B5FA8.toInt()),
    SUBURBAN(0xFFE0A33A.toInt()),
    CITY(0xFFF5E27A.toInt()),
}

/** The lower 48's night sky bands for one year, as tools/mapbuild/nightsky.py writes them. */
class NightSkyGrid private constructor(private val grid: BlockGrid) {
    /** The year of the satellite composite. */
    val year: Int get() = grid.date.year

    /** The band at a place, or null outside the grid or where there's no data. */
    fun band(latitude: Double, longitude: Double): SkyBand? =
        grid.valueAt(latitude, longitude)?.let { SkyBand.entries.getOrNull(it) }

    /** The Night sky overlay's tile [z]/[x]/[y] (ARGB, see [SnowGrid.tile]), or null with nothing to draw. */
    fun tile(z: Int, x: Int, y: Int): IntArray? =
        grid.tile(z, x, y) { v -> SkyBand.entries.getOrNull(v)?.color ?: 0 }

    companion object {
        const val MAGIC = "RNSKY1\n\u0000"

        fun read(data: ByteArray): NightSkyGrid = NightSkyGrid(BlockGrid.read(data, MAGIC))
    }
}
