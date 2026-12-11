/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.clearUpdateCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.BatchingMode
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.endExercise
import androidx.health.services.client.getCapabilities
import androidx.health.services.client.getCurrentExerciseInfo
import androidx.health.services.client.startExercise
import androidx.health.services.client.unregisterMeasureCallback
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * The watch's heart rate (Session 24), from Wear OS Health Services. Measured as a hiking exercise, which
 * keeps the sensor going with the screen off for little battery. If another app (Samsung Health, say) has an
 * exercise running, starting ours would end theirs, so then it's a plain measurement instead.
 */
class HeartRateSensor(private val context: Context) {
    /** Beats a minute as they're read, for as long as it's collected. Ends if another app takes the sensor over. */
    fun readings(): Flow<Int> = callbackFlow {
        val type = exerciseType()
        if (type != null && !otherAppExercising()) exercise(type) else measure()
    }

    private suspend fun exerciseType(): ExerciseType? = runCatching {
        val capabilities = HealthServices.getClient(context).exerciseClient.getCapabilities()
        listOf(ExerciseType.HIKING, ExerciseType.WALKING, ExerciseType.WORKOUT).firstOrNull {
            it in capabilities.supportedExerciseTypes && DataType.HEART_RATE_BPM in capabilities.getExerciseTypeCapabilities(it).supportedDataTypes
        }
    }.getOrNull()

    // The documented constant; lint trips over the companion object it's declared in.
    @SuppressLint("RestrictedApi")
    private suspend fun otherAppExercising(): Boolean = runCatching {
        HealthServices.getClient(context).exerciseClient.getCurrentExerciseInfo().exerciseTrackedStatus == ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS
    }.getOrDefault(false)

    private suspend fun ProducerScope<Int>.exercise(type: ExerciseType) {
        val client = HealthServices.getClient(context).exerciseClient
        val callback = object : ExerciseUpdateCallback {
            override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
                update.latestMetrics.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value?.let { offer(it) }
                if (update.exerciseStateInfo.state.isEnded) close()
            }

            override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
            override fun onRegistered() = Unit
            override fun onRegistrationFailed(throwable: Throwable) {
                close(throwable)
            }

            override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) = Unit
        }
        client.setUpdateCallback(callback)
        try {
            val batching = client.getCapabilities().supportedBatchingModeOverrides.filter { it == BatchingMode.HEART_RATE_5_SECONDS }.toSet()
            client.startExercise(
                ExerciseConfig.builder(type)
                    .setDataTypes(setOf(DataType.HEART_RATE_BPM))
                    .setIsAutoPauseAndResumeEnabled(false)
                    .setIsGpsEnabled(false)
                    .setBatchingModeOverrides(batching)
                    .build(),
            )
            awaitClose()
        } finally {
            withContext(NonCancellable) {
                runCatching { client.endExercise() }
                runCatching { client.clearUpdateCallback(callback) }
            }
        }
    }

    private suspend fun ProducerScope<Int>.measure() {
        val client = HealthServices.getClient(context).measureClient
        val callback = object : MeasureCallback {
            override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) = Unit
            override fun onDataReceived(data: DataPointContainer) {
                data.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value?.let { offer(it) }
            }
        }
        client.registerMeasureCallback(DataType.HEART_RATE_BPM, callback)
        try {
            awaitClose()
        } finally {
            withContext(NonCancellable) { runCatching { client.unregisterMeasureCallback(DataType.HEART_RATE_BPM, callback) } }
        }
    }

    /** Zero means the sensor has no reading yet. */
    private fun ProducerScope<Int>.offer(bpm: Double) {
        if (bpm > 0) trySend(bpm.roundToInt())
    }

    companion object {
        /** Wear OS 6 moved heart rate out of "body sensors" to a permission of its own. */
        val PERMISSION: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS

        fun allowed(context: Context) = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED
    }
}
