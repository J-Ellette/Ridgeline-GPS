package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.GuardianKind
import com.jamesellette.trailmaster.core.model.GuardianPlace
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

/** One instance per signed-in Guardian owner. Never invoked by the free device watch. */
class GuardianPlaceRepository(
    private val ownerId: String,
    private val account: AccountRepository,
    private val client: SupabaseClient = SupabaseClient(account.config, OkHttpClient()),
) {
    private suspend fun rpc(action: String, args: JSONObject): Any? {
        val response = account.authorized { token ->
            // Also checked on token refresh, so a retry cannot follow an account switch.
            check(account.account.value?.userId == ownerId)
            client.rpc(token, "guardian_place_$action", args)
        }
        check(account.account.value?.userId == ownerId)
        return response
    }

    suspend fun save(place: GuardianPlace) {
        require(place.remoteConsent && place.radiiMiles.isNotEmpty())
        val miles = JSONObject()
        for ((kind, radius) in place.radiiMiles) miles.put(kind.name, radius)
        rpc("save", JSONObject().put("place", UUID.fromString(place.id).toString())
            .put("lat", place.point.latitude).put("lon", place.point.longitude)
            .put("miles", miles).put("consent", true))
    }

    // Do not treat an offline request as a confirmed deletion.
    suspend fun remove(id: UUID) {
        rpc("remove", JSONObject().put("place", id.toString()))
    }

    suspend fun list(): List<RemoteGuardianPlace> {
        val rows = rpc("list", JSONObject()) as JSONArray
        return List(rows.length()) { index ->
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
