/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.database.OfflineTileDao
import com.jamesellette.trailmaster.core.database.RegionTileEntity
import com.jamesellette.trailmaster.core.database.TileEntity
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.dao.OfflineRegionDao
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.OfflinePlanner
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Starts, stops and restarts region downloads in WorkManager. */
@Singleton
class OfflineDownloadScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    fun start(regionId: Long, wifiOnly: Boolean, refresh: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<OfflineDownloadWorker>()
            .setInputData(workDataOf(OfflineDownloadWorker.KEY_REGION to regionId, OfflineDownloadWorker.KEY_REFRESH to refresh))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(regionId), ExistingWorkPolicy.REPLACE, request)
    }

    fun stop(regionId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(regionId))
    }

    companion object {
        const val TAG = "offline-download"
        fun workName(regionId: Long) = "offline-region-$regionId"
    }
}

/**
 * Downloads one region's tiles into the offline store. Safe to stop at any point: progress is
 * kept per tile, so a resumed or retried download carries on where it stopped. Tiles another
 * region already holds aren't fetched again (unless the region is being updated).
 */
@HiltWorker
class OfflineDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val regions: OfflineRegionDao,
    private val tiles: OfflineTileDao,
    private val network: TileNetwork,
    private val clock: Clock,
    private val weather: WeatherRepository,
    private val hazards: com.jamesellette.trailmaster.core.data.hazards.HazardsRepository,
    private val tides: com.jamesellette.trailmaster.core.data.hazards.TideRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val regionId = inputData.getLong(KEY_REGION, -1)
        val refresh = inputData.getBoolean(KEY_REFRESH, false)
        val region = regions.get(regionId)?.asModel() ?: return Result.failure()
        if (region.status == DownloadStatus.PAUSED) return Result.success()

        runCatching { setForeground(foregroundInfo(region.name, region.progress)) }
        regions.setStatus(regionId, DownloadStatus.DOWNLOADING, null, clock.instant())

        // First run: record every tile the region needs, so progress survives restarts.
        if (tiles.regionTileCount(regionId) == 0L) {
            OfflinePlanner.urls(region.spec).chunked(INSERT_CHUNK).forEach { chunk ->
                tiles.insertRegionTiles(chunk.map { RegionTileEntity(regionId, it) })
            }
        }
        val total = tiles.regionTileCount(regionId)

        var failedPasses = 0
        var lastFailure: String? = null
        while (!isStopped) {
            val batch = tiles.pending(regionId, BATCH)
            if (batch.isEmpty()) break
            val outcomes = fetchAll(batch, refresh)
            val done = outcomes.filter { it.value == null }.keys.toList()
            if (done.isNotEmpty()) tiles.markDone(regionId, done)
            val failures = outcomes.values.filterNotNull()
            val doneCount = tiles.doneCount(regionId)
            regions.setCounts(regionId, doneCount, tiles.regionBytes(regionId))
            runCatching { setForeground(foregroundInfo(region.name, if (total > 0) doneCount.toFloat() / total else 0f)) }

            if (failures.isNotEmpty()) {
                lastFailure = failures.first()
                // A whole batch failing means the network is gone or the server is refusing us.
                if (done.isEmpty() && ++failedPasses >= MAX_FAILED_PASSES) break
            } else {
                failedPasses = 0
            }
        }
        if (isStopped) return Result.success() // paused or deleted; the repository has set the status

        val remaining = tiles.pending(regionId, 1).size
        regions.setCounts(regionId, tiles.doneCount(regionId), tiles.regionBytes(regionId))
        return when {
            remaining == 0 -> {
                if (region.layerIds.any(MapLayers::usesOutdoorsTiles)) {
                    regions.setMapVersion(regionId, withContext(Dispatchers.IO) { network.outdoorsMapVersion() })
                }
                regions.setStatus(regionId, DownloadStatus.COMPLETE, null, clock.instant())
                // The forecast and alerts for the area too (Session 21A), saved with their time.
                runCatching { weather.refresh(region.corridor?.takeIf { it.size >= 2 } ?: listOf(region.bounds.center)) }
                // Session 21B: fire, snow and water too, so the page shows them offline with their age.
                runCatching { hazards.refresh(region.corridor?.takeIf { it.size >= 2 } ?: listOf(region.bounds.center), maxAge = java.time.Duration.ZERO) }
                // Session D01: the tide stations' constants (one small file for the whole US), so tides work offline.
                runCatching { tides.refresh() }
                Result.success()
            }
            runAttemptCount < MAX_ATTEMPTS -> {
                // WorkManager tries again later (and waits for a network).
                regions.setStatus(regionId, DownloadStatus.QUEUED, lastFailure, clock.instant())
                Result.retry()
            }
            else -> {
                regions.setStatus(regionId, DownloadStatus.FAILED, lastFailure ?: "Some tiles couldn't be downloaded", clock.instant())
                Result.failure()
            }
        }
    }

    /** Fetches each URL; the map holds null for success or the reason it failed. */
    private suspend fun fetchAll(urls: List<String>, refresh: Boolean): Map<String, String?> = coroutineScope {
        val permits = Semaphore(TileNetwork.DOWNLOAD_PARALLELISM)
        urls.map { url ->
            async(Dispatchers.IO) { permits.withPermit { url to fetch(url, refresh) } }
        }.awaitAll().toMap()
    }

    private suspend fun fetch(url: String, refresh: Boolean): String? {
        if (!refresh && tiles.hasTile(url)) return null
        return try {
            val response = withContext(Dispatchers.IO) {
                network.downloadClient.newCall(Request.Builder().url(url).build()).execute()
            }
            response.use {
                when {
                    it.isSuccessful -> {
                        val bytes = it.body?.bytes() ?: ByteArray(0)
                        tiles.upsert(TileEntity(url, bytes, 200, it.header("Content-Type"), clock.millis()))
                        null
                    }
                    // No tile there (e.g. no public land in this square): remember that, so offline maps know too.
                    it.code == 404 || it.code == 204 -> {
                        tiles.upsert(TileEntity(url, ByteArray(0), 404, null, clock.millis()))
                        null
                    }
                    else -> "Server answered ${it.code}"
                }
            }
        } catch (e: IOException) {
            e.message ?: "Network error"
        }
    }

    private fun foregroundInfo(name: String, progress: Float): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Offline map downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $name")
            .setContentText("$percent% for offline use")
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val id = NOTIFICATION_BASE + (inputData.getLong(KEY_REGION, 0) % 10_000).toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        const val KEY_REGION = "region"
        const val KEY_REFRESH = "refresh"
        private const val CHANNEL = "offline-downloads"
        private const val NOTIFICATION_BASE = 4200
        private const val BATCH = 48
        private const val INSERT_CHUNK = 1000
        private const val MAX_FAILED_PASSES = 3
        private const val MAX_ATTEMPTS = 5
    }
}
