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
import com.jamesellette.trailmaster.core.model.ExplorePanel
import com.jamesellette.trailmaster.core.model.HikeStat
import com.jamesellette.trailmaster.core.model.HikeTotals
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
    /** Session 23C4: this year's hikes and all of them. */
    val thisYear: HikeTotals = HikeTotals(),
    val allTime: HikeTotals = HikeTotals(),
    val year: Int = java.time.Year.now().value,
    val preferences: UserPreferences = UserPreferences(),
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    recordingRepository: RecordingRepository,
    private val preferencesRepository: UserPreferencesRepository,
    private val profiles: com.jamesellette.trailmaster.core.integration.locator.ProfileRepository,
) : ViewModel() {

    val uiState: StateFlow<ProfileUiState> = combine(
        recordingRepository.observeRecordings(),
        preferencesRepository.preferences,
    ) { recordings, preferences ->
        val year = java.time.Year.now().value
        ProfileUiState(
            thisYear = HikeTotals.of(recordings, year),
            allTime = HikeTotals.of(recordings),
            year = year,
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

    fun setWatchMapPicture(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setWatchMapPicture(enabled) }
    }

    fun setCoordinateFormat(format: com.jamesellette.trailmaster.core.model.CoordinateFormat) {
        viewModelScope.launch { preferencesRepository.setCoordinateFormat(format) }
    }

    fun setBodyWeight(kg: Double?) = bodyStat { preferencesRepository.setBodyWeight(kg) }

    fun setBirthYear(year: Int?) = bodyStat { preferencesRepository.setBirthYear(year) }

    fun setSex(sex: com.jamesellette.trailmaster.core.model.Sex?) = bodyStat { preferencesRepository.setSex(sex) }

    fun setHeight(cm: Double?) = bodyStat { preferencesRepository.setHeight(cm) }

    /** Saves a body stat, then copies the stats to the account if the hiker has that on (Session 22B). */
    private fun bodyStat(save: suspend () -> Unit) {
        viewModelScope.launch {
            save()
            profiles.bodyStatsChanged()
        }
    }

    fun setOffRoute(settings: com.jamesellette.trailmaster.core.model.OffRouteSettings) {
        viewModelScope.launch { preferencesRepository.setOffRouteSettings(settings) }
    }

    fun setNavigation(settings: com.jamesellette.trailmaster.core.model.NavigationSettings) {
        viewModelScope.launch { preferencesRepository.setNavigationSettings(settings) }
    }

    fun setMaxHeartRate(bpm: Int?) = bodyStat { preferencesRepository.setMaxHeartRate(bpm) }

    /** The hiking screen's Peek stats (Session 23C2), also chosen in Settings > Customize (23C4). */
    fun togglePeekStat(stat: HikeStat) {
        viewModelScope.launch { preferencesRepository.setPeekStats(HikeStat.toggle(uiState.value.preferences.peekStats, stat)) }
    }

    /** Brings back every Explore panel slid away to a tab (Session 23C3). */
    fun showAllPanels() {
        viewModelScope.launch { ExplorePanel.entries.forEach { preferencesRepository.setPanelHidden(it, false) } }
    }

    fun setNorthReference(north: com.jamesellette.trailmaster.core.model.NorthReference) {
        viewModelScope.launch { preferencesRepository.setNorthReference(north) }
    }
}
