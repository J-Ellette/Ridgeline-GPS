/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.safety

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.recording.Recorder
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.integration.locator.Account
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.GroupHikeRepository
import com.jamesellette.trailmaster.core.integration.locator.GroupProblem
import com.jamesellette.trailmaster.core.integration.locator.ProfileRepository
import com.jamesellette.trailmaster.core.integration.locator.TripPlanRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GroupHike
import com.jamesellette.trailmaster.core.model.GroupHikes
import com.jamesellette.trailmaster.core.model.GroupStanding
import com.jamesellette.trailmaster.core.model.GroupStandings
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.Trail
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** A line a group hike can follow: a saved route or a Wishlist trail. */
data class GroupLine(val key: String, val name: String, val line: List<GeoPoint>, val trailId: String?) {
    companion object {
        fun of(route: Route) = GroupLine("r${route.id}", route.name, route.geometry, null)
        fun of(trail: Trail) = GroupLine("t${trail.id}", trail.name, trail.geometry, trail.id)
    }
}

/** What can be picked: the trail the screen was opened from first (so it's the one filled in), then saved routes and the Wishlist. */
internal fun groupLines(opened: Trail?, routes: List<Route>, wished: List<Trail>): List<GroupLine> =
    (listOfNotNull(opened).map(GroupLine::of) + routes.map(GroupLine::of) + wished.map(GroupLine::of))
        .filter { it.line.size >= 2 }
        .distinctBy { it.key }

/** What the hiker typed and picked before starting or joining. */
data class GroupForm(
    val lineKey: String? = null,
    val title: String = "",
    val hours: Int = 8,
    val name: String = "",
    val code: String = "",
)

/** Asking before anything is shared. */
enum class GroupConfirm { START, JOIN, END, LEAVE }

data class GroupHikeUiState(
    val available: Boolean,
    val account: Account?,
    val canStart: Boolean,
    val group: GroupHike?,
    val standings: List<GroupStanding>,
    val recording: Boolean,
    val lines: List<GroupLine>,
    val form: GroupForm,
    val layers: LayerSelection?,
    val busy: Boolean = false,
    val problem: GroupProblem? = null,
    val confirm: GroupConfirm? = null,
    val pretending: Boolean = false,
    /** Opened from a trail's page: starting comes before joining. */
    val fromTrail: Boolean = false,
) {
    val chosen: GroupLine? get() = lines.firstOrNull { it.key == form.lineKey }
    val codeValid: Boolean get() = GroupHikes.code(form.code) != null
}

@HiltViewModel
class GroupHikeViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val accounts: AccountRepository,
    private val groups: GroupHikeRepository,
    private val plans: TripPlanRepository,
    profiles: ProfileRepository,
    routes: RouteRepository,
    trails: TrailRepository,
    recorder: Recorder,
    preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    private val form = MutableStateFlow(
        GroupForm(
            name = profiles.profile.value?.displayName.orEmpty(),
            code = savedState.get<String>(CODE_KEY)?.let { GroupHikes.code(it) }?.let(GroupHikes::display).orEmpty(),
        ),
    )
    private val transient = MutableStateFlow(Transient())
    private var standingsFor: String? = null
    private var standings: GroupStandings? = null
    private var polling: Job? = null

    private data class Transient(val busy: Boolean = false, val problem: GroupProblem? = null, val confirm: GroupConfirm? = null)

    private val openedFrom: String? = savedState[TRAIL_KEY]

    // The opened trail is read once, before any line shows, so another one is never filled in first.
    private val lines = combine(
        flow { emit(openedFrom?.let { trails.observeTrail(it).first() }) },
        routes.observeRoutes(),
        trails.observeSavedTrails(SavedList.WISHLIST),
        ::groupLines,
    )

    private val layers = combine(preferences.preferences, entitlements.tier) { p, tier -> p.mapLayers.allowedFor(tier) }

    val state: StateFlow<GroupHikeUiState> = combine(
        combine(accounts.account, plans.serverPro, entitlements.tier, groups.group) { a, pro, tier, g -> Quad(a, pro || tier == AccessTier.PRO, g, Unit) },
        recorder.state.map { it is RecorderState.Active },
        combine(lines, layers) { l, ly -> l to ly },
        form,
        transient,
    ) { (account, canStart, group, _), recording, (lines, layers), f, t ->
        GroupHikeUiState(
            available = accounts.available,
            account = account,
            canStart = canStart,
            group = group,
            standings = group?.let(::standingsOf).orEmpty(),
            recording = recording,
            lines = lines,
            form = if (f.lineKey == null && lines.isNotEmpty()) f.copy(lineKey = lines.first().key, title = f.title.ifBlank { lines.first().name }) else f,
            layers = layers,
            busy = t.busy,
            problem = t.problem,
            confirm = t.confirm,
            pretending = groups.pretending,
            fromTrail = openedFrom != null,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        GroupHikeUiState(accounts.available, accounts.account.value, false, groups.group.value, emptyList(), false, emptyList(), form.value, null),
    )

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    @Synchronized
    private fun standingsOf(group: GroupHike): List<GroupStanding> {
        if (standingsFor != group.id) {
            standingsFor = group.id
            standings = GroupStandings(group.route)
        }
        return standings!!.of(group)
    }

    /** While the screen shows: read the group now and about once a minute. */
    fun resumed() {
        polling?.cancel()
        polling = viewModelScope.launch {
            while (isActive) {
                runCatching { groups.refresh() }
                delay(REFRESH_MILLIS)
            }
        }
    }

    fun paused() {
        polling?.cancel()
        polling = null
    }

    /** Changes the form as shown (with the first line already picked). */
    fun edit(change: (GroupForm) -> GroupForm) = form.update { change(state.value.form) }

    fun chooseLine(line: GroupLine) = form.update { it.copy(lineKey = line.key, title = line.name) }

    fun ask(confirm: GroupConfirm?) = transient.update { it.copy(confirm = confirm, problem = null) }

    fun start() {
        val s = state.value
        val line = s.chosen ?: return
        run { groups.start(s.form.title.ifBlank { line.name }, line.line, line.trailId, s.form.hours, s.form.name) }
    }

    fun join() {
        val code = GroupHikes.code(state.value.form.code) ?: return
        run { groups.join(code, state.value.form.name) }
    }

    fun leave() = run { groups.leave() }

    fun end() = run { groups.end() }

    fun remove(memberId: String) = run { groups.remove(memberId) }

    /** The leader asks everyone to meet where the leader's phone is now. */
    fun regroupHere() {
        val here = lastKnownPosition()
        if (here == null) {
            transient.update { it.copy(problem = GroupProblem.INVALID) }
            return
        }
        run { groups.regroup(here, null) }
    }

    fun clearRegroup() = run { groups.regroup(null, null) }

    fun dismiss() = run { groups.dismiss() }

    fun dismissProblem() = transient.update { it.copy(problem = null) }

    private fun run(block: suspend () -> Unit) {
        if (transient.value.busy) return
        transient.update { it.copy(busy = true, problem = null, confirm = null) }
        viewModelScope.launch {
            val problem = try {
                block()
                null
            } catch (e: Exception) {
                GroupProblem.of(e)
            }
            transient.update { it.copy(busy = false, problem = problem) }
        }
    }

    @SuppressLint("MissingPermission") // checked just above
    private fun lastKnownPosition(): GeoPoint? {
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (!granted) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { GeoPoint(it.latitude, it.longitude) }
    }

    companion object {
        const val CODE_KEY = "code"
        const val TRAIL_KEY = "trailId"
        private const val REFRESH_MILLIS = 60_000L
    }
}
