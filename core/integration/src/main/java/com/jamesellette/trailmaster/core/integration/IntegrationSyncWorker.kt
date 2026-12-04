/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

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
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Runs one provider's queued syncs. WorkManager starts it only with a connection, and retries it. */
@HiltWorker
class IntegrationSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val manager: IntegrationManager,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val providerId = inputData.getString(KEY_PROVIDER) ?: return Result.failure()
        return when (manager.runQueued(providerId)) {
            SyncOutcome.DONE -> Result.success()
            SyncOutcome.RETRY -> Result.retry()
            SyncOutcome.STOPPED -> Result.failure()
        }
    }

    companion object {
        const val KEY_PROVIDER = "provider"
        fun workName(providerId: String) = "integration-sync-$providerId"
    }
}

/** The sync queue on WorkManager: one unique job per provider, waiting for a network, backing off on failure. */
@Singleton
class WorkManagerSyncScheduler @Inject constructor(@ApplicationContext private val context: Context) : SyncScheduler {
    override fun schedule(providerId: String, needsNetwork: Boolean) {
        val request = OneTimeWorkRequestBuilder<IntegrationSyncWorker>()
            .setInputData(workDataOf(IntegrationSyncWorker.KEY_PROVIDER to providerId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (needsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        // A run already waiting picks up every queued sync, so a second one isn't needed.
        WorkManager.getInstance(context).enqueueUniqueWork(IntegrationSyncWorker.workName(providerId), ExistingWorkPolicy.KEEP, request)
    }

    override fun cancel(providerId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(IntegrationSyncWorker.workName(providerId))
    }

    companion object {
        const val TAG = "integration-sync"
    }
}
