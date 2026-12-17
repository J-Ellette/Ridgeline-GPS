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
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.data.recording.KeptPointListener
import com.jamesellette.trailmaster.core.integration.R
import com.jamesellette.trailmaster.core.model.GroupHike
import com.jamesellette.trailmaster.core.model.GroupNotice
import com.jamesellette.trailmaster.core.model.GroupNoticeTracker
import com.jamesellette.trailmaster.core.model.GroupPosition
import com.jamesellette.trailmaster.core.model.GroupStandings
import com.jamesellette.trailmaster.core.model.TrackPoint
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The group hike's side of the recorder (Session X4): while a recording runs and the phone is in an open
 * group, about once a minute it sends the newest position and reads everyone else's, then tells the hiker
 * what's new ("fallen behind", a regroup point, the hike ending). Without signal it waits; only the newest
 * position is sent once there is some, since the others see only that.
 */
@Singleton
class GroupHikeSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val groups: Provider<GroupHikeRepository>,
    private val preferences: com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository,
) : KeptPointListener {
    @Volatile private var lastTaken: Instant? = null
    @Volatile private var pending: GroupPosition? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var standingsFor: String? = null
    private var standings: GroupStandings? = null
    private var notices = GroupNoticeTracker()

    /** Notices go here; the default posts a notification. */
    internal var tell: (GroupHike, GroupNotice, UnitFormatter) -> Unit = { hike, notice, units -> GroupNotifications.notify(context, hike, notice, units) }

    override fun onKeptPoint(point: TrackPoint) {
        val repo = groups.get()
        if (repo.current() == null) return
        val last = lastTaken
        if (last != null && Duration.between(last, point.timestamp) < INTERVAL) return
        lastTaken = point.timestamp
        pending = GroupPosition(point.point, point.accuracyMeters, point.timestamp)
        // A pretend group has no server: it runs here, signal or not.
        if (repo.pretending) scope.launch { sync() } else schedule()
    }

    private fun schedule() {
        val request = OneTimeWorkRequestBuilder<GroupSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(GroupSyncWorker.NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** Sends the newest position and reads the group. True when done; false to try again with signal. */
    suspend fun sync(): Boolean {
        val repo = groups.get()
        val position = pending
        try {
            if (position != null) {
                repo.sendPosition(position)
                if (pending == position) pending = null
            }
            repo.refresh()
        } catch (e: LocatorException) {
            return when (GroupProblem.of(e)) {
                GroupProblem.OFFLINE, GroupProblem.OTHER -> false
                GroupProblem.GONE -> {
                    // The hike ended or this hiker was taken out: read it once more to say so, and stop.
                    pending = null
                    runCatching { repo.refresh() }
                    tellNews()
                    true
                }
                else -> {
                    pending = null
                    true
                }
            }
        }
        tellNews()
        return true
    }

    private suspend fun tellNews() {
        val units = UnitFormatter(runCatching { preferences.preferences.first().unitSystem }.getOrDefault(UnitSystem.IMPERIAL))
        news().forEach { (hike, notice) -> tell(hike, notice, units) }
    }

    @Synchronized
    private fun news(): List<Pair<GroupHike, GroupNotice>> {
        val hike = groups.get().group.value ?: return emptyList()
        if (standingsFor != hike.id) {
            standingsFor = hike.id
            standings = GroupStandings(hike.route)
            notices = GroupNoticeTracker()
        }
        val s = standings ?: return emptyList()
        return notices.update(hike, s.of(hike)).map { hike to it }
    }

    companion object {
        val INTERVAL: Duration = Duration.ofSeconds(60)
    }
}

@HiltWorker
class GroupSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: GroupHikeSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (sync.sync()) Result.success() else Result.retry()

    companion object {
        const val NAME = "group-hike-sync"
    }
}

object GroupNotifications {
    const val CHANNEL = "group-hike"

    /** Opens the group hike screen. */
    const val EXTRA_OPEN_GROUP = "com.jamesellette.trailmaster.OPEN_GROUP_HIKE"

    internal fun notify(context: Context, hike: GroupHike, notice: GroupNotice, units: UnitFormatter) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.group_notice_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.group_notice_channel_description)
                },
            )
        }
        val (key, title, text) = when (notice) {
            is GroupNotice.FellBehind -> Triple(
                "behind-${notice.memberId}",
                if (notice.isMe) context.getString(R.string.group_notice_me_behind_title) else context.getString(R.string.group_notice_behind_title, notice.name),
                context.getString(R.string.group_notice_behind_text, units.distance(notice.gapMeters).toString(), hike.title),
            )
            is GroupNotice.Regroup -> Triple(
                "regroup",
                notice.point.name?.let { context.getString(R.string.group_notice_regroup_named, it) } ?: context.getString(R.string.group_notice_regroup_title),
                context.getString(R.string.group_notice_regroup_text, hike.title),
            )
            GroupNotice.Ended -> Triple("ended", context.getString(R.string.group_notice_ended_title), context.getString(R.string.group_notice_ended_text, hike.title))
        }
        // SINGLE_TOP so a running app gets the extra too (a plain launch intent only brings it to the front).
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_GROUP, true)
        }
        val tap = PendingIntent.getActivity(context, CHANNEL.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_myplaces)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(CHANNEL, key.hashCode(), n) }
    }
}
