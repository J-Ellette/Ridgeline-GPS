/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

enum class PressureReliability { WAITING, BUILDING, READY, STALE, GAP, ALTITUDE_MISSING, ALTITUDE_POOR, ALTITUDE_STALE, ELEVATION_CHANGE }

data class PressureSample(
    val atMillis: Long,
    val stationHpa: Double,
    val seaLevelHpa: Double?,
    val altitudeMeters: Double?,
    val altitudeAccuracy: Float?,
    val altitudeAtMillis: Long?,
)

data class PressureOutlook(
    val status: PressureReliability = PressureReliability.WAITING,
    val samples: List<PressureSample> = emptyList(),
    val latestAtMillis: Long? = null,
    val observationMillis: Long = 0,
    val sampleCount: Int = 0,
    val latestStationHpa: Double? = null,
    val latestSeaLevelHpa: Double? = null,
    val change3hHpa: Double? = null,
    val tendency: PressureTendency? = null,
)
