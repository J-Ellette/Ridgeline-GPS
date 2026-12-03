/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.feature.map.R as MapR

const val SWITCHING_GUIDE_TAG = "screen:switchingGuide"

/** How to bring routes and hikes from other apps: each one exports files, no account linking needed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwitchingGuideScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val apps = listOf(
        R.string.switch_alltrails to R.string.switch_alltrails_steps,
        R.string.switch_gaia to R.string.switch_gaia_steps,
        R.string.switch_komoot to R.string.switch_komoot_steps,
        R.string.switch_wikiloc to R.string.switch_wikiloc_steps,
        R.string.switch_onx to R.string.switch_onx_steps,
        R.string.switch_caltopo to R.string.switch_caltopo_steps,
        R.string.switch_osmand to R.string.switch_osmand_steps,
        R.string.switch_outdooractive to R.string.switch_outdooractive_steps,
        R.string.switch_strava to R.string.switch_strava_steps,
        R.string.switch_google_earth to R.string.switch_google_earth_steps,
    )
    Scaffold(
        modifier = modifier.testTag(SWITCHING_GUIDE_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.switch_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text(stringResource(R.string.switch_intro), style = MaterialTheme.typography.bodyLarge)
            apps.forEach { (name, steps) ->
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(stringResource(name), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(steps), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(stringResource(R.string.switch_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
