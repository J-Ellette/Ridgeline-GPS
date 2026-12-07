/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.jamesellette.trailmaster.feature.map

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.HazardFlag
import com.jamesellette.trailmaster.core.integration.locator.HazardReportRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.SupabaseClient
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardDraft
import com.jamesellette.trailmaster.core.model.HazardProblem
import com.jamesellette.trailmaster.core.model.HazardReports
import com.jamesellette.trailmaster.core.model.HazardVote
import com.jamesellette.trailmaster.feature.account.PictureMaker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** What the hazard sheets show besides the hazard itself. */
data class HazardUiState(
    val available: Boolean,
    val signedIn: Boolean = false,
    val busy: Boolean = false,
    val problems: List<HazardProblem> = emptyList(),
    val error: LocatorException.Reason? = null,
    val photoFailed: Boolean = false,
    /** The report just made: the form shows its thank-you. */
    val sent: Boolean = false,
    /** It's on the phone but not sent yet (no signal). */
    val waiting: Boolean = false,
)

/**
 * Hazard reports on the map and trail pages (Session 23): what's in view (from the phone, refreshed from
 * the server when the map stops moving), the one tapped, and reporting, voting, flagging and taking down.
 */
@HiltViewModel
class HazardsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: HazardRepository,
    private val reports: HazardReportRepository,
    private val accounts: AccountRepository,
    private val clock: Clock,
) : ViewModel() {
    private val area = MutableStateFlow<BoundingBox?>(null)
    private val selectedId = MutableStateFlow<String?>(null)
    private val transient = MutableStateFlow(HazardUiState(reports.available))
    private var fetched: Pair<BoundingBox, Instant>? = null

    /** Active reports in the last area the map showed (with some margin). */
    val inView: StateFlow<List<Hazard>> = area.filterNotNull()
        .flatMapLatest { store.activeHazards(it) }
        .map { list -> list.filter { HazardReports.showing(it, clock.instant()) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selected: StateFlow<Hazard?> = selectedId
        .flatMapLatest { id -> if (id == null) flowOf(null) else store.observe(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<HazardUiState> = combine(accounts.account, transient) { a, t -> t.copy(signedIn = a != null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HazardUiState(reports.available, accounts.account.value != null))

    private val _photo = MutableStateFlow<ImageBitmap?>(null)
    /** The selected report's photo, once loaded. */
    val photo: StateFlow<ImageBitmap?> = _photo.asStateFlow()
    private val http by lazy { OkHttpClient() }

    init {
        // Anything reported without signal goes up when the app opens with some.
        viewModelScope.launch { runCatching { reports.sendPending() } }
        viewModelScope.launch { runCatching { store.deleteExpired() } }
    }

    /** The map stopped moving over [bounds]: show what's stored there, and ask the server now and then. */
    fun onArea(bounds: BoundingBox) {
        val padded = bounds.padded(PAD)
        area.value = padded
        val last = fetched
        val fresh = last != null && last.first.contains(bounds) && Duration.between(last.second, clock.instant()) < REFETCH
        if (fresh || !reports.available) return
        fetched = padded to clock.instant()
        viewModelScope.launch {
            runCatching { reports.refreshArea(padded) }.onFailure { fetched = last }
        }
    }

    fun select(id: String?) {
        if (id != selectedId.value) _photo.value = null
        selectedId.value = id
        transient.update { it.copy(error = null) }
        if (id != null) viewModelScope.launch {
            val url = store.get(id)?.photoUrl ?: return@launch
            _photo.value = withContext(Dispatchers.IO) {
                runCatching {
                    val request = Request.Builder().url(url).header("User-Agent", SupabaseClient.USER_AGENT).build()
                    http.newCall(request).execute().use { r -> r.body?.bytes()?.takeIf { r.isSuccessful } }
                        ?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
                }.getOrNull()
            }
        }
    }

    fun report(draft: HazardDraft, photoUri: Uri?) {
        val problems = HazardReports.problems(draft)
        if (problems.isNotEmpty()) {
            transient.update { it.copy(problems = problems) }
            return
        }
        run {
            val jpeg = photoUri?.let { PictureMaker.photoFromUri(context, it) }
            if (photoUri != null && jpeg == null) {
                transient.update { it.copy(photoFailed = true) }
                return@run
            }
            val id = reports.report(draft, jpeg)
            transient.update { it.copy(sent = true, waiting = store.get(id)?.synced == false) }
        }
    }

    fun vote(id: String, vote: HazardVote) = run { reports.vote(id, vote) }

    fun flag(id: String, reason: HazardFlag) = run {
        reports.flag(id, reason)
        select(null)
    }

    fun takeDown(id: String) = run {
        reports.takeDown(id)
        select(null)
    }

    fun edited() = transient.update { it.copy(problems = emptyList(), error = null, photoFailed = false) }

    /** The report form closed: next time it opens fresh. */
    fun formClosed() = transient.update { it.copy(sent = false, waiting = false, problems = emptyList(), error = null, photoFailed = false) }

    fun dismissError() = transient.update { it.copy(error = null, photoFailed = false) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            transient.update { it.copy(busy = true, error = null, problems = emptyList(), photoFailed = false) }
            try {
                block()
            } catch (e: LocatorException) {
                transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        /** A third of the view on each side, so a small pan needs no new fetch. */
        const val PAD = 0.33
        val REFETCH: Duration = Duration.ofMinutes(3)

        fun BoundingBox.padded(f: Double): BoundingBox {
            val dLat = (north - south) * f
            val dLon = (east - west) * f
            return BoundingBox(south - dLat, west - dLon, north + dLat, east + dLon)
        }

        fun BoundingBox.contains(b: BoundingBox) = b.south >= south && b.north <= north && b.west >= west && b.east <= east
    }
}
