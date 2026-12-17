/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.data.navigation.RouteFollower
import com.jamesellette.trailmaster.core.data.repository.HazardRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.integration.R
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Hazard
import com.jamesellette.trailmaster.core.model.HazardReports
import com.jamesellette.trailmaster.core.model.HazardType
import com.jamesellette.trailmaster.core.model.SavedList
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A hazard worth a notice: on [trailName] (a Wishlist trail), or ahead on the line being followed. */
data class HazardNotice(val hazard: Hazard, val trailId: String?, val trailName: String, val aheadMeters: Double?)

/**
 * Hazard notices (Session 23F): a notification when a hazard is reported on a trail on the Wishlist, checked
 * now and then with signal ([HazardNoticeWorker]), and, while a line is followed, when one is reported along
 * it ahead (checked every [FOLLOW_EVERY] while following, with signal). One notice per hazard; never for the
 * hiker's own reports. On by default; switched off in Settings → Navigation and alerts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class HazardNotices internal constructor(
    private val context: Context,
    private val reports: HazardReportRepository,
    private val store: HazardRepository,
    private val trails: TrailRepository,
    private val follower: RouteFollower?,
    private val clock: Clock,
    private val post: (HazardNotice) -> Unit,
) {
    @Inject constructor(
        @ApplicationContext context: Context,
        reports: HazardReportRepository,
        store: HazardRepository,
        trails: TrailRepository,
        follower: RouteFollower,
        clock: Clock,
    ) : this(context, reports, store, trails, follower, clock, { notice -> HazardNotices.notify(context, notice) })

    private val prefs = context.getSharedPreferences("hazard_notices", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _on = MutableStateFlow(prefs.getBoolean(KEY_ON, true))

    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun setOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _on.value = on
        HazardNoticeWorker.schedule(context, on)
    }

    /** At app start: the background check, and the watch over a followed line. */
    fun start() {
        HazardNoticeWorker.schedule(context, _on.value)
        val follower = follower ?: return
        scope.launch {
            combine(_on, follower.line) { on, line -> if (on) line else null }.collectLatest { line ->
                if (line == null || line.points.size < 2) return@collectLatest
                while (true) {
                    val along = follower.guidance.value?.takeIf { it.target == line.target }?.alongMeters ?: 0.0
                    runCatching { checkAhead(line.target.name, line.points, along) }
                    delay(FOLLOW_EVERY.toMillis())
                }
            }
        }
    }

    /** New hazards on Wishlist trails; returns how many notices went out. */
    suspend fun checkWishlist(): Int {
        if (!_on.value) return 0
        val wishlist = trails.observeSavedTrails(SavedList.WISHLIST).first().filter { it.geometry.size >= 2 }
        var sent = 0
        for (trail in wishlist.take(MAX_TRAILS)) {
            val area = pad(trail.bounds, PAD_DEGREES) ?: continue
            runCatching { reports.refreshArea(area) }
            val hazards = store.activeHazards(area).first()
            val near = (listOf(trail.geometry) + trail.branches)
                .flatMap { HazardReports.along(it, hazards, clock.instant()) }
                .distinctBy { it.hazard.id }
            for (h in near) if (tell(HazardNotice(h.hazard, trail.id, trail.name, null))) sent++
        }
        return sent
    }

    /** New hazards on the followed line ahead of [alongMeters]. */
    internal suspend fun checkAhead(name: String, line: List<GeoPoint>, alongMeters: Double): Int {
        val area = BoundingBox.of(line)?.let { pad(it, PAD_DEGREES) } ?: return 0
        runCatching { reports.refreshArea(area) }
        val hazards = store.activeHazards(area).first()
        var sent = 0
        for (h in HazardReports.along(line, hazards, clock.instant())) {
            if (h.alongMeters < alongMeters - BEHIND_SLACK_METERS) continue
            if (tell(HazardNotice(h.hazard, null, name, (h.alongMeters - alongMeters).coerceAtLeast(0.0)))) sent++
        }
        return sent
    }

    /** Posts [notice] unless its hazard was already noticed or is this account's own. */
    private fun tell(notice: HazardNotice): Boolean {
        if (notice.hazard.mine) return false
        val told = prefs.getStringSet(KEY_TOLD, emptySet()).orEmpty()
        val key = notice.hazard.id
        if (told.any { it.substringBefore('|') == key }) return false
        val now = clock.millis()
        // Kept for 60 days (reports last 30 at most), so the list stays small.
        val kept = told.filter { (it.substringAfter('|').toLongOrNull() ?: 0L) > now - KEEP_TOLD.toMillis() }.toMutableSet()
        kept += "$key|$now"
        prefs.edit().putStringSet(KEY_TOLD, kept).apply()
        post(notice)
        return true
    }

    private fun pad(b: BoundingBox, d: Double): BoundingBox? {
        val padded = BoundingBox(b.south - d, b.west - d, b.north + d, b.east + d)
        return padded.takeIf { it.north - it.south <= HazardReportRepository.MAX_SPAN && it.east - it.west <= HazardReportRepository.MAX_SPAN }
    }

    companion object {
        const val CHANNEL = "hazard_notices"
        const val EXTRA_OPEN_TRAIL = "com.jamesellette.trailmaster.OPEN_TRAIL"
        val FOLLOW_EVERY: Duration = Duration.ofMinutes(10)
        private val KEEP_TOLD: Duration = Duration.ofDays(60)
        private const val KEY_ON = "on"
        private const val KEY_TOLD = "told"
        private const val PAD_DEGREES = 0.003
        private const val BEHIND_SLACK_METERS = 200.0
        private const val MAX_TRAILS = 50

        fun typeName(context: Context, type: HazardType): String = context.getString(
            when (type) {
                HazardType.WASHOUT -> R.string.hazard_notice_washout
                HazardType.CLOSURE -> R.string.hazard_notice_closure
                HazardType.BLOWDOWN -> R.string.hazard_notice_blowdown
                HazardType.SNOW -> R.string.hazard_notice_snow
                HazardType.BEAR_ACTIVITY -> R.string.hazard_notice_bear
                HazardType.WILDFIRE -> R.string.hazard_notice_fire
                HazardType.OTHER -> R.string.hazard_notice_other
            },
        )

        internal fun notify(context: Context, notice: HazardNotice) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                android.os.Build.VERSION.SDK_INT >= 33
            ) {
                return
            }
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.hazard_notice_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = context.getString(R.string.hazard_notice_channel_description)
                    },
                )
            }
            val what = typeName(context, notice.hazard.type)
            val title = context.getString(R.string.hazard_notice_title, what, notice.trailName)
            val text = notice.hazard.description.ifBlank { context.getString(R.string.hazard_notice_text) }
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                notice.trailId?.let { putExtra(EXTRA_OPEN_TRAIL, it) }
                if (notice.trailId == null) putExtra(com.jamesellette.trailmaster.core.data.recording.RecordingService.EXTRA_OPEN_RECORD, true)
            }
            val tap = PendingIntent.getActivity(context, notice.hazard.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(CHANNEL, notice.hazard.id.hashCode(), n) }
        }
    }
}

/** The background check for hazards on Wishlist trails, every few hours with signal. */
@HiltWorker
class HazardNoticeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val notices: HazardNotices,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { notices.checkWishlist() }
        return Result.success()
    }

    companion object {
        const val NAME = "hazard-notices"

        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<HazardNoticeWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
