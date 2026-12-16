/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.WikiSummary
import com.jamesellette.trailmaster.core.ui.R

const val WIKI_SUMMARY_TAG = "wiki:summary"

/**
 * The opening of a Wikipedia article (Session D06), saved with the trail files so it shows offline. The
 * text is CC BY-SA 4.0, so the article, the licence and a link always show with it; the link needs a
 * connection.
 */
@Composable
fun WikiSummaryBlock(summary: WikiSummary, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Column(modifier.testTag(WIKI_SUMMARY_TAG), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(summary.text, style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(R.string.wiki_credit, summary.title),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { runCatching { uriHandler.openUri(summary.url) } }) {
            Text(stringResource(R.string.wiki_read_more))
        }
    }
}
