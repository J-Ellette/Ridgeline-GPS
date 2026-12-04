/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import com.jamesellette.trailmaster.core.database.dao.IntegrationDao
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Whether Health Connect can be used on this phone. */
enum class HealthConnectAvailability {
    AVAILABLE,

    /** Android 13 and older: the Health Connect app must be installed or updated from Play. */
    NEEDS_INSTALL,

    /** Not on this device (no Play, a work profile, ...). */
    UNAVAILABLE,
}

/**
 * Android Health Connect (Session 19A): the shared store that Samsung Health, Fitbit (Google Health),
 * Garmin Connect and others sync with. Hikes go in as hiking sessions; heart rate and steps a watch
 * recorded come back. Everything happens on the phone, and only after the user switches it on in
 * Connected apps and grants each permission.
 */
@Singleton
class HealthConnect @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: IntegrationDao,
) {
    fun availability(): HealthConnectAvailability = when (HealthConnectClient.getSdkStatus(context, PROVIDER_PACKAGE)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.NEEDS_INSTALL
        else -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HealthConnectAvailability.NEEDS_INSTALL else HealthConnectAvailability.UNAVAILABLE
    }

    val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context) }

    /** Switched on in Connected apps (and not switched off since). */
    suspend fun enabled(): Boolean {
        val consent = dao.consent(PROVIDER_ID) ?: return false
        return consent.revokedAt == null && availability() == HealthConnectAvailability.AVAILABLE
    }

    suspend fun granted(): Set<String> = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())

    /** Opens Health Connect's own screen, where the user can see, manage and delete what's stored. */
    fun manageIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) Intent("android.health.connect.action.MANAGE_HEALTH_DATA")
        else Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)

    /** Play's page for the Health Connect app (Android 13 and older). */
    fun installIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PROVIDER_PACKAGE&url=healthconnect%3A%2F%2Fonboarding"))
        .setPackage("com.android.vending")

    companion object {
        const val PROVIDER_ID = "health-connect"
        const val PROVIDER_PACKAGE = "com.google.android.apps.healthdata"

        /** Read all routes other apps wrote (Android 15 and later), so imports needn't ask workout by workout. */
        const val READ_EXERCISE_ROUTES = "android.permission.health.READ_EXERCISE_ROUTES"

        /** Asked for when the user switches Health Connect on: write hikes, read a watch's heart rate and steps, read workouts to import. */
        val PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ElevationGainedRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(StepsRecord::class),
        )

        /** Asked for separately, only when the user also chooses to share routes (a GPS track is location). */
        val ROUTE_PERMISSIONS: Set<String> = buildSet {
            add(HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) add(READ_EXERCISE_ROUTES)
        }

        /** The ones a hike can't go in without. */
        val REQUIRED: Set<String> = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
    }
}
