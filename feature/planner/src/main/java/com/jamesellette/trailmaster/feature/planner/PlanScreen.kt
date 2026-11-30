/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.ui.PlaceholderScreen

const val PLAN_SCREEN_TAG = "screen:plan"

@Composable
fun PlanScreen(
    modifier: Modifier = Modifier,
    viewModel: PlanViewModel = hiltViewModel(),
) {
    val count by viewModel.count.collectAsStateWithLifecycle()
    PlaceholderScreen(
        title = stringResource(R.string.plan_title),
        body = pluralStringResource(R.plurals.plan_route_count, count, count),
        testTag = PLAN_SCREEN_TAG,
        modifier = modifier,
    )
}
