/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.firstaid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

const val SURVIVAL_GUIDE_TAG = "survival:screen"
const val SURVIVAL_SEARCH_TAG = "survival:search"
const val SURVIVAL_BOOKMARKS_TAG = "survival:bookmarks"

@HiltViewModel
class SurvivalGuideViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val prefs = context.getSharedPreferences("survival-guide-bookmarks", Context.MODE_PRIVATE)
    private val _pack = MutableStateFlow<SurvivalGuidePack?>(null)
    val pack: StateFlow<SurvivalGuidePack?> = _pack.asStateFlow()
    private val _bookmarks = MutableStateFlow(prefs.getStringSet("ids", emptySet()).orEmpty())
    val bookmarks: StateFlow<Set<String>> = _bookmarks.asStateFlow()
    private val _error = MutableStateFlow(false)
    val error: StateFlow<Boolean> = _error.asStateFlow()

    init { load() }

    fun load() {
        _error.value = false
        viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val current = JSONObject(context.assets.open("survival-guide/current.json").bufferedReader().use { it.readText() })
                    SurvivalGuide.parse(context.assets.open(current.getString("path")).bufferedReader().use { it.readText() })
                }
                _pack.value = loaded
            } catch (e: IOException) {
                _error.value = true
            } catch (e: org.json.JSONException) {
                _error.value = true
            } catch (e: kotlinx.serialization.SerializationException) {
                _error.value = true
            }
        }
    }

    fun toggle(id: String) {
        val current = _bookmarks.value
        save(if (id in current) current - id else current + id)
    }

    fun replaceRetired(id: String) {
        val pack = _pack.value ?: return
        save(SurvivalGuide.replace(pack, _bookmarks.value, id))
    }

    private fun save(ids: Set<String>) {
        prefs.edit().putStringSet("ids", ids).apply()
        _bookmarks.value = ids
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurvivalGuideScreen(onBack: () -> Unit, onFirstAid: (String) -> Unit, viewModel: SurvivalGuideViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val pack by viewModel.pack.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showBookmarks by rememberSaveable { mutableStateOf(false) }
    var showLicense by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var copyError by remember { mutableStateOf(false) }
    val topic = pack?.topics?.firstOrNull { it.id == selected }
    LaunchedEffect(selected) { copied = false; copyError = false }
    BackHandler(enabled = topic != null) { selected = null }
    Scaffold(
        modifier = Modifier.testTag(SURVIVAL_GUIDE_TAG),
        topBar = {
            TopAppBar(
                title = { Text(topic?.title ?: stringResource(R.string.survival_title)) },
                navigationIcon = {
                    IconButton(onClick = { if (topic != null) selected = null else onBack() }) {
                        Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.survival_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            if (error) {
                Text(stringResource(R.string.survival_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::load) { Text(stringResource(R.string.survival_retry)) }
            } else if (pack == null) {
                Text(stringResource(R.string.survival_loading))
            } else {
                val guide = pack!!
                if (topic != null) {
                    Topic(topic, bookmarks.contains(topic.id), { viewModel.toggle(topic.id) }, { selected = it }, onFirstAid, {
                        copied = copy(context, SurvivalGuide.text(guide, topic)); copyError = !copied
                    }, { id -> guide.topics.firstOrNull { it.id == id }?.title ?: id })
                } else {
                    Text(stringResource(R.string.survival_intro), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.survival_version, guide.version), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.survival_search)) }, modifier = Modifier.fillMaxWidth().testTag(SURVIVAL_SEARCH_TAG))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        TextButton(onClick = { showBookmarks = !showBookmarks }, modifier = Modifier.testTag(SURVIVAL_BOOKMARKS_TAG)) {
                            Text(stringResource(if (showBookmarks) R.string.survival_contents else R.string.survival_bookmarks))
                        }
                        TextButton(onClick = { copied = copy(context, SurvivalGuide.text(guide)); copyError = !copied }) { Text(stringResource(R.string.survival_copy_guide)) }
                    }
                    TextButton(onClick = { onFirstAid("check") }) { Text(stringResource(R.string.survival_medical_link)) }
                    val saved = SurvivalGuide.bookmarks(guide, bookmarks)
                    if (showBookmarks) {
                        if (saved.active.isEmpty() && saved.retired.isEmpty()) Text(stringResource(R.string.survival_no_bookmarks))
                        saved.active.forEach { id ->
                            guide.topics.firstOrNull { it.id == id }?.let { TopicRow(it) { selected = it.id } }
                        }
                        saved.retired.forEach { retired ->
                            Text(stringResource(R.string.survival_retired, retired.id), color = MaterialTheme.colorScheme.error)
                            val replacement = retired.replacement?.let { id -> guide.topics.firstOrNull { it.id == id } }
                            TextButton(onClick = { viewModel.replaceRetired(retired.id) }) {
                                Text(if (replacement == null) stringResource(R.string.survival_remove_retired) else stringResource(R.string.survival_replace, replacement.title))
                            }
                        }
                    } else {
                        val matches = SurvivalGuide.search(guide, query)
                        if (matches.isEmpty()) Text(stringResource(R.string.survival_no_results))
                        matches.forEach { TopicRow(it) { selected = it.id } }
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.survival_credit, guide.author), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.survival_license, guide.license), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { uri.openUri(guide.source) }) { Text(stringResource(R.string.survival_source)) }
                TextButton(onClick = { showLicense = !showLicense }) { Text(stringResource(if (showLicense) R.string.survival_hide_license else R.string.survival_show_license)) }
                if (showLicense) LicenseText(guide.licensePath)
                if (copied) Text(stringResource(R.string.survival_copied), style = MaterialTheme.typography.bodySmall)
                if (copyError) Text(stringResource(R.string.survival_copy_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Topic(topic: SurvivalTopic, bookmarked: Boolean, toggle: () -> Unit, onTopic: (String) -> Unit, onFirstAid: (String) -> Unit, copy: () -> Unit, titleFor: (String) -> String) {
    Text(topic.summary, style = MaterialTheme.typography.titleMedium)
    topic.image?.let { SurvivalImageView(it) }
    topic.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        TextButton(onClick = toggle) { Text(stringResource(if (bookmarked) R.string.survival_unbookmark else R.string.survival_bookmark)) }
        TextButton(onClick = copy) { Text(stringResource(R.string.survival_copy_topic)) }
    }
    if (topic.links.isNotEmpty()) {
        Text(stringResource(R.string.survival_related), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        topic.links.forEach { id -> TextButton(onClick = { onTopic(id) }) { Text(titleFor(id)) } }
    }
    if (topic.firstAid.isNotEmpty()) {
        Text(stringResource(R.string.survival_first_aid), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        topic.firstAid.forEach { id -> TextButton(onClick = { onFirstAid(id) }) { Text(firstAidTitle(id)) } }
    }
    Text(stringResource(R.string.survival_review, topic.review.reviewer, topic.review.date, topic.review.scope), style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.survival_changes, topic.changes), style = MaterialTheme.typography.bodySmall)
    val uri = LocalUriHandler.current
    TextButton(onClick = { uri.openUri(topic.source) }) { Text(stringResource(R.string.survival_topic_source)) }
}

@Composable
private fun TopicRow(topic: SurvivalTopic, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(topic.title, style = MaterialTheme.typography.titleMedium)
        Text(topic.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun SurvivalImageView(image: SurvivalImage) {
    val context = LocalContext.current
    var bitmap by remember(image.path) { mutableStateOf<Bitmap?>(null) }
    var error by remember(image.path) { mutableStateOf(false) }
    LaunchedEffect(image.path) {
        try {
            bitmap = withContext(Dispatchers.IO) { context.assets.open(image.path).use { BitmapFactory.decodeStream(it) } }
            if (bitmap == null) error = true
        } catch (e: IOException) {
            error = true
        }
    }
    if (error) Text(stringResource(R.string.survival_image_error), color = MaterialTheme.colorScheme.error)
    bitmap?.let {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Image(it.asImageBitmap(), image.alt, Modifier.fillMaxWidth().heightIn(max = 220.dp), contentScale = ContentScale.Fit, alignment = Alignment.Center)
        }
    }
}

@Composable
private fun LicenseText(path: String) {
    val context = LocalContext.current
    var text by remember(path) { mutableStateOf<String?>(null) }
    var error by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        try {
            text = withContext(Dispatchers.IO) { context.assets.open(path).bufferedReader().use { it.readText() } }
        } catch (e: IOException) {
            error = true
        }
    }
    if (error) Text(stringResource(R.string.survival_license_error), color = MaterialTheme.colorScheme.error)
    text?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private fun copy(context: Context, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText("Survival guide", text))
        true
    } catch (e: SecurityException) {
        false
    }
}

@Composable
private fun firstAidTitle(id: String): String = GUIDES.firstOrNull { it.id == id }?.let { stringResource(it.title) } ?: id
