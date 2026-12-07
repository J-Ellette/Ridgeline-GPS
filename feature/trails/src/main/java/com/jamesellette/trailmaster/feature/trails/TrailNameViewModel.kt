/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.TrailNameRepository
import com.jamesellette.trailmaster.core.model.NameSuggestion
import com.jamesellette.trailmaster.core.model.NameSuggestionDraft
import com.jamesellette.trailmaster.core.model.NameSuggestionProblem
import com.jamesellette.trailmaster.core.model.TrailNames
import com.jamesellette.trailmaster.feature.account.PictureMaker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrailNameUiState(
    val available: Boolean,
    val signedIn: Boolean = false,
    /** What this hiker already sent for the trail, newest first. */
    val mine: List<NameSuggestion> = emptyList(),
    val busy: Boolean = false,
    val problems: List<NameSuggestionProblem> = emptyList(),
    val error: LocatorException.Reason? = null,
    /** The photo couldn't be read. */
    val photoFailed: Boolean = false,
    /** Sent: the form shows its thank-you. */
    val sent: Boolean = false,
)

/** "Suggest a name" and "Suggest a name change" on a trail's page (Session 22C). */
@HiltViewModel
class TrailNameViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val accounts: AccountRepository,
    private val names: TrailNameRepository,
) : ViewModel() {
    private val trailId: String = checkNotNull(savedState.get<String>(TrailViewModel.TRAIL_ID_KEY))

    private data class Transient(
        val mine: List<NameSuggestion> = emptyList(),
        val busy: Boolean = false,
        val problems: List<NameSuggestionProblem> = emptyList(),
        val error: LocatorException.Reason? = null,
        val photoFailed: Boolean = false,
        val sent: Boolean = false,
    )

    private val transient = MutableStateFlow(Transient())

    val state: StateFlow<TrailNameUiState> = combine(accounts.account, transient) { a, t ->
        TrailNameUiState(accounts.available, a != null, if (a != null) t.mine else emptyList(), t.busy, t.problems, t.error, t.photoFailed, t.sent)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrailNameUiState(accounts.available, accounts.account.value != null))

    init {
        // The hiker's own suggestions for this trail, read again whenever they sign in.
        viewModelScope.launch {
            accounts.account.map { it?.userId }.distinctUntilChanged().collect { if (it != null) loadMine() }
        }
    }

    private suspend fun loadMine() {
        runCatching { names.mine(trailId) }.onSuccess { list -> transient.update { it.copy(mine = list) } }
    }

    /** Checks [draft]; if it's fine, sends it with the photo at [photo]. */
    fun submit(draft: NameSuggestionDraft, photo: Uri?) {
        val problems = TrailNames.problems(draft)
        if (problems.isNotEmpty()) {
            transient.update { it.copy(problems = problems) }
            return
        }
        viewModelScope.launch {
            transient.update { it.copy(busy = true, error = null, problems = emptyList(), photoFailed = false) }
            try {
                val jpeg = photo?.let { PictureMaker.photoFromUri(context, it) }
                if (photo != null && jpeg == null) {
                    transient.update { it.copy(photoFailed = true) }
                    return@launch
                }
                names.submit(draft, jpeg)
                transient.update { it.copy(sent = true) }
                loadMine()
            } catch (e: LocatorException) {
                transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }

    /** A field changed: the old problems no longer apply. */
    fun edited() = transient.update { it.copy(problems = emptyList(), error = null, photoFailed = false) }

    /** The sheet closed: next time it opens on a fresh form. */
    fun closed() = transient.update { it.copy(sent = false, problems = emptyList(), error = null, photoFailed = false) }

    fun dismissError() = transient.update { it.copy(error = null, photoFailed = false) }
}
