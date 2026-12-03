/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.routing

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Downloads routing tiles in the background (with an offline map download, Session 15). */
@HiltWorker
class RoutingDataWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val data: RoutingData,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val tiles = inputData.getStringArray(KEY_TILES)?.toSet().orEmpty()
        return try {
            data.download(tiles)
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_TILES = "tiles"
        private const val MAX_ATTEMPTS = 5
    }
}

@Singleton
class RoutingDownloadScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    /** Queues [tiles] (one job per tile, so areas that share a tile share the download). */
    fun start(tiles: Set<String>, wifiOnly: Boolean) {
        for (tile in tiles) {
            val request = OneTimeWorkRequestBuilder<RoutingDataWorker>()
                .setInputData(workDataOf(RoutingDataWorker.KEY_TILES to arrayOf(tile)))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("routing-$tile", ExistingWorkPolicy.KEEP, request)
        }
    }

    companion object {
        const val TAG = "routing-data"
    }
}
