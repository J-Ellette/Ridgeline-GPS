package com.jamesellette.trailmaster.feature.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.ui.PlaceholderScreen

const val OFFLINE_SCREEN_TAG = "screen:offline"

@Composable
fun OfflineScreen(
    modifier: Modifier = Modifier,
    viewModel: OfflineViewModel = hiltViewModel(),
) {
    val count by viewModel.count.collectAsStateWithLifecycle()
    PlaceholderScreen(
        title = stringResource(R.string.offline_title),
        body = pluralStringResource(R.plurals.offline_region_count, count, count),
        testTag = OFFLINE_SCREEN_TAG,
        modifier = modifier,
    )
}
