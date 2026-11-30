/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.theme

import androidx.compose.ui.unit.dp

/** 4 dp spacing grid. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** Touch targets sized for gloves and moving hands. */
object TouchTarget {
    /** Material minimum; nothing tappable is smaller. */
    val min = 48.dp

    /** Secondary record controls and other frequent actions. */
    val large = 64.dp

    /** The main record button. */
    val primary = 88.dp
}
