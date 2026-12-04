/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.R
import com.jamesellette.trailmaster.core.ui.theme.Spacing

const val WELCOME_TAG = "screen:welcome"
const val WELCOME_START_TAG = "welcome:start"

/**
 * First run (Session 18A): what the app does, and that it asks for location, background location and
 * notifications only when a feature needs them, each with its reason.
 */
@Composable
fun WelcomeScreen(onStart: () -> Unit) {
    Surface(Modifier.fillMaxSize().testTag(WELCOME_TAG)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            Spacer(Modifier.padding(top = 24.dp))
            Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.welcome_intro), style = MaterialTheme.typography.bodyLarge)
            listOf(R.string.welcome_point_maps, R.string.welcome_point_plan, R.string.welcome_point_record).forEach {
                Text("• " + stringResource(it), style = MaterialTheme.typography.bodyLarge)
            }
            Text(stringResource(R.string.welcome_permissions), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth().testTag(WELCOME_START_TAG)) { Text(stringResource(R.string.welcome_start)) }
        }
    }
}
