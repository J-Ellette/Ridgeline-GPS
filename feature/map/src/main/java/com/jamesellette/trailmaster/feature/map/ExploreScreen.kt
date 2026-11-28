package com.jamesellette.trailmaster.feature.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.ui.PlaceholderScreen

const val EXPLORE_SCREEN_TAG = "screen:explore"

@Composable
fun ExploreScreen(
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = hiltViewModel(),
) {
    val count by viewModel.count.collectAsStateWithLifecycle()
    PlaceholderScreen(
        title = stringResource(R.string.explore_title),
        body = pluralStringResource(R.plurals.explore_trail_count, count, count),
        testTag = EXPLORE_SCREEN_TAG,
        modifier = modifier,
    )
}
