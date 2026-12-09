/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.ShareLinks
import com.jamesellette.trailmaster.core.model.SharedLine
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.R as MapR

const val SHARED_LINE_TAG = "shared_line"

sealed interface SharedLineState {
    data object Checking : SharedLineState
    data object Broken : SharedLineState
    /** The trail is on this phone: open its own page. */
    data class HaveTrail(val trailId: String) : SharedLineState
    data class Preview(val shared: SharedLine) : SharedLineState
    data class Saved(val routeId: Long) : SharedLineState
}

/** A trail or route link opened in the app (Session 23F). */
@HiltViewModel
class SharedLineViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val trails: TrailRepository,
    private val library: LibraryRepository,
    preferences: UserPreferencesRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<SharedLineState>(SharedLineState.Checking)
    val state: StateFlow<SharedLineState> = _state.asStateFlow()

    val layers: StateFlow<LayerSelection?> = preferences.preferences.map { it.mapLayers }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        val shared = savedState.get<String>(URL_KEY)?.let(ShareLinks::parse)
        viewModelScope.launch {
            _state.value = when {
                shared == null -> SharedLineState.Broken
                shared.trailId != null && trails.observeTrail(shared.trailId!!).first() != null -> SharedLineState.HaveTrail(shared.trailId!!)
                else -> SharedLineState.Preview(shared)
            }
        }
    }

    fun saveAsRoute() {
        val shared = (_state.value as? SharedLineState.Preview)?.shared ?: return
        viewModelScope.launch {
            library.lineToRoute(shared.name, shared.line)?.let { _state.value = SharedLineState.Saved(it) }
        }
    }

    companion object {
        const val URL_KEY = "url"
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SharedLineScreen(
    onBack: () -> Unit,
    onOpenTrail: (String) -> Unit,
    onOpenRoute: (Long) -> Unit,
    viewModel: SharedLineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        when (val s = state) {
            is SharedLineState.HaveTrail -> onOpenTrail(s.trailId)
            is SharedLineState.Saved -> onOpenRoute(s.routeId)
            else -> Unit
        }
    }
    Scaffold(
        modifier = Modifier.testTag(SHARED_LINE_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.shared_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.library_back)) }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                SharedLineState.Broken -> Text(stringResource(R.string.shared_broken), modifier = Modifier.align(Alignment.Center).padding(Spacing.xl))
                is SharedLineState.Preview -> {
                    val units = TrailTheme.units
                    val shared = s.shared
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        com.jamesellette.trailmaster.feature.map.LinesPreviewMap(
                            lines = listOf(shared.line),
                            points = listOf(shared.line.first()),
                            layers = layers,
                            modifier = Modifier.fillMaxWidth().height(280.dp),
                        )
                        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                            Text(shared.name.ifBlank { stringResource(R.string.shared_unnamed) }, style = MaterialTheme.typography.headlineSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                if (shared.distanceMeters > 0) StatTile(stringResource(R.string.library_stat_distance), units.distance(shared.distanceMeters))
                                if (shared.ascentMeters > 0) StatTile(stringResource(R.string.library_stat_ascent), units.elevation(shared.ascentMeters))
                            }
                            Text(
                                stringResource(if (shared.kind == SharedLine.Kind.TRAIL) R.string.shared_trail_missing else R.string.shared_route_hint),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(onClick = viewModel::saveAsRoute) { Text(stringResource(R.string.shared_save_route)) }
                            Text(stringResource(R.string.shared_simplified), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}
