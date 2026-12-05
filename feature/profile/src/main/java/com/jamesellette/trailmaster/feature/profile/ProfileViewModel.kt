/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UserPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfileUiState(
    val finishedHikes: Int = 0,
    val totalDistanceMeters: Double = 0.0,
    val preferences: UserPreferences = UserPreferences(),
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    recordingRepository: RecordingRepository,
    private val preferencesRepository: UserPreferencesRepository,
) : ViewModel() {

    val uiState: StateFlow<ProfileUiState> = combine(
        recordingRepository.observeRecordings(),
        preferencesRepository.preferences,
    ) { recordings, preferences ->
        val finished = recordings.filter { it.status == RecordingStatus.FINISHED }
        ProfileUiState(
            finishedHikes = finished.size,
            totalDistanceMeters = finished.sumOf { it.distanceMeters },
            preferences = preferences,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUiState())

    fun setUnitSystem(unitSystem: UnitSystem) {
        viewModelScope.launch { preferencesRepository.setUnitSystem(unitSystem) }
    }

    fun setThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(themeMode) }
    }

    fun setHighContrast(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setHighContrast(enabled) }
    }

    fun setCoordinateFormat(format: com.jamesellette.trailmaster.core.model.CoordinateFormat) {
        viewModelScope.launch { preferencesRepository.setCoordinateFormat(format) }
    }

    fun setBodyWeight(kg: Double?) {
        viewModelScope.launch { preferencesRepository.setBodyWeight(kg) }
    }

    fun setOffRoute(settings: com.jamesellette.trailmaster.core.model.OffRouteSettings) {
        viewModelScope.launch { preferencesRepository.setOffRouteSettings(settings) }
    }

    fun setNavigation(settings: com.jamesellette.trailmaster.core.model.NavigationSettings) {
        viewModelScope.launch { preferencesRepository.setNavigationSettings(settings) }
    }

    fun setMaxHeartRate(bpm: Int?) {
        viewModelScope.launch { preferencesRepository.setMaxHeartRate(bpm) }
    }

    fun setNorthReference(north: com.jamesellette.trailmaster.core.model.NorthReference) {
        viewModelScope.launch { preferencesRepository.setNorthReference(north) }
    }
}
