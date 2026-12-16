/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

/**
 * A federal public access easement across private land (Session D05), as the easements overlay carries it:
 * [agency] ("Forest Service", "BLM"), its [unit], a road or trail [name] if the record has one (never the
 * landowner's), a restriction in plain words ([note], BLM only) and the use it allows ([use], BLM only).
 */
data class AccessEasement(
    val agency: String,
    val unit: String,
    val name: String = "",
    val note: String = "",
    val use: String = "",
)
