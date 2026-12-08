/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.trails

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
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jamesellette.trailmaster.core.data.BuildConfig
import com.jamesellette.trailmaster.core.data.offline.TileNetwork
import com.jamesellette.trailmaster.core.database.dao.LongDistanceDao
import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.model.LongDistanceFile
import com.jamesellette.trailmaster.core.model.TrailManifest
import com.jamesellette.trailmaster.core.model.isLongDistance
import com.jamesellette.trailmaster.core.model.TrailRegion
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import com.jamesellette.trailmaster.core.model.TrailRegionState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.Request

/** The trail files on our host (one per state), downloaded into the trail database for search and offline use. */
interface TrailRegionRepository {
    /** Every state on the host or on the phone, with what's installed and any download in progress. */
    fun observeRegions(): Flow<List<TrailRegion>>

    /** Re-reads the host's list of files (falling back to the copy saved on the phone). */
    suspend fun refresh()

    /** Downloads (or updates) a state's trails in the background. */
    fun download(code: String, wifiOnly: Boolean = false)

    /** Removes a state's trails, except those another state or a download still uses. */
    suspend fun remove(code: String)
}

/** The trail manifest and files on our host (`<MAP_BASE_URL>/trails/manifest.json`). */
@Singleton
class TrailFiles @Inject constructor(
    @ApplicationContext context: Context,
    private val network: TileNetwork,
) {
    private val baseUrl = BuildConfig.MAP_BASE_URL
    private val saved = File(context.filesDir, "trails-manifest.json")
    private val current = MutableStateFlow<TrailManifest?>(null)

    /** The latest manifest read (null until [refresh] has run, or if there's none). */
    val manifest: StateFlow<TrailManifest?> = current.asStateFlow()

    /**
     * The manifest without going to the network (Session 23C1): the one already read, or the copy saved
     * last time. Null only before the first successful [refresh] on this phone.
     */
    suspend fun local(): TrailManifest? = current.value ?: withContext(Dispatchers.IO) {
        runCatching { TrailFileReader.manifest(saved.readText()) }.getOrNull()?.also { read ->
            current.compareAndSet(null, read)
        }
    }

    /** Fetches the manifest; with no connection, uses the copy saved last time. */
    suspend fun refresh(): TrailManifest? = withContext(Dispatchers.IO) {
        val fetched = if (baseUrl.isBlank()) null else runCatching {
            network.downloadClient.newCall(Request.Builder().url("$baseUrl/trails/manifest.json").build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                val text = response.body?.string().orEmpty()
                TrailFileReader.manifest(text).also { runCatching { saved.writeText(text) } }
            }
        }.getOrNull()
        val manifest = fetched ?: current.value ?: runCatching { TrailFileReader.manifest(saved.readText()) }.getOrNull()
        current.value = manifest
        manifest
    }

    /** Downloads [file] to [dest] (replacing it). Throws [IOException] on a network failure. */
    suspend fun download(file: TrailRegionFile, dest: File) = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) throw IOException("No trail host configured")
        dest.parentFile?.mkdirs()
        network.downloadClient.newCall(Request.Builder().url("$baseUrl/${file.path}").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            dest.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
    }
}

@Singleton
class TrailRegionScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    fun start(code: String, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<TrailRegionWorker>()
            .setInputData(workDataOf(TrailRegionWorker.KEY_CODE to code))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(codeTag(code))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(code), ExistingWorkPolicy.REPLACE, request)
    }

    fun stop(code: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(code))
    }

    fun observe(): Flow<List<WorkInfo>> = WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG)

    companion object {
        const val TAG = "trail-region"
        private const val CODE_TAG = "trail-region-code:"
        fun workName(code: String) = "trail-region-$code"
        fun codeTag(code: String) = "$CODE_TAG$code"
        fun codeOf(info: WorkInfo): String? = info.tags.firstOrNull { it.startsWith(CODE_TAG) }?.removePrefix(CODE_TAG)
    }
}

/**
 * Downloads one state's trail file, checks it (size, SHA-256, every trail, the count) and installs it in
 * one database transaction. Until then the previous version stays in place, so an interrupted or bad
 * update leaves the trails the phone already had.
 */
@HiltWorker
class TrailRegionWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val files: TrailFiles,
    private val dao: TrailRegionDao,
    private val longDistance: LongDistanceDao,
    private val clock: Clock,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val code = inputData.getString(KEY_CODE) ?: return Result.failure()
        val temp = File(applicationContext.cacheDir, "trails/$code.ndjson.gz.part")
        return try {
            val manifest = files.refresh() ?: throw IOException("Trail list unavailable")
            val file = manifest.regions.firstOrNull { it.code == code }
                ?: return failure("No trail file for $code")
            runCatching { setForeground(foregroundInfo(file.name)) }
            files.download(file, temp)
            TrailFileReader.verify(temp, file)
            if (file.isLongDistance) {
                val routes = withContext(Dispatchers.IO) { temp.inputStream().buffered().use { LongDistanceFileReader.read(it, file) } }
                longDistance.install(
                    TrailRegionEntity(file.code, file.name, file.version, routes.routes.size, file.bytes, clock.instant()),
                    routes.routes,
                    routes.sections,
                )
                return Result.success()
            }
            val contents = withContext(Dispatchers.IO) {
                temp.inputStream().buffered().use { TrailFileReader.read(it, file, clock.instant()) }
            }
            dao.install(
                TrailRegionEntity(file.code, file.name, file.version, contents.trails.size, file.bytes, clock.instant()),
                contents.trails,
                contents.species,
                contents.trailSpecies,
                contents.pois,
                contents.aliases,
            )
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else failure(e.message ?: "Network error")
        } catch (e: TrailFileException) {
            failure(e.message ?: "Bad trail file")
        } finally {
            temp.delete()
        }
    }

    private fun failure(message: String) = Result.failure(workDataOf(KEY_ERROR to message))

    private fun foregroundInfo(name: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Offline map downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading trails")
            .setContentText(name)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val id = NOTIFICATION_ID
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        const val KEY_CODE = "code"
        const val KEY_ERROR = "error"
        private const val CHANNEL = "offline-downloads"
        private const val NOTIFICATION_ID = 4100
        private const val MAX_ATTEMPTS = 5
    }
}

/**
 * Keeps downloaded states' trails current (Session 22B): once a day, on Wi-Fi with the battery not low,
 * reads the host's list and queues a download for every state on the phone that has a newer file. The
 * download itself is the usual [TrailRegionWorker], which keeps the old trails until the new ones check out.
 */
@HiltWorker
class TrailUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val files: TrailFiles,
    private val dao: TrailRegionDao,
    private val scheduler: TrailRegionScheduler,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val manifest = try {
            files.refresh() ?: return Result.retry()
        } catch (e: IOException) {
            return Result.retry()
        }
        val installed = dao.observeAll().first()
        outdated(manifest, installed).forEach { scheduler.start(it, wifiOnly = true) }
        return Result.success()
    }

    companion object {
        private const val WORK = "trail-updates"

        /** The states on the phone with a newer file on the host. */
        internal fun outdated(manifest: TrailManifest, installed: List<TrailRegionEntity>): List<String> {
            val latest = manifest.regions.associate { it.code to it.version }
            return installed.filter { local -> latest[local.code]?.let { it != local.version } == true }.map { it.code }
        }

        /** Daily, on an unmetered connection; kept if already scheduled. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TrailUpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

internal class DefaultTrailRegionRepository @Inject constructor(
    private val files: TrailFiles,
    private val dao: TrailRegionDao,
    private val longDistance: LongDistanceDao,
    private val scheduler: TrailRegionScheduler,
    private val auto: TrailAutoDownload,
) : TrailRegionRepository {

    override fun observeRegions(): Flow<List<TrailRegion>> =
        combine(files.manifest, dao.observeAll(), scheduler.observe()) { manifest, installed, work ->
            merge(manifest, installed, work.mapNotNull { info -> TrailRegionScheduler.codeOf(info)?.let { it to info } }.toMap())
        }

    override suspend fun refresh() {
        files.refresh()
    }

    override fun download(code: String, wifiOnly: Boolean) {
        auto.accepted(code)
        scheduler.start(code, wifiOnly)
    }

    override suspend fun remove(code: String) {
        scheduler.stop(code)
        auto.declined(code)
        if (code == LongDistanceFile.CODE) longDistance.remove(code) else dao.remove(code)
    }

    companion object {
        internal fun merge(manifest: TrailManifest?, installed: List<TrailRegionEntity>, work: Map<String, WorkInfo>): List<TrailRegion> {
            val onPhone = installed.associateBy { it.code }
            val onHost = manifest?.regions.orEmpty().associateBy { it.code }
            return (onHost.keys + onPhone.keys).map { code ->
                val file = onHost[code]
                val local = onPhone[code]
                val info = work[code]
                val state = when (info?.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> TrailRegionState.QUEUED
                    WorkInfo.State.RUNNING -> TrailRegionState.DOWNLOADING
                    WorkInfo.State.FAILED -> TrailRegionState.FAILED
                    else -> if (local != null) TrailRegionState.INSTALLED else TrailRegionState.AVAILABLE
                }
                TrailRegion(
                    code = code,
                    name = file?.name ?: local!!.name,
                    sizeBytes = file?.bytes ?: local!!.bytes,
                    trailCount = file?.trailCount ?: local!!.trailCount,
                    installedVersion = local?.version,
                    latestVersion = file?.version,
                    state = state,
                    error = info?.takeIf { it.state == WorkInfo.State.FAILED }?.outputData?.getString(TrailRegionWorker.KEY_ERROR),
                )
            }.sortedWith(compareBy({ !it.isLongDistance }, { it.name })) // the long-distance routes first
        }
    }
}
