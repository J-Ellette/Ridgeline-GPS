package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianPlace
import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.Credentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Server state has no personal label. Keep the label in the standalone app. */
data class RemoteGuardianPlace(
    val id: UUID,
    val point: GeoPoint,
    val radiiMiles: Map<GuardianKind, Int>,
    val consentAt: Instant,
    val active: Boolean,
)

/** Available offline, including when a place was created on a different phone and has no local name. */
class GuardianPlaceLocalState internal constructor(
    val labels: Map<UUID, String>,
    val pendingRemoval: Set<UUID>,
) {
    // Avoid putting private labels or identifiers into diagnostic messages.
    override fun toString() = "GuardianPlaceLocalState(labels=${labels.size}, pending=${pendingRemoval.size})"
}

/** One instance per signed-in Guardian owner. Never invoked by the free device watch. */
class GuardianPlaceRepository(
    private val ownerId: String,
    private val account: AccountRepository,
    private val store: CredentialStore,
    private val client: SupabaseClient = SupabaseClient(account.config, OkHttpClient()),
) {
    // A recreated screen may briefly have a second repository. Serialize mutations including
    // acknowledgement so an older retry cannot erase a newer save of the same UUID.
    private companion object {
        val operations = Mutex()
    }

    private val storageKey = "guardian-places-" + UUID.nameUUIDFromBytes(
        (account.config.url + "\u0000" + ownerId).toByteArray(Charsets.UTF_8)
    )

    private fun requireOwner() {
        check(account.account.value?.userId == ownerId)
    }

    private suspend fun readLocal(): GuardianPlaceLocalState = withContext(Dispatchers.IO) {
        requireOwner()
        val entries = store.loadStrict(storageKey)?.values.orEmpty()
        val labels = mutableMapOf<UUID, String>()
        val pending = mutableSetOf<UUID>()
        for ((key, value) in entries) {
            val id = UUID.fromString(key.substringAfter(':'))
            when (key.substringBefore(':')) {
                "label" -> labels[id] = value
                "remove" -> pending.add(id)
                else -> error("Unrecognized saved-place state")
            }
        }
        requireOwner()
        GuardianPlaceLocalState(labels, pending)
    }

    private suspend fun persist(labels: Map<UUID, String>, pending: Set<UUID>) = withContext(Dispatchers.IO) {
        requireOwner()
        val entries = buildMap {
            labels.forEach { (id, label) -> put("label:$id", label) }
            pending.forEach { put("remove:$it", "1") }
        }
        store.save(storageKey, Credentials(entries))
    }

    suspend fun localState(): GuardianPlaceLocalState = operations.withLock { readLocal() }

    private suspend fun rpc(action: String, args: JSONObject): Any? {
        val response = account.authorized { token ->
            // Also checked on token refresh, so a retry cannot follow an account switch.
            check(account.account.value?.userId == ownerId)
            client.rpc(token, "guardian_place_$action", args)
        }
        check(account.account.value?.userId == ownerId)
        return response
    }

    suspend fun save(place: GuardianPlace) = operations.withLock {
        require(place.remoteConsent && place.radiiMiles.isNotEmpty())
        val id = UUID.fromString(place.id)
        val local = readLocal()
        check(id !in local.pendingRemoval) { "Deletion awaiting confirmation" }
        val miles = JSONObject()
        for ((kind, radius) in place.radiiMiles) miles.put(kind.name, radius)
        rpc("save", JSONObject().put("place", id.toString())
            .put("lat", place.point.latitude).put("lon", place.point.longitude)
            .put("miles", miles).put("consent", true))
        persist(local.labels + (id to place.label), local.pendingRemoval)
    }

    // Write before the first network call. Failure or cancellation leaves the request pending.
    // A repeated owner-scoped DELETE is safe even if the first acknowledgement was lost.
    suspend fun remove(id: UUID) = operations.withLock {
        val local = readLocal()
        val pending = local.pendingRemoval + id
        persist(local.labels, pending)
        rpc("remove", JSONObject().put("place", id.toString()))
        persist(local.labels - id, pending - id)
    }

    private suspend fun drain() {
        var local = readLocal()
        for (id in local.pendingRemoval) {
            rpc("remove", JSONObject().put("place", id.toString()))
            local = GuardianPlaceLocalState(local.labels - id, local.pendingRemoval - id)
            persist(local.labels, local.pendingRemoval)
        }
    }

    /** Invoke on reconnect or manual retry. No entitlement needed to remove an expired watch. */
    suspend fun retryPending() = operations.withLock { drain() }

    suspend fun list(): List<RemoteGuardianPlace> = operations.withLock {
        drain()
        val rows = rpc("list", JSONObject()) as JSONArray
        List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val miles = row.getJSONObject("miles")
            RemoteGuardianPlace(
                UUID.fromString(row.getString("place")),
                GeoPoint(row.getDouble("lat"), row.getDouble("lon")),
                miles.keys().asSequence().associate { GuardianKind.valueOf(it) to miles.getInt(it) },
                Instant.parse(row.getString("consent_at")),
                row.getBoolean("active"),
            )
        }
    }
}
