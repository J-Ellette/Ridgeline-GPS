package com.jamesellette.trailmaster.feature.record

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class RecordViewModel @Inject constructor(
    repository: RecordingRepository,
) : ViewModel() {
    /** Live count from the on-device database; proves the tab is wired to its repository. */
    val count: StateFlow<Int> = repository.observeRecordings().map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)
}
