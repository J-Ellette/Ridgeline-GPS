/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.recording.Recorder
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.sensors.HeartRateStrap
import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Record tab (Session 18A): start, pause, resume and stop, the live numbers and track, and recovery. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecordViewModel @Inject constructor(
    private val recorder: Recorder,
    recordings: RecordingRepository,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    strap: HeartRateStrap,
) : ViewModel() {
    val state: StateFlow<RecorderState> = recorder.state

    /** The recording just stopped, to open its page. */
    val finished: StateFlow<Long?> = recorder.finished

    val mode: StateFlow<RecordingMode> = preferences.preferences.map { it.recordingMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingMode.HIGH_ACCURACY)

    val batteryPromptShown: StateFlow<Boolean> = preferences.preferences.map { it.batteryPromptShown }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The track so far, one list per segment, for the map. */
    val segments: StateFlow<List<List<GeoPoint>>> = state
        .map { (it as? RecorderState.Active)?.recordingId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else recordings.observeTrackPoints(id).map { points -> points.groupBy { it.segment }.toSortedMap().values.map { seg -> seg.map { it.point } } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Field markers on the recording (Session 18B). */
    val markers: StateFlow<List<FieldMarker>> = state
        .map { (it as? RecorderState.Active)?.recordingId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else recordings.observeMarkers(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The strap and the settings behind the Physical panel (Session 19B). */
    val physicalSetup: StateFlow<PhysicalSetup> = combine(strap.state, preferences.preferences) { strapState, prefs ->
        PhysicalSetup(strap = strapState, strapPaired = prefs.heartRateStrap != null, maxHeartRate = prefs.maxHeartRate, weightSet = prefs.bodyWeightKg != null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhysicalSetup())

    /** Physical activity was allowed mid-hike: start counting steps. */
    fun stepsAllowed() = recorder.refreshSensors()

    /** True or magnetic north, for the heading. */
    val north: StateFlow<NorthReference> = preferences.preferences.map { it.northReference }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NorthReference.TRUE)

    /** Drops a marker where you are; [onDone] gets whether there was a position to drop it at. */
    fun dropMarker(kind: MarkerKind, label: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch { onDone(recorder.dropMarker(kind, label)) }
    }

    private val _unfinished = MutableStateFlow<Recording?>(null)

    /** A recording interrupted by a kill or a restart, to resume or finish. */
    val unfinished: StateFlow<Recording?> = _unfinished.asStateFlow()

    init {
        refreshUnfinished()
    }

    fun refreshUnfinished() {
        viewModelScope.launch { _unfinished.value = recorder.unfinished() }
    }

    fun setMode(mode: RecordingMode) {
        viewModelScope.launch { preferences.setRecordingMode(mode) }
    }

    fun start() {
        _unfinished.value = null
        recorder.start(mode.value)
    }

    fun pause() = recorder.pause()

    fun resume() = recorder.resume()

    fun stop() = recorder.stop()

    /** Carries on the interrupted recording, with a gap where it stopped. */
    fun resumeUnfinished(recording: Recording) {
        _unfinished.value = null
        recorder.start(mode.value, resumeId = recording.id)
    }

    /** Keeps the interrupted recording as it is and finishes it. */
    fun finishUnfinished(recording: Recording) {
        viewModelScope.launch {
            recorder.finishUnfinished(recording.id)
            _unfinished.value = null
        }
    }

    fun consumeFinished() = recorder.consumeFinished()

    fun batteryPromptDone() {
        viewModelScope.launch { preferences.setBatteryPromptShown() }
    }
}
