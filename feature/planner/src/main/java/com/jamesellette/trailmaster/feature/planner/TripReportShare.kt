/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.SharedReport
import com.jamesellette.trailmaster.core.model.HikePhoto
import com.jamesellette.trailmaster.core.model.TripReports
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import com.jamesellette.trailmaster.feature.map.shareFile
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

const val REPORT_PICTURE_TAG = "report:picture"
const val REPORT_LINK_TAG = "report:link"
const val REPORT_PAGE_TAG = "report:page"
const val REPORT_PUBLISH_TAG = "report:publish"
const val REPORT_SHARED_TAG = "report:shared"

/** How to share a trip report (Session W2): a picture, a free link, or a Pro page with photos. */
@Composable
internal fun TripReportDialog(viewModel: HikeStoryViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed = stringResource(R.string.story_failed)
    var withPhotos by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    if (withPhotos) {
        PublishDialog(viewModel, pro, state.photos, onDone = { withPhotos = false; onDismiss() }, onBack = { withPhotos = false })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.report_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                ReportOption(R.string.report_picture, R.string.report_picture_body, REPORT_PICTURE_TAG, enabled = !busy) {
                    busy = true
                    scope.launch {
                        val file = runCatching { viewModel.tripReport() }.getOrNull()
                        busy = false
                        if (file == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() else { shareFile(context, file, "image/png"); onDismiss() }
                    }
                }
                ReportOption(R.string.report_link, R.string.report_link_body, REPORT_LINK_TAG, enabled = !busy) {
                    busy = true
                    scope.launch {
                        val link = runCatching { viewModel.freeLink() }.getOrNull()
                        busy = false
                        if (link == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() else { shareText(context, viewModel.title(), link); onDismiss() }
                    }
                }
                ReportOption(
                    R.string.report_page, if (pro) R.string.report_page_body else R.string.report_page_body_free, REPORT_PAGE_TAG, enabled = !busy,
                ) { withPhotos = true }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp).align(Alignment.CenterHorizontally))
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_cancel)) } },
    )
}

@Composable
private fun ReportOption(title: Int, body: Int, tag: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(Spacing.m).testTag(tag),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Choose up to ten photos and whether they keep their places, then store the page and share its link. */
@Composable
private fun PublishDialog(viewModel: HikeStoryViewModel, pro: Boolean, photos: List<HikePhoto>, onDone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = remember { mutableStateListOf<Long>().apply { addAll(photos.take(TripReports.MAX_PHOTOS).map { it.id }) } }
    var keep by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onBack() },
        title = { Text(stringResource(R.string.report_page)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                when {
                    !viewModel.signedIn -> Text(stringResource(R.string.report_sign_in))
                    !pro -> ProOnlyCard(stringResource(R.string.report_page), stringResource(R.string.report_page_body_free))
                    else -> {
                        if (photos.isEmpty()) {
                            Text(stringResource(R.string.report_no_photos), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(stringResource(R.string.report_choose_photos, chosen.size, TripReports.MAX_PHOTOS), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                photos.forEachIndexed { i, p ->
                                    val on = p.id in chosen
                                    val label = stringResource(R.string.story_photo_n, i + 1)
                                    Box(
                                        Modifier.size(72.dp).clip(RoundedCornerShape(6.dp))
                                            .border(if (on) 3.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                                            .clickable(enabled = !busy) {
                                                if (on) chosen.remove(p.id) else if (chosen.size < TripReports.MAX_PHOTOS) chosen.add(p.id)
                                            }
                                            .semantics { contentDescription = label; selected = on },
                                    ) {
                                        Thumbnail(viewModel.file(p), Modifier.size(72.dp))
                                        if (on) Checkbox(checked = true, onCheckedChange = null, modifier = Modifier.align(Alignment.TopEnd))
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(enabled = !busy) { keep = !keep }) {
                                Checkbox(checked = keep, onCheckedChange = { keep = it }, enabled = !busy)
                                Text(stringResource(R.string.story_keep_locations))
                            }
                        }
                        Text(stringResource(R.string.report_page_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            CircularProgressIndicator(Modifier.size(20.dp))
                            Text(stringResource(R.string.report_sending), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (viewModel.signedIn && pro) {
                TextButton(
                    enabled = !busy,
                    modifier = Modifier.testTag(REPORT_PUBLISH_TAG),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            val selected = photos.filter { it.id in chosen }
                            val result = runCatching { viewModel.publish(selected, keep) }
                            busy = false
                            result.onSuccess { link ->
                                shareText(context, viewModel.title(), link)
                                onDone()
                            }.onFailure { e ->
                                error = when ((e as? LocatorException)?.reason) {
                                    LocatorException.Reason.OFFLINE -> R.string.report_error_offline
                                    LocatorException.Reason.REFUSED -> R.string.report_error_pro
                                    LocatorException.Reason.RATE_LIMITED -> R.string.report_error_limit
                                    LocatorException.Reason.SIGNED_OUT -> R.string.report_sign_in
                                    else -> R.string.report_error
                                }
                            }
                        }
                    },
                ) { Text(stringResource(R.string.report_publish)) }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onBack) { Text(stringResource(R.string.report_back)) } },
    )
}

private val createdFormat: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())

/** The Pro pages shared from this hike, with Share and Delete. Shown only when there are some. */
@Composable
internal fun SharedReports(viewModel: HikeStoryViewModel) {
    val shared by viewModel.shared.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    var deleting by remember { mutableStateOf<SharedReport?>(null) }
    LaunchedEffect(Unit) { viewModel.refreshShared() }
    val list = shared.orEmpty()
    if (list.isEmpty()) return

    Column(Modifier.testTag(REPORT_SHARED_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.report_shared_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
        list.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Column(Modifier.weight(1f)) {
                    Text(createdFormat.format(r.createdAt), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (r.hidden) stringResource(R.string.report_shared_hidden) else pluralPhotos(r.photos),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (r.hidden) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = { shareText(context, r.title, r.url) }) { Text(stringResource(R.string.story_share_photo)) }
                TextButton(onClick = { deleting = r }) { Text(stringResource(R.string.report_delete)) }
            }
        }
        Text(stringResource(R.string.report_shared_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.report_delete_title)) },
            text = { Text(stringResource(R.string.report_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.deleteShared(r.id) { ok -> if (!ok) Toast.makeText(context, resources.getString(R.string.report_error_offline), Toast.LENGTH_SHORT).show() }
                }) { Text(stringResource(R.string.report_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

@Composable
private fun pluralPhotos(n: Int): String = androidx.compose.ui.res.pluralStringResource(R.plurals.report_shared_photos, n, n)
