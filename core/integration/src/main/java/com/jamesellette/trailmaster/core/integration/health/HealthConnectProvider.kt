/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.health

import android.content.Context
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.jamesellette.trailmaster.core.integration.Capability
import com.jamesellette.trailmaster.core.integration.Credentials
import com.jamesellette.trailmaster.core.integration.ExternalActivity
import com.jamesellette.trailmaster.core.integration.IntegrationProvider
import com.jamesellette.trailmaster.core.integration.R
import com.jamesellette.trailmaster.core.integration.SyncResult
import com.jamesellette.trailmaster.core.integration.TermsCheck
import com.jamesellette.trailmaster.core.interop.Track
import com.jamesellette.trailmaster.core.interop.TrackPoint
import com.jamesellette.trailmaster.core.model.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

/**
 * Health Connect in Connected apps (Session 19A). Switching it on (after the permissions are granted
 * on the Connected apps screen) sends new hikes to Health Connect; syncing brings in workouts other
 * apps wrote there, with their routes, as recordings. Our own hikes are never read back.
 */
class HealthConnectProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val health: HealthConnect,
    private val clock: Clock,
) : IntegrationProvider {
    override val id = HealthConnect.PROVIDER_ID
    override val name = R.string.health_connect_name
    override val description = R.string.health_connect_description
    override val consentText = R.string.health_connect_consent
    override val consentVersion = 1
    override val capabilities = setOf(Capability.IMPORT_ACTIVITIES, Capability.EXPORT_ACTIVITIES)

    /** Read Dec 4, 2026; the Play Console health apps declaration must still be filled in before release. */
    override val termsCheck = TermsCheck(
        termsUrl = "https://support.google.com/googleplay/android-developer/answer/12991134",
        checkedOn = LocalDate.of(2026, 12, 4),
        summary = "Fitness tracking is an approved use. No advertising, selling or transfer to third parties; " +
            "prominent disclosure before asking; privacy policy covers the data types, retention and deletion; " +
            "request only the types used; background reads need a separate disclosure (not requested).",
    )
    override val needsNetwork = false

    override suspend fun connect(): Credentials {
        if (health.availability() != HealthConnectAvailability.AVAILABLE) throw IOException("Health Connect isn't available")
        if (!health.granted().containsAll(HealthConnect.REQUIRED)) throw IOException("Health Connect permission not granted")
        return Credentials(emptyMap())
    }

    /** Hands back every permission, so nothing more is read or written. */
    override suspend fun disconnect(credentials: Credentials) {
        runCatching { health.client.permissionController.revokeAllPermissions() }
    }

    override suspend fun sync(credentials: Credentials, since: Instant?): SyncResult {
        val now = clock.instant()
        // Health Connect gives 30 days before the permission was granted; look back that far the first time.
        val from = since?.minus(Duration.ofDays(1)) ?: now.minus(Duration.ofDays(30))
        val sessions = try {
            readSessions(TimeRangeFilter.between(from, now))
        } catch (e: SecurityException) {
            // Health Connect reads only while the app is in use: try again then.
            throw IOException("Health Connect needs the app open", e)
        }
        val own = context.packageName
        val activities = sessions
            .filter { it.metadata.dataOrigin.packageName != own && it.exerciseType in IMPORTED_TYPES }
            .mapNotNull { session ->
                val route = (session.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route ?: return@mapNotNull null
                if (route.size < 2) return@mapNotNull null
                val heart = runCatching { heartRate(session.startTime, session.endTime) }.getOrDefault(emptyList())
                val points = route.sortedBy { it.time }.map { loc ->
                    TrackPoint(
                        GeoPoint(loc.latitude, loc.longitude, loc.altitude?.inMeters),
                        loc.time,
                        heartRate = nearest(heart, loc.time),
                    )
                }
                ExternalActivity(session.metadata.id, session.title ?: typeName(session.exerciseType), Track(session.title, listOf(points)))
            }
        return SyncResult(activities)
    }

    private suspend fun readSessions(range: TimeRangeFilter): List<ExerciseSessionRecord> {
        val out = mutableListOf<ExerciseSessionRecord>()
        var token: String? = null
        do {
            val page = health.client.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, range, pageSize = 200, pageToken = token))
            out += page.records
            token = page.pageToken
        } while (token != null)
        return out
    }

    private suspend fun heartRate(start: Instant, end: Instant): List<Pair<Instant, Int>> =
        health.client.readRecords(ReadRecordsRequest(HeartRateRecord::class, TimeRangeFilter.between(start, end)))
            .records.flatMap { r -> r.samples.map { it.time to it.beatsPerMinute.toInt() } }.sortedBy { it.first }

    private fun nearest(samples: List<Pair<Instant, Int>>, at: Instant): Int? =
        samples.minByOrNull { kotlin.math.abs(Duration.between(it.first, at).toMillis()) }
            ?.takeIf { kotlin.math.abs(Duration.between(it.first, at).toMillis()) <= 60_000 }?.second

    private fun typeName(type: Int): String = context.getString(
        when (type) {
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> R.string.health_connect_type_hike
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> R.string.health_connect_type_run
            else -> R.string.health_connect_type_walk
        },
    )

    companion object {
        /** Workouts on foot that make sense as hikes. */
        val IMPORTED_TYPES = setOf(
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        )
    }
}
