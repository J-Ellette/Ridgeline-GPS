package com.jamesellette.trailmaster.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class ExploreViewModel @Inject constructor(
    repository: TrailRepository,
) : ViewModel() {
    /** Live count from the on-device database; proves the tab is wired to its repository. */
    val count: StateFlow<Int> = repository.observeTrailCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
