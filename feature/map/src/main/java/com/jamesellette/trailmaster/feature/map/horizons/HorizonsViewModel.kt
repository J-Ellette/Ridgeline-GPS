/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.horizons

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.CameraPose
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HorizonCalibration
import com.jamesellette.trailmaster.core.model.HorizonPeak
import com.jamesellette.trailmaster.core.model.Horizons
import com.jamesellette.trailmaster.core.model.LoopPlanning
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A photo from the Horizons camera: the picture (cropped to what was on screen), the pose and focal length it was taken with. */
data class HorizonPhoto(val picture: Bitmap, val pose: CameraPose, val focal: Double, val calibration: HorizonCalibration)

/** What Horizons knows about the view from here. */
data class HorizonsState(
    val position: GeoPoint? = null,
    val working: Boolean = false,
    /** Peaks within range, ranked for labels, hidden ones left out. */
    val peaks: List<HorizonPeak> = emptyList(),
    val hiddenCount: Int = 0,
    /** The skyline every half degree, null until worked out. */
    val skyline: DoubleArray? = null,
    /** No elevation where the hiker stands: peaks can't be checked at all. */
    val noElevation: Boolean = false,
    /** Some elevation round here was missing (offline outside downloaded areas). */
    val partial: Boolean = false,
    /** No peaks on the phone round here (no state's trails downloaded). */
    val noPeaks: Boolean = false,
) {
    override fun equals(other: Any?) = other is HorizonsState && position == other.position && working == other.working &&
        peaks == other.peaks && hiddenCount == other.hiddenCount && skyline.contentEquals(other.skyline) &&
        noElevation == other.noElevation && partial == other.partial && noPeaks == other.noPeaks

    override fun hashCode() = listOf(position, working, peaks, hiddenCount, skyline?.contentHashCode(), noElevation, partial, noPeaks).hashCode()
}

/**
 * Horizons (Session 24B): which named peaks can be seen from where the hiker stands. Peaks are the POIs on
 * the phone (Session 13, with OSM heights); line of sight and the skyline come from the elevation tiles.
 * Worked out again after the hiker has moved [MOVE_METERS].
 */
@HiltViewModel
class HorizonsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pois: PoiRepository,
    private val tiles: TileNetwork,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    /** Horizons is a Pro feature (owner, Dec 12). */
    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.Eagerly, entitlements.tier.value == AccessTier.PRO)

    private val _state = MutableStateFlow(HorizonsState())
    val state: StateFlow<HorizonsState> = _state.asStateFlow()

    val units: StateFlow<UnitSystem> = preferences.preferences.map { it.unitSystem }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnitSystem.IMPERIAL)

    private val saved = context.getSharedPreferences("horizons", Context.MODE_PRIVATE)

    /** The hiker's corrections, kept on this phone for next time (sensor errors belong to the phone). */
    private val _calibration = MutableStateFlow(readCalibration())
    val calibration: StateFlow<HorizonCalibration> = _calibration.asStateFlow()

    private val _showDistance = MutableStateFlow(saved.getBoolean("distance", false))
    val showDistance: StateFlow<Boolean> = _showDistance.asStateFlow()

    private var job: Job? = null
    private var workedFrom: GeoPoint? = null

    /** A new position: works the view out again if it's the first or the hiker has moved on. */
    fun located(at: GeoPoint) {
        _state.update { it.copy(position = at) }
        val last = workedFrom
        if (last != null && distanceMeters(last, at) < MOVE_METERS) return
        workedFrom = at
        job?.cancel()
        job = viewModelScope.launch { work(at) }
    }

    private suspend fun work(at: GeoPoint) {
        _state.update { it.copy(working = true) }
        val box = box(at, Horizons.RANGE_METERS)
        val candidates = pois.poisInArea(box, setOf(PoiCategory.PEAK), limit = 5_000).first()
        val terrain = HorizonTerrain.load(tiles.mapClient, at, Horizons.RANGE_METERS)
        val result = withContext(Dispatchers.Default) {
            val eye = Horizons.eyeAt(at, terrain)
                ?: return@withContext HorizonsState(position = at, noElevation = true, noPeaks = candidates.isEmpty(),
                    // Without elevation here, peaks are shown unchecked rather than not at all.
                    peaks = Horizons.ranked(Horizons.peaks(at, (at.elevationMeters ?: 0.0) + Horizons.EYE_METERS, candidates, { _, _, _ -> null })))
            val all = Horizons.peaks(at, eye, candidates, terrain)
            HorizonsState(
                position = at,
                peaks = Horizons.ranked(all),
                hiddenCount = all.count { it.sight == com.jamesellette.trailmaster.core.model.Sight.HIDDEN },
                skyline = Horizons.skyline(at, eye, terrain),
                partial = terrain.coverage < 1.0,
                noPeaks = candidates.isEmpty(),
            )
        }
        _state.value = result.copy(position = _state.value.position ?: at)
    }

    private var saving: Job? = null

    fun calibrate(change: HorizonCalibration) {
        _calibration.value = change
        // Gestures change it many times a second; it's written once they stop.
        saving?.cancel()
        saving = viewModelScope.launch {
            delay(500)
            saved.edit {
                putFloat("heading", change.headingDegrees.toFloat())
                putFloat("pitch", change.pitchDegrees.toFloat())
                putFloat("roll", change.rollDegrees.toFloat())
                putFloat("zoom", change.zoom.toFloat())
            }
        }
    }

    /** The photo taken, with the pose it was taken at, until it's saved, shared or retaken. */
    private val _photo = MutableStateFlow<HorizonPhoto?>(null)
    val photo: StateFlow<HorizonPhoto?> = _photo.asStateFlow()

    fun took(photo: HorizonPhoto) {
        _photo.value = photo
    }

    /** Adjusting the labels on a photo changes that photo only, not the live view's correction. */
    fun adjustPhoto(change: HorizonCalibration) {
        _photo.update { it?.copy(calibration = change) }
    }

    fun retake() {
        _photo.value = null
    }

    fun resetCalibration() = calibrate(HorizonCalibration())

    fun toggleLabels() {
        _showDistance.value = !_showDistance.value
        saved.edit { putBoolean("distance", _showDistance.value) }
    }

    private fun readCalibration() = HorizonCalibration(
        saved.getFloat("heading", 0f).toDouble(),
        saved.getFloat("pitch", 0f).toDouble(),
        saved.getFloat("roll", 0f).toDouble(),
        saved.getFloat("zoom", 1f).toDouble(),
    )

    companion object {
        const val MOVE_METERS = 250.0

        fun box(at: GeoPoint, range: Double): BoundingBox {
            val n = LoopPlanning.destination(at, range, 0.0).latitude
            val s = LoopPlanning.destination(at, range, 180.0).latitude
            val e = LoopPlanning.destination(at, range, 90.0).longitude
            val w = LoopPlanning.destination(at, range, 270.0).longitude
            return BoundingBox(s, minOf(w, e), n, maxOf(w, e))
        }
    }
}
