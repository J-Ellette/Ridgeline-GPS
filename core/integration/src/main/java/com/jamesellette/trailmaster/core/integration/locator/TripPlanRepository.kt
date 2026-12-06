/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.Credentials
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TripPlan
import com.jamesellette.trailmaster.core.model.TripPlanDraft
import com.jamesellette.trailmaster.core.model.TripPlanStatus
import com.jamesellette.trailmaster.core.model.TripPlans
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * The hiker's current trip plan (Session 22). The server holds the truth (and sends the overdue email);
 * the phone keeps a copy, encrypted, so the plan and its "I'm back" button show without signal.
 */
@Singleton
class TripPlanRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val store: CredentialStore,
    private val clock: Clock,
    private val queue: LivePositionQueue,
) {
    @Inject constructor(account: AccountRepository, store: CredentialStore, clock: Clock, queue: LivePositionQueue) :
        this(SupabaseClient(account.config, OkHttpClient()), account, store, clock, queue)

    private val lock = Mutex()
    private val _plan = MutableStateFlow(load())
    private val _serverPro = MutableStateFlow(store.load(PRO_ID)?.values?.get("pro") == "true")

    /** The current plan, or null. A closed plan stays for a day so "You're back" can show. */
    val plan: StateFlow<TripPlan?> = _plan.asStateFlow()

    /** Whether the server gives this account Pro (testers now; Play Billing later). */
    val serverPro: StateFlow<Boolean> = _serverPro.asStateFlow()

    /** The plan as the recorder should treat it now: sending positions only while it [TripPlan.sendsPositions]. */
    fun current(): TripPlan? = _plan.value?.takeIf { it.isCurrent(clock.instant()) }

    suspend fun create(draft: TripPlanDraft): TripPlan {
        val clean = TripPlans.cleaned(draft)
        val row = JSONObject()
            .put("hiker_name", clean.hikerName)
            .put("title", clean.title)
            .put("trailhead_name", clean.trailheadName ?: JSONObject.NULL)
            .put("trailhead_lat", clean.trailhead.latitude)
            .put("trailhead_lon", clean.trailhead.longitude)
            .put("route", if (clean.route.size >= 2) routeJson(clean.route) else JSONObject.NULL)
            .put("time_zone", clean.timeZone)
            .put("starts_at", clean.startsAt.toString())
            .put("return_by", clean.returnBy.toString())
            .put("alert_after_minutes", clean.alertAfterMinutes)
            .put("contact_name", clean.contactName)
            .put("contact_email", clean.contactEmail ?: JSONObject.NULL)
            .put("instructions", clean.instructions ?: JSONObject.NULL)
            .put("live", clean.live)
        val inserted = account.authorized { token -> client.insert(token, "trip_plans", JSONArray().put(row), returning = COLUMNS) }
        val plan = parse(inserted?.optJSONObject(0) ?: throw LocatorException(LocatorException.Reason.SERVER, "The plan wasn't saved"))
        lock.withLock {
            keep(plan)
            store.save(LAST_ID, Credentials(mapOf("json" to toJson(plan).toString())))
        }
        return plan
    }

    /** The last plan made on this phone, to fill in the next one (names, contact, instructions). */
    fun lastPlan(): TripPlan? =
        store.load(LAST_ID)?.values?.get("json")?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }

    /** "I'm back": closes the plan (and tells the contact if they were already alerted). Live sending stops. */
    suspend fun checkIn() = change("check_in") { it.copy(status = TripPlanStatus.BACK, backAt = clock.instant()) }

    /** A later return time; the overdue email waits for it (and the contact hears if they were alerted). */
    suspend fun extend(newReturnBy: Instant) = change("extend_plan", JSONObject().put("new_return_by", newReturnBy.toString())) {
        it.copy(draft = it.draft.copy(returnBy = newReturnBy), alertQueuedAt = null)
    }

    /** Ends the plan and its link. */
    suspend fun cancel() = change("cancel_plan") { it.copy(status = TripPlanStatus.CANCELLED) }

    /** Live track on (Pro) or off. */
    suspend fun setLive(on: Boolean) = change("set_live", JSONObject().put("on_", on)) { it.copy(draft = it.draft.copy(live = on)) }

    /** Reads the newest plan and the Pro check from the server again. */
    suspend fun refresh() {
        if (account.account.value == null) return
        val rows = account.authorized { token -> client.select(token, "trip_plans?select=$COLUMNS&order=created_at.desc&limit=1") }
        val pro = account.authorized { token -> client.rpc(token, "is_pro", JSONObject()) } == true
        lock.withLock {
            val newest = rows.optJSONObject(0)?.let(::parse)
            if (newest == null) forgetPlan() else keep(newest)
            _serverPro.value = pro
            store.save(PRO_ID, Credentials(mapOf("pro" to pro.toString())))
        }
    }

    /** Signing out or deleting the account forgets the plan on this phone. */
    suspend fun clearLocal() = lock.withLock {
        forgetPlan()
        store.delete(LAST_ID)
        _serverPro.value = false
        store.delete(PRO_ID)
    }

    private suspend fun change(function: String, args: JSONObject = JSONObject(), update: (TripPlan) -> TripPlan) {
        val plan = _plan.value ?: throw LocatorException(LocatorException.Reason.REFUSED, "No trip plan")
        account.authorized { token -> client.rpc(token, function, args.put("plan", plan.id)) }
        lock.withLock { keep(update(plan)) }
    }

    private fun keep(plan: TripPlan) {
        _plan.value = plan
        store.save(PLAN_ID, Credentials(mapOf("json" to toJson(plan).toString())))
        if (!plan.sendsPositions(clock.instant())) queue.clear(plan.id)
    }

    private fun forgetPlan() {
        _plan.value?.let { queue.clear(it.id) }
        _plan.value = null
        store.delete(PLAN_ID)
    }

    private fun load(): TripPlan? =
        store.load(PLAN_ID)?.values?.get("json")?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }

    internal companion object {
        const val PLAN_ID = "ridgeline-trip-plan"
        const val PRO_ID = "ridgeline-pro"
        const val LAST_ID = "ridgeline-last-plan"
        const val COLUMNS = "id,link_token,hiker_name,title,trailhead_name,trailhead_lat,trailhead_lon,route,time_zone,starts_at," +
            "return_by,alert_after_minutes,contact_name,contact_email,instructions,live,status,back_at,alert_queued_at,created_at"

        fun routeJson(route: List<GeoPoint>): JSONArray = JSONArray().apply {
            route.forEach { put(JSONArray().put(round(it.longitude)).put(round(it.latitude))) }
        }

        /** About 10 cm: plenty for a planned line, and a third smaller to send. */
        private fun round(v: Double) = Math.round(v * 1e6) / 1e6

        private fun time(o: JSONObject, key: String): Instant? =
            o.optString(key).takeIf { it.isNotEmpty() && it != "null" }?.let { OffsetDateTime.parse(it).toInstant() }

        private fun text(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }

        /** A plan row as PostgREST returns it (or as [toJson] stored it). */
        fun parse(o: JSONObject): TripPlan {
            val route = o.optJSONArray("route")?.let { a ->
                (0 until a.length()).map { i -> a.getJSONArray(i).let { GeoPoint(it.getDouble(1), it.getDouble(0)) } }
            }.orEmpty()
            return TripPlan(
                id = o.getString("id"),
                linkToken = o.getString("link_token"),
                draft = TripPlanDraft(
                    hikerName = o.getString("hiker_name"),
                    title = o.getString("title"),
                    trailheadName = text(o, "trailhead_name"),
                    trailhead = GeoPoint(o.getDouble("trailhead_lat"), o.getDouble("trailhead_lon")),
                    route = route,
                    timeZone = o.optString("time_zone", "UTC"),
                    startsAt = time(o, "starts_at")!!,
                    returnBy = time(o, "return_by")!!,
                    alertAfterMinutes = o.optInt("alert_after_minutes", 60),
                    contactName = o.getString("contact_name"),
                    contactEmail = text(o, "contact_email"),
                    instructions = text(o, "instructions"),
                    live = o.optBoolean("live"),
                ),
                status = when (o.optString("status")) {
                    "back" -> TripPlanStatus.BACK
                    "cancelled" -> TripPlanStatus.CANCELLED
                    else -> TripPlanStatus.PLANNED
                },
                backAt = time(o, "back_at"),
                alertQueuedAt = time(o, "alert_queued_at"),
                createdAt = time(o, "created_at") ?: Instant.EPOCH,
            )
        }

        fun toJson(p: TripPlan): JSONObject = JSONObject()
            .put("id", p.id)
            .put("link_token", p.linkToken)
            .put("hiker_name", p.draft.hikerName)
            .put("title", p.draft.title)
            .put("trailhead_name", p.draft.trailheadName ?: JSONObject.NULL)
            .put("trailhead_lat", p.draft.trailhead.latitude)
            .put("trailhead_lon", p.draft.trailhead.longitude)
            .put("route", routeJson(p.draft.route))
            .put("time_zone", p.draft.timeZone)
            .put("starts_at", p.draft.startsAt.atOffset(java.time.ZoneOffset.UTC).toString())
            .put("return_by", p.draft.returnBy.atOffset(java.time.ZoneOffset.UTC).toString())
            .put("alert_after_minutes", p.draft.alertAfterMinutes)
            .put("contact_name", p.draft.contactName)
            .put("contact_email", p.draft.contactEmail ?: JSONObject.NULL)
            .put("instructions", p.draft.instructions ?: JSONObject.NULL)
            .put("live", p.draft.live)
            .put("status", p.status.name.lowercase())
            .put("back_at", p.backAt?.atOffset(java.time.ZoneOffset.UTC)?.toString() ?: JSONObject.NULL)
            .put("alert_queued_at", p.alertQueuedAt?.atOffset(java.time.ZoneOffset.UTC)?.toString() ?: JSONObject.NULL)
            .put("created_at", p.createdAt.atOffset(java.time.ZoneOffset.UTC).toString())
    }
}
