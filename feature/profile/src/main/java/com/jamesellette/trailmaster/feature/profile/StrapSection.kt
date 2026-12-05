/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.sensors.FoundSensor
import com.jamesellette.trailmaster.core.data.sensors.HeartRateStrap
import com.jamesellette.trailmaster.core.data.sensors.StrapState
import com.jamesellette.trailmaster.core.model.PairedSensor
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

const val STRAP_CARD_TAG = "connected-app:strap"
const val STRAP_FIND_TAG = "strap:find"
const val STRAP_FORGET_TAG = "strap:forget"
fun strapFoundTag(address: String) = "strap:found:$address"

/** Searching for straps: off, searching (with what's turned up), or done with nothing found. */
sealed interface StrapSearch {
    data object Idle : StrapSearch
    data class Searching(val found: List<FoundSensor>) : StrapSearch
    data object NothingFound : StrapSearch
}

/** The heart-rate strap card on Connected apps (Session 19B): find, pair, see it working, forget. */
@HiltViewModel
class StrapViewModel @Inject constructor(
    val strap: HeartRateStrap,
    private val preferences: UserPreferencesRepository,
) : ViewModel() {
    val paired: StateFlow<PairedSensor?> = preferences.preferences.map { it.heartRateStrap }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<StrapState> = strap.state

    private val _search = MutableStateFlow<StrapSearch>(StrapSearch.Idle)
    val search: StateFlow<StrapSearch> = _search.asStateFlow()
    private var searching: Job? = null

    /** Searches for [SEARCH_MS]; stops early once one's picked. */
    fun find() {
        searching?.cancel()
        _search.value = StrapSearch.Searching(emptyList())
        searching = viewModelScope.launch {
            withTimeoutOrNull(SEARCH_MS) { strap.scan().collect { _search.value = StrapSearch.Searching(it) } }
            val s = _search.value
            _search.value = if (s is StrapSearch.Searching && s.found.isNotEmpty()) s else StrapSearch.NothingFound
        }
    }

    fun stopSearch() {
        searching?.cancel()
        _search.value = StrapSearch.Idle
    }

    fun pair(found: FoundSensor) {
        stopSearch()
        viewModelScope.launch {
            val sensor = PairedSensor(found.address, found.name)
            preferences.setHeartRateStrap(sensor)
            strap.hold(HOLDER, sensor)
        }
    }

    fun forget() {
        strap.release(HOLDER)
        viewModelScope.launch { preferences.setHeartRateStrap(null) }
    }

    /** While the card is on screen: keep the strap connected to show a live reading. */
    fun showLive(on: Boolean) {
        if (!on) {
            strap.release(HOLDER)
            return
        }
        viewModelScope.launch { preferences.preferences.first().heartRateStrap?.let { strap.hold(HOLDER, it) } }
    }

    override fun onCleared() {
        strap.release(HOLDER)
    }

    private companion object {
        const val HOLDER = "pairing"
        const val SEARCH_MS = 20_000L
    }
}

@Composable
internal fun StrapCard(viewModel: StrapViewModel = hiltViewModel()) {
    val paired by viewModel.paired.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val strap = viewModel.strap

    DisposableEffect(paired) {
        viewModel.showLive(paired != null)
        onDispose { viewModel.showLive(false) }
    }

    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (strap.enabled) viewModel.find()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) {
            if (strap.enabled) viewModel.find() else runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
        }
    }
    fun find() = when {
        !strap.hasPermission() -> permissions.launch(HeartRateStrap.PERMISSIONS)
        !strap.enabled -> runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.let { }
        else -> viewModel.find()
    }

    OutlinedCard(Modifier.fillMaxWidth().testTag(STRAP_CARD_TAG)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.strap_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.strap_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!strap.supported) {
                Text(stringResource(R.string.strap_unsupported), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            val sensor = paired
            if (sensor != null) {
                Text(sensor.name, style = MaterialTheme.typography.bodyLarge)
                Text(strapStatus(state), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("strap:status"))
                OutlinedButton(onClick = viewModel::forget, modifier = Modifier.testTag(STRAP_FORGET_TAG)) { Text(stringResource(R.string.strap_forget)) }
                return@Column
            }
            when (val s = search) {
                StrapSearch.Idle -> Button(onClick = ::find, modifier = Modifier.testTag(STRAP_FIND_TAG)) { Text(stringResource(R.string.strap_find)) }
                is StrapSearch.Searching -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.strap_searching), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                    s.found.forEach { found ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(found.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            TextButton(onClick = { viewModel.pair(found) }, modifier = Modifier.testTag(strapFoundTag(found.address))) {
                                Text(stringResource(R.string.strap_pair))
                            }
                        }
                    }
                    TextButton(onClick = viewModel::stopSearch) { Text(stringResource(R.string.connected_apps_cancel)) }
                }
                StrapSearch.NothingFound -> {
                    Text(stringResource(R.string.strap_none_found), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = ::find, modifier = Modifier.testTag(STRAP_FIND_TAG)) { Text(stringResource(R.string.strap_find_again)) }
                }
            }
        }
    }
}

@Composable
private fun strapStatus(state: StrapState): String = when (state) {
    StrapState.Off, is StrapState.Connecting -> stringResource(R.string.strap_connecting)
    is StrapState.Lost -> stringResource(R.string.strap_lost)
    is StrapState.Connected -> when (val bpm = state.bpm) {
        null -> stringResource(if (state.skinContact == false) R.string.strap_no_contact else R.string.strap_connected)
        else -> stringResource(R.string.strap_live, bpm) +
            (state.battery?.let { " · " + stringResource(R.string.strap_battery, it) } ?: "")
    }
}
