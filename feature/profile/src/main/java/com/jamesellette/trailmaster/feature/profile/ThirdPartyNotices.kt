/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

const val THIRD_PARTY_NOTICES_TAG = "settings:third-party-notices"
const val THIRD_PARTY_NOTICES_ROW_TAG = "settings:third-party-notices-row"
const val THIRD_PARTY_SEARCH_TAG = "settings:third-party-search"

private data class Notice(val path: String, val asset: String)
private data class Component(
    val id: String,
    val name: String,
    val author: String,
    val copyright: String,
    val source: String,
    val version: String,
    val licenses: List<String>,
    val notices: List<Notice>,
    val creditAt: List<String>,
    val redistribution: String,
    val changes: String,
    val review: String,
    val upstreamPaths: List<String>,
    val localPaths: List<String>,
)
private data class License(val name: String, val url: String, val text: String)
private data class Catalog(val components: List<Component>, val licenses: Map<String, License>)

private fun JSONObject.strings(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).map { array.getString(it) }
}

private fun readCatalog(context: Context): Catalog {
    val root = JSONObject(context.assets.open("third-party-notices.json").bufferedReader().use { it.readText() })
    val licenses = root.getJSONObject("licenses")
    val licenseMap = licenses.keys().asSequence().associateWith { id ->
        val license = licenses.getJSONObject(id)
        License(license.getString("name"), license.optString("url"), license.getString("text"))
    }
    val entries = root.getJSONArray("components")
    val components = (0 until entries.length()).map { i ->
        val c = entries.getJSONObject(i)
        val notices = c.getJSONArray("notices")
        Component(
            c.getString("id"), c.getString("name"), c.getString("author"), c.getString("copyright"),
            c.getString("sourceUrl"), c.getString("version"), c.strings("licenses"),
            (0 until notices.length()).map { j ->
                val n = notices.getJSONObject(j)
                Notice(n.getString("path"), n.getString("asset"))
            },
            c.strings("creditAt"), c.getString("redistribution"), c.getString("changes"), c.getString("reviewStatus"),
            c.strings("upstreamPaths"), c.strings("localPaths"),
        )
    }
    return Catalog(components, licenseMap)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThirdPartyNoticesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    var catalog by remember { mutableStateOf<Catalog?>(null) }
    var error by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var licenseOpen by rememberSaveable { mutableStateOf<String?>(null) }
    var noticeOpen by rememberSaveable { mutableStateOf<String?>(null) }
    var noticeText by remember { mutableStateOf<String?>(null) }
    var noticeError by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            catalog = withContext(Dispatchers.IO) { readCatalog(context) }
        } catch (e: IOException) {
            error = true
        } catch (e: org.json.JSONException) {
            error = true
        }
    }
    val component = catalog?.components?.firstOrNull { it.id == selected }
    val notice = component?.notices?.firstOrNull { it.path == noticeOpen }
    LaunchedEffect(notice) {
        noticeText = null
        noticeError = false
        if (notice != null) {
            try {
                noticeText = withContext(Dispatchers.IO) { context.assets.open(notice.asset).bufferedReader().use { it.readText() } }
            } catch (e: IOException) {
                noticeError = true
            }
        }
    }
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        BottomSheetBody(stringResource(R.string.notices_title), Modifier.verticalScroll(rememberScrollState()).testTag(THIRD_PARTY_NOTICES_TAG)) {
            if (error) {
                Text(stringResource(R.string.notices_error), color = MaterialTheme.colorScheme.error)
            } else if (catalog == null) {
                Text(stringResource(R.string.notices_loading))
            } else if (component != null) {
                TextButton(onClick = { selected = null; licenseOpen = null; noticeOpen = null }) { Text(stringResource(R.string.notices_back)) }
                Text(component.name, style = MaterialTheme.typography.titleMedium)
                Text(component.author, style = MaterialTheme.typography.bodyMedium)
                Text(component.copyright, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.notices_version, component.version), style = MaterialTheme.typography.bodySmall)
                Text(component.changes, style = MaterialTheme.typography.bodySmall)
                if (component.upstreamPaths.isNotEmpty()) Text(stringResource(R.string.notices_upstream, component.upstreamPaths.joinToString("\n")), style = MaterialTheme.typography.bodySmall)
                if (component.localPaths.isNotEmpty()) Text(stringResource(R.string.notices_local, component.localPaths.joinToString("\n")), style = MaterialTheme.typography.bodySmall)
                if (component.creditAt.isNotEmpty()) Text(stringResource(R.string.notices_credit_at, component.creditAt.joinToString(" · ")), style = MaterialTheme.typography.bodySmall)
                Text(component.redistribution, style = MaterialTheme.typography.bodySmall)
                if (component.review == "unresolved") Text(stringResource(R.string.notices_unresolved), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (component.source.isNotBlank()) {
                    Text(component.source, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { uri.openUri(component.source) }) { Text(stringResource(R.string.notices_source)) }
                }
                component.licenses.forEach { id ->
                    val license = catalog?.licenses?.get(id) ?: return@forEach
                    TextButton(onClick = { licenseOpen = if (licenseOpen == id) null else id }) { Text(license.name) }
                    if (licenseOpen == id) {
                        if (license.url.isNotBlank()) {
                            Text(license.url, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { uri.openUri(license.url) }) { Text(stringResource(R.string.notices_terms)) }
                        }
                        Text(license.text, style = MaterialTheme.typography.bodySmall)
                    }
                }
                component.notices.forEach { item ->
                    TextButton(onClick = { noticeOpen = if (noticeOpen == item.path) null else item.path }) { Text(stringResource(R.string.notices_notice)) }
                    if (noticeOpen == item.path) {
                        if (noticeError) Text(stringResource(R.string.notices_error), color = MaterialTheme.colorScheme.error)
                        else noticeText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            } else {
                Text(stringResource(R.string.notices_intro), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.notices_search)) }, modifier = Modifier.fillMaxWidth().testTag(THIRD_PARTY_SEARCH_TAG))
                val matches = catalog?.components.orEmpty().filter {
                    query.isBlank() || it.name.contains(query, ignoreCase = true) || it.author.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true)
                }
                if (matches.isEmpty()) Text(stringResource(R.string.notices_empty))
                matches.forEach { item ->
                    Column(
                        Modifier.fillMaxWidth().clickable { selected = item.id }.padding(vertical = Spacing.s),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                        Text(item.licenses.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
