/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.jamesellette.trailmaster.core.integration.HikeSend

fun hikeSendTag(providerId: String) = "library:send:$providerId"

/**
 * A recording with an app it's sent to (Session 19B): "View on Strava" once it's there (Strava's brand
 * guidelines ask for exactly that text, bold or underlined or in Strava orange), "Sending" while it
 * goes, and a button to send an older hike or try again after the app turned it down.
 */
@Composable
internal fun HikeSendRow(send: HikeSend, onSend: () -> Unit) {
    val context = LocalContext.current
    val name = stringResource(send.provider.name)
    val tag = Modifier.testTag(hikeSendTag(send.provider.id))
    when (send.state) {
        HikeSend.State.SENT -> send.link?.let { link ->
            TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }, modifier = tag) {
                Text(
                    stringResource(R.string.library_view_on, name),
                    color = BRAND_ORANGE,
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                )
            }
        }
        HikeSend.State.SENDING -> Text(stringResource(R.string.library_sending_to, name), style = MaterialTheme.typography.bodyMedium, modifier = tag)
        HikeSend.State.FAILED -> {
            Text(stringResource(R.string.library_send_failed, name, send.error.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = onSend, modifier = tag) { Text(stringResource(R.string.library_send_again, name)) }
        }
        HikeSend.State.NOT_SENT -> OutlinedButton(onClick = onSend, modifier = tag) { Text(stringResource(R.string.library_send_to, name)) }
    }
}

/** Strava's orange, for its link (brand guidelines). */
private val BRAND_ORANGE = Color(0xFFFC5200)
