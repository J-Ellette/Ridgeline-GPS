/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.locator.HazardNotices
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

const val HAZARD_NOTICES_TAG = "settings:hazard-notices"

@HiltViewModel
class HazardNoticeSettingsViewModel @Inject constructor(val notices: HazardNotices) : ViewModel()

/** Hazard notices on or off (Session 23F): Wishlist trails, and ahead on a followed line. */
@Composable
fun HazardNoticeSettings(viewModel: HazardNoticeSettingsViewModel = hiltViewModel()) {
    val on by viewModel.notices.on.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget.large).padding(horizontal = Spacing.l).testTag(HAZARD_NOTICES_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Spacing.s)) {
            Text(stringResource(R.string.hazard_notices_title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.hazard_notices_summary), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = { turnOn ->
            viewModel.notices.setOn(turnOn)
            if (turnOn && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        })
    }
}
