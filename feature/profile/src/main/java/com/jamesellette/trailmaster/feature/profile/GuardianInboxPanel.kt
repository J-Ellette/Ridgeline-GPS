/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.guardian.*
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.feature.map.rememberNow

@Composable
internal fun GuardianInboxPanel(status: GuardianStatus, units: UnitSystem, onRead: (String, Long) -> Unit) {
    val now = rememberNow().toEpochMilli()
    val all = status.items + status.history
    val pending by GuardianNotifications.selectedItem.collectAsStateWithLifecycle()
    var key by rememberSaveable { mutableStateOf<String?>(null) }
    var version by rememberSaveable { mutableLongStateOf(0) }
    fun open(item: GuardianItem) {
        key = item.key
        version = item.firstSeen
        if (!item.read) onRead(item.key, item.firstSeen)
    }
    LaunchedEffect(pending, all) {
        val target = pending ?: return@LaunchedEffect
        all.firstOrNull { it.key == target }?.let {
            open(it)
            GuardianNotifications.selectedItem.compareAndSet(target, null)
        }
    }
    if (status.noPlace || status.missed.isNotEmpty() || status.missedSources.isNotEmpty()) {
        status.lastComplete?.let { Text(stringResource(R.string.inbox_success, when_(it))) }
    }
    if (all.isEmpty()) return
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    var history by rememberSaveable { mutableStateOf(false) }
    var unread by rememberSaveable { mutableStateOf(false) }
    var nearest by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("") }
    val active = status.items.filterNot { status.noPlace || it.expired(now) }.toSet()
    val rows = GuardianInbox.ordered(all.filter {
        (it in active) != history && (!unread || !it.read) &&
            (source.isEmpty() || it.source == source) && (kind.isEmpty() || it.kind.name == kind)
    }, nearest)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(!history, { history = false }, { Text(stringResource(R.string.inbox_current)) })
        FilterChip(history, { history = true }, { Text(stringResource(R.string.inbox_history)) })
        FilterChip(unread, { unread = !unread }, { Text(stringResource(R.string.inbox_unread)) })
    }
    Row(Modifier.fillMaxWidth()) {
        InboxChoice(stringResource(R.string.inbox_sources), source, all.map { it.source to it.source }.distinct()) { source = it }
        InboxChoice(stringResource(R.string.inbox_types), kind, all.map { it.kind.name to kindName(context, it.kind) }.distinct()) { kind = it }
    }
    TextButton(onClick = { nearest = !nearest }) {
        Text(stringResource(if (nearest) R.string.inbox_nearest else R.string.inbox_newest))
    }
    fun summary(item: GuardianItem): String {
        val state = when {
            item.cancelled -> R.string.inbox_cancel
            item.expired(now) -> R.string.inbox_expired
            item !in active -> R.string.inbox_previous
            else -> R.string.inbox_current
        }
        val distance = item.distanceMeters?.let {
            if (it == 0.0 && item.kind == com.jamesellette.trailmaster.core.model.GuardianKind.WARNINGS)
                context.getString(R.string.inbox_inside)
            else if (units == UnitSystem.METRIC) context.getString(R.string.inbox_km, it / 1000)
            else context.getString(R.string.inbox_miles, it / 1609.344)
        }
        return listOfNotNull(context.getString(state), item.source.takeIf { it.isNotEmpty() }, item.severity,
            (item.issued ?: item.firstSeen).takeIf { it > 0 }?.let {
                val age = android.text.format.DateUtils.getRelativeTimeSpanString(it, now, 60000L)
                when_(it) + " (" + age + ")"
            }, distance).joinToString(" · ")
    }
    if (rows.isEmpty() && (history || active.isNotEmpty())) Text(stringResource(R.string.inbox_empty))
    rows.forEach { item ->
        Column(Modifier.fillMaxWidth().testTag("guardian:item:${item.key}").clickable { open(item) }.padding(vertical = 8.dp)) {
            Text((if (item.read) "" else "● ") + item.title, style = MaterialTheme.typography.titleMedium)
            Text(summary(item), style = MaterialTheme.typography.bodySmall)
            item.detail?.let { Text(it, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
        }
        HorizontalDivider()
    }
    val selected = all.firstOrNull { it.key == key && it.firstSeen == version } ?: return
    AlertDialog(onDismissRequest = { key = null }, title = { Text(selected.title) },
        confirmButton = { TextButton(onClick = { key = null }) { Text(stringResource(android.R.string.ok)) } },
        text = {
            androidx.compose.runtime.key(selected.key, selected.firstSeen) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(summary(selected))
                    selected.expires?.let { Text(stringResource(R.string.inbox_end, when_(it))) }
                    listOfNotNull(selected.area, selected.detail, selected.instructions).distinct().forEach { Text(it) }
                    selected.eventUrl?.let { url ->
                        TextButton(onClick = { browser.openUri(url) }) { Text(stringResource(R.string.inbox_link)) }
                    }
                    if (selected.tsunami) TextButton(onClick = { browser.openUri("https://www.tsunami.gov/") }) { Text("tsunami.gov ↗") }
                    val others = all.filter { it.thread == selected.thread && it != selected }.sortedByDescending { it.firstSeen }
                    if (others.isNotEmpty()) Text(stringResource(R.string.inbox_versions))
                    others.forEach { other ->
                        TextButton(onClick = { open(other) }) { Text(other.title + " · " + summary(other)) }
                    }
                }
            }
        })
}

@Composable
private fun RowScope.InboxChoice(label: String, value: String, choices: List<Pair<String, String>>, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        TextButton(onClick = { expanded = true }) { Text((choices.firstOrNull { it.first == value }?.second?.ifEmpty { label } ?: value.ifEmpty { label }) + " ▾") }
        DropdownMenu(expanded, { expanded = false }) {
            (listOf("" to label) + choices.filter { it.first.isNotEmpty() }).forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { select(id); expanded = false })
            }
        }
    }
}
