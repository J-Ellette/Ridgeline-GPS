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
import com.jamesellette.trailmaster.core.model.GroupHike
import com.jamesellette.trailmaster.core.model.GroupMember
import com.jamesellette.trailmaster.core.model.GroupPosition
import com.jamesellette.trailmaster.core.model.LineTracker
import com.jamesellette.trailmaster.core.model.RegroupPoint
import java.time.Clock
import java.time.Duration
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

/** Why a group action failed, as the screen tells it. */
enum class GroupProblem {
    /** Starting a group hike needs Pro. */
    PRO,

    /** Already in another group hike. */
    BUSY,

    /** No open group with that code (ended, or mistyped). */
    GONE,

    /** The group has its 20 people. */
    FULL,

    /** The leader took this hiker out of the group. */
    REMOVED,

    /** A name, title or place the server wouldn't take. */
    INVALID,
    OFFLINE,
    SIGNED_OUT,
    OTHER,
    ;

    companion object {
        fun of(e: Throwable): GroupProblem = when {
            e !is LocatorException -> OTHER
            e.reason == LocatorException.Reason.OFFLINE -> OFFLINE
            e.reason == LocatorException.Reason.SIGNED_OUT || e.message == "signed_out" -> SIGNED_OUT
            e.message == "pro" -> PRO
            e.message == "busy" -> BUSY
            e.message == "gone" -> GONE
            e.message == "full" -> FULL
            e.message == "removed" -> REMOVED
            e.message in setOf("group", "name", "place", "hours") -> INVALID
            else -> OTHER
        }
    }
}

/**
 * The group hike this phone is in (Session X4). The server holds the truth; the phone keeps the last copy,
 * encrypted, so the group still shows (with its age) without signal. One group at a time.
 *
 * Debug builds can also run a pretend group with two made-up hikers ([startPretend]), so the screen and the
 * notices can be tried on an emulator with no one else and no server.
 */
@Singleton
class GroupHikeRepository internal constructor(
    private val client: SupabaseClient,
    private val account: AccountRepository,
    private val store: CredentialStore,
    private val clock: Clock,
) {
    @Inject constructor(account: AccountRepository, store: CredentialStore, clock: Clock) :
        this(SupabaseClient(account.config, OkHttpClient()), account, store, clock)

    private val lock = Mutex()
    private val _group = MutableStateFlow(load())
    @Volatile private var pretend: PretendGroup? = null

    /** The group, open or just ended (until it's dismissed), or null. */
    val group: StateFlow<GroupHike?> = _group.asStateFlow()

    val pretending: Boolean get() = pretend != null

    /** The group while it's open: positions are sent and read only then. */
    fun current(): GroupHike? = _group.value?.takeIf { it.open(clock.instant()) }

    /** Starts a group hike (Pro, checked by the server) and becomes its leader. */
    suspend fun start(title: String, route: List<GeoPoint>, trailId: String?, hours: Int, name: String): GroupHike {
        val args = JSONObject()
            .put("title", title.trim())
            .put("route", TripPlanRepository.routeJson(route))
            .put("trail_id", trailId ?: JSONObject.NULL)
            .put("hours", hours)
            .put("display_name", name.trim())
        val id = account.authorized { token -> client.rpc(token, "group_start", args) } as? String
            ?: throw LocatorException(LocatorException.Reason.SERVER, "No group in the reply")
        return read(id) ?: throw LocatorException(LocatorException.Reason.SERVER, "The group wasn't found")
    }

    /** Joins with an invite code (free, signed in). */
    suspend fun join(code: String, name: String): GroupHike {
        val args = JSONObject().put("code", code).put("display_name", name.trim())
        val id = account.authorized { token -> client.rpc(token, "group_join", args) } as? String
            ?: throw LocatorException(LocatorException.Reason.SERVER, "No group in the reply")
        return read(id) ?: throw LocatorException(LocatorException.Reason.SERVER, "The group wasn't found")
    }

    /** Reads the group again (or finds the one this account is in, after a reinstall). */
    suspend fun refresh(): GroupHike? {
        pretend?.let { p -> return lock.withLock { p.state(clock.instant()).also { keep(it) } } }
        if (account.account.value == null) return null
        val id = _group.value?.id
            ?: (account.authorized { token -> client.rpc(token, "group_mine", JSONObject()) } as? String)
            ?: return null
        return read(id)
    }

    /** This phone's newest position; the server keeps only the newest of each member's. */
    suspend fun sendPosition(position: GroupPosition) {
        val group = current() ?: return
        pretend?.let { p ->
            p.mine = position
            return
        }
        val args = JSONObject()
            .put("grp", group.id)
            .put("recorded_at", position.recordedAt.toString())
            .put("lat", position.point.latitude)
            .put("lon", position.point.longitude)
            .put("accuracy_m", position.accuracyMeters?.toDouble() ?: JSONObject.NULL)
        account.authorized { token -> client.rpc(token, "group_position", args) }
    }

    /** Leaves the group (the leader leaving ends it for everyone). */
    suspend fun leave() {
        val group = _group.value ?: return
        if (pretend == null && group.open(clock.instant())) {
            account.authorized { token -> client.rpc(token, "group_leave", JSONObject().put("grp", group.id)) }
        }
        lock.withLock { forget() }
    }

    /** The leader ends the hike: sharing stops for everyone and the positions are deleted. */
    suspend fun end() = leaderAction("group_end", JSONObject()) { it.endedAt = clock.instant() }

    /** The leader takes someone out of the group. */
    suspend fun remove(memberId: String) = leaderAction("group_remove", JSONObject().put("member", memberId)) { it.removed += memberId }

    /** The leader drops a regroup point at [point], or clears it with null. */
    suspend fun regroup(point: GeoPoint?, name: String?) = leaderAction(
        "group_regroup",
        JSONObject()
            .put("lat", point?.latitude ?: JSONObject.NULL)
            .put("lon", point?.longitude ?: JSONObject.NULL)
            .put("name", name?.trim()?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL),
    ) { p -> p.regroup = point?.let { RegroupPoint(it, name?.trim()?.takeIf { n -> n.isNotEmpty() }, clock.instant()) } }

    /** Clears an ended group from this phone ("Done"). */
    suspend fun dismiss() = lock.withLock { forget() }

    /** Debug builds: a group with two made-up hikers along [route], for trying the screen alone. */
    suspend fun startPretend(title: String, route: List<GeoPoint>, name: String): GroupHike = lock.withLock {
        val p = PretendGroup(title, route, name, clock.instant())
        pretend = p
        p.state(clock.instant()).also { keep(it) }
    }

    /** Signing out or deleting the account forgets the group on this phone. */
    suspend fun clearLocal() = lock.withLock { forget() }

    private suspend fun leaderAction(function: String, args: JSONObject, pretendChange: (PretendGroup) -> Unit) {
        val group = _group.value ?: throw LocatorException(LocatorException.Reason.REFUSED, "No group")
        pretend?.let { p ->
            lock.withLock {
                pretendChange(p)
                keep(p.state(clock.instant()))
            }
            return
        }
        account.authorized { token -> client.rpc(token, function, args.put("grp", group.id)) }
        read(group.id)
    }

    private suspend fun read(id: String): GroupHike? {
        val o = account.authorized { token -> client.rpc(token, "group_state", JSONObject().put("grp", id)) } as? JSONObject
        return lock.withLock {
            if (o == null) {
                // Not a member any more (left on another phone, taken out, or the group was cleaned up).
                forget()
                null
            } else {
                parse(o).also {
                    pretend = null
                    keep(it, o)
                }
            }
        }
    }

    private fun keep(group: GroupHike, json: JSONObject = toJson(group)) {
        _group.value = group
        store.save(GROUP_ID, Credentials(mapOf("json" to json.toString())))
    }

    private fun forget() {
        pretend = null
        _group.value = null
        store.delete(GROUP_ID)
    }

    // A pretend group lives only as long as the app: one left over from before a restart is dropped.
    private fun load(): GroupHike? = store.load(GROUP_ID)?.values?.get("json")
        ?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }
        ?.takeIf { it.id != PRETEND_GROUP_ID }

    internal companion object {
        const val GROUP_ID = "ridgeline-group-hike"
        const val PRETEND_GROUP_ID = "pretend"

        private fun time(o: JSONObject, key: String): Instant? =
            if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }?.let { OffsetDateTime.parse(it).toInstant() }

        private fun text(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }

        /** The group as group_state returns it (or as [toJson] stored it). */
        fun parse(o: JSONObject): GroupHike {
            val route = o.getJSONArray("route").let { a ->
                (0 until a.length()).map { i -> a.getJSONArray(i).let { GeoPoint(it.getDouble(1), it.getDouble(0)) } }
            }
            val members = o.optJSONArray("members") ?: JSONArray()
            return GroupHike(
                id = o.getString("id"),
                inviteCode = o.getString("invite_code"),
                title = o.getString("title"),
                route = route,
                trailId = text(o, "trail_id"),
                leaderId = o.getString("leader"),
                meId = o.getString("me"),
                startsAt = time(o, "starts_at")!!,
                endsAt = time(o, "ends_at")!!,
                endedAt = time(o, "ended_at"),
                regroup = o.optJSONObject("regroup")?.let { r ->
                    RegroupPoint(GeoPoint(r.getDouble("lat"), r.getDouble("lon")), text(r, "name"), time(r, "at") ?: Instant.EPOCH)
                },
                members = (0 until members.length()).map { i ->
                    val m = members.getJSONObject(i)
                    GroupMember(
                        id = m.getString("id"),
                        name = m.getString("name"),
                        joinedAt = time(m, "joined_at") ?: Instant.EPOCH,
                        position = m.optJSONObject("position")?.let { p ->
                            GroupPosition(
                                GeoPoint(p.getDouble("lat"), p.getDouble("lon")),
                                if (p.isNull("accuracy_m")) null else p.getDouble("accuracy_m").toFloat(),
                                time(p, "recorded_at")!!,
                            )
                        },
                    )
                },
                serverNow = time(o, "now") ?: Instant.EPOCH,
            )
        }

        fun toJson(g: GroupHike): JSONObject = JSONObject()
            .put("id", g.id)
            .put("invite_code", g.inviteCode)
            .put("title", g.title)
            .put("route", TripPlanRepository.routeJson(g.route))
            .put("trail_id", g.trailId ?: JSONObject.NULL)
            .put("leader", g.leaderId)
            .put("me", g.meId)
            .put("starts_at", iso(g.startsAt))
            .put("ends_at", iso(g.endsAt))
            .put("ended_at", g.endedAt?.let(::iso) ?: JSONObject.NULL)
            .put(
                "regroup",
                g.regroup?.let {
                    JSONObject().put("lat", it.point.latitude).put("lon", it.point.longitude)
                        .put("name", it.name ?: JSONObject.NULL).put("at", iso(it.at))
                } ?: JSONObject.NULL,
            )
            .put(
                "members",
                JSONArray().apply {
                    g.members.forEach { m ->
                        put(
                            JSONObject().put("id", m.id).put("name", m.name).put("joined_at", iso(m.joinedAt)).put(
                                "position",
                                m.position?.let { p ->
                                    JSONObject().put("lat", p.point.latitude).put("lon", p.point.longitude)
                                        .put("accuracy_m", p.accuracyMeters?.toDouble() ?: JSONObject.NULL).put("recorded_at", iso(p.recordedAt))
                                } ?: JSONObject.NULL,
                            ),
                        )
                    }
                },
            )
            .put("now", iso(g.serverNow))

        private fun iso(t: Instant) = t.atOffset(java.time.ZoneOffset.UTC).toString()
    }
}

/**
 * A made-up group for trying group hiking alone (debug builds only, never sent anywhere). Two hikers
 * move along the line: Robin ahead at a brisk pace, and Kai behind, slow, whose phone only gets signal
 * every few minutes, so Kai's position shows its age and before long Kai falls behind.
 */
internal class PretendGroup(private val title: String, private val route: List<GeoPoint>, private val myName: String, private val started: Instant) {
    @Volatile var mine: GroupPosition? = null
    @Volatile var endedAt: Instant? = null
    @Volatile var regroup: RegroupPoint? = null
    val removed = mutableSetOf<String>()
    private val line = LineTracker(route)
    private val myStart: Double by lazy { mine?.let { LineTracker(route).update(it.point).alongMeters } ?: 0.0 }

    fun state(now: Instant): GroupHike {
        val minutes = Duration.between(started, now).seconds / 60.0
        fun at(meters: Double, recorded: Instant) = GroupPosition(line.pointAt(meters), 8f, recorded)
        // Kai's phone reaches the server every 7 minutes, with the fix it had then.
        val kaiFix = started.plusSeconds((Duration.between(started, now).seconds / 420) * 420)
        val kaiMinutes = Duration.between(started, kaiFix).seconds / 60.0
        val people = listOf(
            GroupMember("pretend-me", myName, started, if (endedAt != null) null else mine),
            GroupMember("pretend-robin", "Robin (pretend)", started, if (endedAt != null) null else at(myStart + 150 + 80.0 * minutes, now.minusSeconds(40))),
            GroupMember("pretend-kai", "Kai (pretend)", started, if (endedAt != null) null else at((myStart - 100 + 15.0 * kaiMinutes).coerceAtLeast(0.0), kaiFix)),
        ).filter { it.id !in removed }
        return GroupHike(
            id = GroupHikeRepository.PRETEND_GROUP_ID,
            inviteCode = "PRETEND2",
            title = title,
            route = route,
            trailId = null,
            leaderId = "pretend-me",
            meId = "pretend-me",
            startsAt = started,
            endsAt = started.plus(Duration.ofHours(8)),
            endedAt = endedAt,
            regroup = regroup,
            members = people,
            serverNow = now,
        )
    }
}
