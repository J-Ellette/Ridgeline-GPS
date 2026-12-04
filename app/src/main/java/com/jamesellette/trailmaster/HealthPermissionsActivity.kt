/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailMasterTheme

/**
 * Why Ridgeline GPS asks for Health Connect permissions (Session 19A), opened from Health Connect's own
 * permission screens. Health Connect won't show our permission request without it. The privacy policy
 * (docs/privacy-policy.md) says the same, at more length.
 */
class HealthPermissionsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            TrailMasterTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .verticalScroll(rememberScrollState())
                            .padding(Spacing.xl),
                        verticalArrangement = Arrangement.spacedBy(Spacing.m),
                    ) {
                        Text(stringResource(R.string.health_rationale_title), style = MaterialTheme.typography.headlineSmall)
                        Section(R.string.health_rationale_what, R.string.health_rationale_what_body)
                        Section(R.string.health_rationale_why, R.string.health_rationale_why_body)
                        Section(R.string.health_rationale_where, R.string.health_rationale_where_body)
                        Text(stringResource(R.string.health_rationale_manage), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { finish() }) { Text(stringResource(R.string.health_rationale_close)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: Int, body: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
}
