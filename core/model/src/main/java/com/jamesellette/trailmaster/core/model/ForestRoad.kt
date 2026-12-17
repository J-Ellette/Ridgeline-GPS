/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * A National Forest System road or trail (Session X1), as the Forest Service roads and trails overlay carries it:
 * whether it's a [road] or a trail, its number as the Forest Service records it ([ref], "330", "17N03"; blank if
 * the record has none), its [name], and for roads what it's maintained for ([level], "High-clearance vehicles")
 * and its [surface] ("Gravel"). Who may drive a road (the MVUM) isn't carried: that belongs to the Offroad app.
 */
data class ForestRoad(
    val road: Boolean,
    val ref: String = "",
    val name: String = "",
    val level: String = "",
    val surface: String = "",
)
