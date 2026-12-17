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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.integration.locator.Account
import com.jamesellette.trailmaster.core.integration.locator.AccountActions
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.ProfileRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.TripPlanRepository
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Route
import com.jamesellette.trailmaster.core.model.TripPlan
import com.jamesellette.trailmaster.core.model.TripPlanDraft
import com.jamesellette.trailmaster.core.model.TripPlanProblem
import com.jamesellette.trailmaster.core.model.TripPlans
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The new-plan form as the user fills it in. */
data class PlanForm(
    val title: String = "",
    val hikerName: String = "",
    val routeId: Long? = null,
    val trailheadName: String = "",
    val startsAt: Instant,
    val returnBy: Instant,
    val graceMinutes: Int = 60,
    val contactName: String = "",
    val contactEmail: String = "",
    val instructions: String = "",
    val live: Boolean = false,
)

data class TripPlanUiState(
    val available: Boolean,
    val account: Account?,
    val plan: TripPlan?,
    val canGoLive: Boolean,
    val routes: List<Route> = emptyList(),
    val form: PlanForm,
    val problems: List<TripPlanProblem> = emptyList(),
    /** No route chosen and no position known: the plan has no trailhead to give. */
    val noTrailhead: Boolean = false,
    val busy: Boolean = false,
    val error: LocatorException.Reason? = null,
)

/** Something for the screen to do once: open the share sheet with the plan just made. */
data class ShareRequest(val plan: TripPlan)

@HiltViewModel
class TripPlanViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountRepository,
    private val actions: AccountActions,
    private val profiles: ProfileRepository,
    private val plans: TripPlanRepository,
    private val routes: RouteRepository,
    entitlements: EntitlementRepository,
    private val clock: Clock,
) : ViewModel() {
    private val form = MutableStateFlow(initialForm())
    private val transient = MutableStateFlow(Transient())
    private val _share = MutableStateFlow<ShareRequest?>(null)
    val share: StateFlow<ShareRequest?> = _share.asStateFlow()

    private data class Transient(
        val busy: Boolean = false,
        val error: LocatorException.Reason? = null,
        val problems: List<TripPlanProblem> = emptyList(),
        val noTrailhead: Boolean = false,
        /** "Plan another trip" after checking in: the form shows instead of the closed plan. */
        val newOver: String? = null,
    )

    val state: StateFlow<TripPlanUiState> = combine(
        combine(accounts.account, plans.plan, plans.serverPro, entitlements.tier) { a, p, pro, tier -> Quad(a, p, pro, tier) },
        routes.observeRoutes(),
        form,
        transient,
    ) { (account, plan, serverPro, tier), saved, f, t ->
        TripPlanUiState(
            available = accounts.available,
            account = account,
            plan = plan?.takeIf { it.isCurrent(clock.instant()) && it.id != t.newOver },
            canGoLive = serverPro || tier == AccessTier.PRO,
            routes = saved.filter { it.geometry.size >= 2 },
            form = f,
            problems = t.problems,
            noTrailhead = t.noTrailhead,
            busy = t.busy,
            error = t.error,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripPlanUiState(accounts.available, accounts.account.value, null, false, form = form.value))

    private data class Quad(val a: Account?, val p: TripPlan?, val pro: Boolean, val tier: AccessTier)

    init {
        refresh()
        // The name the contact knows comes from the profile when the form has none (Session 22B).
        viewModelScope.launch {
            profiles.profile.collect { p ->
                val name = p?.displayName.orEmpty()
                if (name.isNotEmpty()) form.update { f -> if (f.hikerName.isBlank()) f.copy(hikerName = name) else f }
            }
        }
    }

    fun refresh() = run(quiet = true) { plans.refresh() }

    // --- The account (sign-in itself is the account module's SignInPanel) ----------------------------------

    fun signOut() = run { actions.signOut() }

    fun deleteAccount() = run { actions.deleteAccount() }

    // --- The form ---------------------------------------------------------------------------------------

    fun edit(change: (PlanForm) -> PlanForm) {
        form.update(change)
        transient.update { it.copy(problems = emptyList(), noTrailhead = false, error = null) }
    }

    fun create() {
        val f = form.value
        val route = f.routeId?.let { id -> state.value.routes.firstOrNull { it.id == id } }
        val trailhead = route?.geometry?.firstOrNull() ?: lastKnownPosition()
        if (trailhead == null) {
            transient.update { it.copy(noTrailhead = true) }
            return
        }
        val draft = TripPlanDraft(
            hikerName = f.hikerName,
            title = f.title.ifBlank { route?.name.orEmpty() },
            trailheadName = f.trailheadName,
            trailhead = trailhead,
            route = route?.geometry.orEmpty(),
            timeZone = ZoneId.systemDefault().id,
            startsAt = f.startsAt,
            returnBy = f.returnBy,
            alertAfterMinutes = f.graceMinutes,
            contactName = f.contactName,
            contactEmail = f.contactEmail,
            instructions = f.instructions,
            live = f.live && state.value.canGoLive,
        )
        val problems = TripPlans.problems(TripPlans.cleaned(draft), clock.instant())
        if (problems.isNotEmpty()) {
            transient.update { it.copy(problems = problems) }
            return
        }
        run {
            val plan = plans.create(draft)
            _share.value = ShareRequest(plan)
        }
    }

    fun shareAgain() {
        state.value.plan?.let { _share.value = ShareRequest(it) }
    }

    fun shared() {
        _share.value = null
    }

    // --- An open plan -------------------------------------------------------------------------------------

    fun checkIn() = run { plans.checkIn() }

    fun extendBy(minutes: Long) = run {
        val plan = plans.plan.value ?: return@run
        // From the planned return time, or from now if that's already passed.
        val base = maxOf(plan.draft.returnBy, clock.instant())
        plans.extend(base.plus(Duration.ofMinutes(minutes)).truncatedTo(ChronoUnit.MINUTES))
    }

    fun cancel() = run {
        plans.cancel()
        form.value = initialForm()
    }

    fun setLive(on: Boolean) = run { plans.setLive(on) }

    /** After "I'm back": start a fresh form. */
    fun newPlan() {
        form.value = initialForm()
        transient.update { it.copy(newOver = plans.plan.value?.id) }
    }

    fun dismissError() = transient.update { it.copy(error = null) }

    // --- Helpers ------------------------------------------------------------------------------------------

    private fun run(quiet: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch {
            transient.update { it.copy(busy = !quiet, error = null) }
            try {
                block()
            } catch (e: LocatorException) {
                if (!quiet) transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }

    private fun initialForm(): PlanForm {
        val now = clock.instant().truncatedTo(ChronoUnit.MINUTES)
        // Four hours out, on a quarter hour.
        val back = now.plus(Duration.ofHours(4)).let { t ->
            val minutes = t.atZone(ZoneId.systemDefault()).minute
            t.plus(Duration.ofMinutes(((15 - minutes % 15) % 15).toLong()))
        }
        val last = plans.lastPlan()?.draft
        return PlanForm(
            hikerName = last?.hikerName ?: profiles.profile.value?.displayName.orEmpty(),
            startsAt = now,
            returnBy = back,
            graceMinutes = last?.alertAfterMinutes ?: 60,
            contactName = last?.contactName.orEmpty(),
            contactEmail = last?.contactEmail.orEmpty(),
            instructions = last?.instructions.orEmpty(),
        )
    }

    @SuppressLint("MissingPermission") // checked just above
    private fun lastKnownPosition(): GeoPoint? = sosPosition()?.point

    @SuppressLint("MissingPermission")
    fun sosPosition(): com.jamesellette.trailmaster.core.ui.SosPosition? {
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (!granted) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return lm.getProviders(true)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let {
                com.jamesellette.trailmaster.core.ui.SosPosition(
                    GeoPoint(it.latitude, it.longitude), if (it.hasAccuracy()) it.accuracy else null, it.time,
                )
            }
    }
}
