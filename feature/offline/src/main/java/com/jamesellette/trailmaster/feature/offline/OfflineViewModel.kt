package com.jamesellette.trailmaster.feature.offline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.OfflineRegionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class OfflineViewModel @Inject constructor(
    repository: OfflineRegionRepository,
) : ViewModel() {
    /** Live count from the on-device database; proves the tab is wired to its repository. */
    val count: StateFlow<Int> = repository.observeRegions().map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
