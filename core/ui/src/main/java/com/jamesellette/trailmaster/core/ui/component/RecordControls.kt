/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

/**
 * Record buttons sized for one-handed use with gloves: an 88 dp main button (start / pause /
 * resume) at the bottom centre, in the thumb zone, and a 64 dp stop button off to the side so it
 * isn't hit by accident. [status] is null when nothing is being recorded.
 */
@Composable
fun RecordControls(
    status: RecordingStatus?,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = status == RecordingStatus.RECORDING || status == RecordingStatus.PAUSED
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(Spacing.l),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Equal-width side slots keep the main button centred whether or not stop is shown.
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (active) {
                val stopLabel = stringResource(R.string.record_stop)
                OutlinedIconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .size(TouchTarget.large)
                        .semantics { contentDescription = stopLabel },
                    shape = CircleShape,
                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(28.dp))
                }
            }
        }
        Spacer(Modifier.size(Spacing.xl))

        val (icon, label, action) = when (status) {
            RecordingStatus.RECORDING -> Triple(R.drawable.ic_pause, R.string.record_pause, onPause)
            RecordingStatus.PAUSED -> Triple(R.drawable.ic_play, R.string.record_resume, onResume)
            RecordingStatus.FINISHED, null -> Triple(R.drawable.ic_record, R.string.record_start, onStart)
        }
        val mainLabel = stringResource(label)
        FilledIconButton(
            onClick = action,
            modifier = Modifier
                .size(TouchTarget.primary)
                .semantics { contentDescription = mainLabel },
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = TrailTheme.colors.recording,
                contentColor = TrailTheme.colors.onRecording,
            ),
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(40.dp))
        }

        Spacer(Modifier.size(Spacing.xl))
        Box(Modifier.weight(1f))
    }
}
