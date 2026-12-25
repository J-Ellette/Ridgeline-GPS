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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensor
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensorState
import com.jamesellette.trailmaster.core.data.sensors.FoundEnvironmentalSensor
import com.jamesellette.trailmaster.core.model.EnvironmentalProtocol
import com.jamesellette.trailmaster.core.model.EnvironmentalSensorPair
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.rememberNow
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@HiltViewModel
class EnvironmentalViewModel @Inject constructor(val sensor: EnvironmentalSensor, private val preferences: UserPreferencesRepository) : ViewModel() {
    val paired = preferences.preferences.map { it.environmentalSensor }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val state = sensor.state
    private val _found = MutableStateFlow<List<FoundEnvironmentalSensor>>(emptyList())
    val found = _found.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching = _searching.asStateFlow()
    private val _nothing = MutableStateFlow(false)
    val nothing = _nothing.asStateFlow()
    private var search: Job? = null

    fun find() {
        search?.cancel()
        _found.value = emptyList()
        _nothing.value = false
        _searching.value = true
        search = viewModelScope.launch {
            withTimeoutOrNull(20_000) { sensor.scan().collect { _found.value = it } }
            _searching.value = false
            _nothing.value = _found.value.isEmpty()
        }
    }

    fun stopSearch() {
        search?.cancel()
        _searching.value = false
    }

    fun pair(found: FoundEnvironmentalSensor) {
        stopSearch()
        viewModelScope.launch {
            val pair = EnvironmentalSensorPair(found.address, found.name, found.protocol)
            preferences.setEnvironmentalSensor(pair)
            sensor.hold(HOLDER, pair)
        }
    }

    fun pretend() = pair(FoundEnvironmentalSensor(EnvironmentalSensor.DEBUG_ADDRESS, "Debug environment sensor", EnvironmentalProtocol.RUUVI, -40))
    fun sample() {
        viewModelScope.launch {
            preferences.preferences.first().environmentalSensor?.let { sensor.hold(HOLDER, it) }
            sensor.debugReading()
        }
    }

    fun forget() {
        sensor.release(HOLDER)
        viewModelScope.launch { preferences.setEnvironmentalSensor(null) }
    }

    fun showLive(on: Boolean) {
        if (!on) { sensor.release(HOLDER); return }
        viewModelScope.launch { preferences.preferences.first().environmentalSensor?.let { sensor.hold(HOLDER, it) } }
    }

    override fun onCleared() = sensor.release(HOLDER)

    private companion object { const val HOLDER = "pairing" }
}

@Composable
internal fun EnvironmentalCard(viewModel: EnvironmentalViewModel = hiltViewModel()) {
    val paired by viewModel.paired.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val found by viewModel.found.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val nothing by viewModel.nothing.collectAsStateWithLifecycle()
    val sensor = viewModel.sensor
    var denied by remember { mutableStateOf(false) }
    DisposableEffect(paired) {
        viewModel.showLive(paired != null)
        onDispose { viewModel.showLive(false) }
    }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (sensor.enabled) viewModel.find() }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        denied = !result.values.all { it }
        if (!denied) if (sensor.enabled) viewModel.find() else runCatching { enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
    }
    fun find() {
        when {
            !sensor.hasPermission() -> permissions.launch(EnvironmentalSensor.PERMISSIONS)
            !sensor.enabled -> runCatching { enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            else -> viewModel.find()
        }
    }
    OutlinedCard(Modifier.fillMaxWidth().testTag("connected-app:environment")) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(stringResource(R.string.environment_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.environment_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (paired != null) {
                Text(paired!!.name, style = MaterialTheme.typography.bodyLarge)
                Text(environmentStatus(state), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("environment:status"))
                OutlinedButton(onClick = viewModel::forget, modifier = Modifier.testTag("environment:forget")) { Text(stringResource(R.string.environment_forget)) }
                if (sensor.debugAvailable && paired!!.address == EnvironmentalSensor.DEBUG_ADDRESS) {
                    TextButton(onClick = viewModel::sample, modifier = Modifier.testTag("environment:sample")) { Text(stringResource(R.string.environment_debug_sample)) }
                }
            } else {
                if (!sensor.supported) Text(stringResource(R.string.environment_unsupported), style = MaterialTheme.typography.bodyMedium)
                if (sensor.supported) {
                    if (searching) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.environment_searching), style = MaterialTheme.typography.bodyMedium)
                        }
                        found.forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { viewModel.pair(item) }, modifier = Modifier.testTag("environment:found:${item.address}")) { Text(stringResource(R.string.environment_pair)) }
                            }
                        }
                        TextButton(onClick = viewModel::stopSearch) { Text(stringResource(R.string.connected_apps_cancel)) }
                    } else {
                        if (nothing) Text(stringResource(R.string.environment_none), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = ::find, modifier = Modifier.testTag("environment:find")) { Text(stringResource(if (nothing) R.string.environment_again else R.string.environment_find)) }
                    }
                }
                if (denied) Text(stringResource(R.string.environment_permission), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (sensor.debugAvailable) TextButton(onClick = viewModel::pretend, modifier = Modifier.testTag("environment:debug")) { Text(stringResource(R.string.environment_debug)) }
            }
        }
    }
}

@Composable
private fun environmentStatus(state: EnvironmentalSensorState): String = when (state) {
    EnvironmentalSensorState.Off, is EnvironmentalSensorState.Connecting -> stringResource(R.string.environment_connecting)
    is EnvironmentalSensorState.Lost -> stringResource(R.string.environment_lost)
    is EnvironmentalSensorState.Unsupported -> stringResource(R.string.environment_service_missing)
    is EnvironmentalSensorState.Connected -> {
        val now = maxOf(rememberNow().toEpochMilli(), System.currentTimeMillis())
        val reading = state.reading?.fresh(now)
        if (reading == null || !reading.hasValues) stringResource(R.string.environment_stale)
        else listOfNotNull(
            reading.temperatureC?.let { TrailTheme.units.temperaturePrecise(it) },
            reading.humidityPercent?.let { stringResource(R.string.environment_humidity, it) },
            reading.pressureHpa?.let { TrailTheme.units.pressurePrecise(it).toString() },
        ).joinToString(" · ")
    }
}
