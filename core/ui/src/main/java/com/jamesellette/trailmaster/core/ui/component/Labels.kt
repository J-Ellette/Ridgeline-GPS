/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

@get:StringRes
val Difficulty.labelRes: Int
    get() = when (this) {
        Difficulty.EASY -> R.string.difficulty_easy
        Difficulty.MODERATE -> R.string.difficulty_moderate
        Difficulty.HARD -> R.string.difficulty_hard
        Difficulty.STRENUOUS -> R.string.difficulty_strenuous
    }

/** 1 to 4, shown as pips so difficulty never relies on colour alone. */
val Difficulty.level: Int get() = ordinal + 1

val difficultyLevels: Int get() = Difficulty.entries.size

val Difficulty.color: Color
    @Composable @ReadOnlyComposable
    get() = when (this) {
        Difficulty.EASY -> TrailTheme.colors.difficultyEasy
        Difficulty.MODERATE -> TrailTheme.colors.difficultyModerate
        Difficulty.HARD -> TrailTheme.colors.difficultyHard
        Difficulty.STRENUOUS -> TrailTheme.colors.difficultyStrenuous
    }

@get:StringRes
val TrailShape.labelRes: Int
    get() = when (this) {
        TrailShape.LOOP -> R.string.shape_loop
        TrailShape.OUT_AND_BACK -> R.string.shape_out_and_back
        TrailShape.POINT_TO_POINT -> R.string.shape_point_to_point
    }

@get:StringRes
val LandManager.labelRes: Int
    get() = when (this) {
        LandManager.NATIONAL_PARK -> R.string.land_national_park
        LandManager.NATIONAL_FOREST -> R.string.land_national_forest
        LandManager.BLM -> R.string.land_blm
        LandManager.STATE_PARK -> R.string.land_state_park
        LandManager.FISH_AND_WILDLIFE -> R.string.land_fish_and_wildlife
        LandManager.LOCAL_PARK -> R.string.land_local_park
        LandManager.PRIVATE -> R.string.land_private
        LandManager.OTHER -> R.string.land_other
        LandManager.UNKNOWN -> R.string.land_unknown
    }
