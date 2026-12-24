/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.guardian

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jamesellette.trailmaster.core.model.AqiCategory
import com.jamesellette.trailmaster.core.model.FloodCategory
import com.jamesellette.trailmaster.core.model.GuardianAir
import com.jamesellette.trailmaster.core.model.GuardianFire
import com.jamesellette.trailmaster.core.model.GuardianQuake
import com.jamesellette.trailmaster.core.model.GuardianFlood
import com.jamesellette.trailmaster.core.model.GuardianHotspots
import com.jamesellette.trailmaster.core.model.GuardianNotice
import com.jamesellette.trailmaster.core.model.GuardianReport
import com.jamesellette.trailmaster.core.model.GuardianSettings
import com.jamesellette.trailmaster.core.model.GuardianWarning
import com.jamesellette.trailmaster.core.model.UnitSystem
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Guardian's words for a report: a notification's title and text, and the Guardian screen's line. */
class GuardianText(private val context: Context, private val units: UnitSystem, private val radiusMiles: Int) {
    data class Line(val title: String, val text: String)

    private val area: String
        get() = if (units == UnitSystem.METRIC) {
            context.getString(R.string.guardian_distance_km, (radiusMiles * GuardianSettings.METERS_PER_MILE / 1000).roundToInt())
        } else {
            context.getString(R.string.guardian_distance_miles, radiusMiles)
        }

    fun notice(n: GuardianNotice): Line = when (val r = n.report) {
        is GuardianWarning -> Line(context.getString(R.string.guardian_warning_title, r.event), warningText(r))
        is GuardianFire -> Line(
            if (n.growing) context.getString(R.string.guardian_fire_growing_title, r.fire.name)
            else context.getString(R.string.guardian_fire_title, area, r.fire.name),
            fireText(r),
        )
        is GuardianHotspots -> Line(
            context.resources.getQuantityString(R.plurals.guardian_hotspots_title, n.newHotspots, area, n.newHotspots),
            context.getString(R.string.guardian_hotspots_text),
        )
        is GuardianAir -> Line(context.getString(R.string.guardian_air_title, airName(r.category)), context.getString(R.string.guardian_air_text))
        is GuardianQuake -> quakeLine(r)
        is GuardianFlood -> Line(context.getString(R.string.guardian_flood_title, r.name), floodText(r))
    }

    fun item(r: GuardianReport): GuardianItem = when (r) {
        is GuardianWarning -> GuardianItem(r.kind, r.key, r.event, warningText(r))
        is GuardianFire -> GuardianItem(r.kind, r.key, r.fire.name, fireText(r))
        is GuardianHotspots -> GuardianItem(
            r.kind, r.key,
            context.resources.getQuantityString(R.plurals.guardian_item_hotspots, r.keys.size, r.keys.size),
            context.getString(R.string.guardian_hotspots_text),
        )
        is GuardianAir -> GuardianItem(r.kind, r.key, context.getString(R.string.guardian_air_title, airName(r.category)), context.getString(R.string.guardian_air_text))
        is GuardianQuake -> quakeLine(r).let { GuardianItem(r.kind, r.key, it.title, it.text, r.url, r.tsunami) }
        is GuardianFlood -> GuardianItem(r.kind, r.key, context.getString(R.string.guardian_flood_title, r.name), floodText(r))
    }

    private fun quakeLine(q: GuardianQuake): Line {
        val metric = units == UnitSystem.METRIC
        val divisor = if (metric) 1000.0 else GuardianSettings.METERS_PER_MILE
        val unit = if (metric) "km" else "mi"
        val direction = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(q.bearing / 45).roundToInt() % 8]
        val distance = (q.distance / divisor).roundToInt()
        val location = if (distance == 0) context.getString(R.string.guardian_quake_near) else "$distance $unit $direction"
        val depth = q.depthKm?.let { context.getString(R.string.guardian_quake_depth, it * 1000 / divisor, unit) }
        return Line(context.getString(R.string.guardian_quake_title, q.magnitude, location),
            listOfNotNull(localTime(q.occurred), depth,
                if (q.tsunami) context.getString(R.string.guardian_quake_tsunami) else null).joinToString(" · "))
    }

    private fun localTime(at: java.time.Instant): String =
        java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm z", Locale.getDefault())
            .withZone(java.time.ZoneId.systemDefault()).format(at)

    private fun warningText(r: GuardianWarning): String = listOfNotNull(
        r.issuer, r.message ?: r.headline ?: r.areaDescription ?: r.event,
        r.expires?.let { context.getString(R.string.guardian_expires, localTime(it)) },
    ).joinToString("\n")

    private fun fireText(r: GuardianFire): String = listOfNotNull(
        "NIFC WFIGS", fireSize(r),
        r.discovered?.let { context.getString(R.string.guardian_discovered, localTime(it)) },
    ).joinToString(" · ")

    private fun fireSize(r: GuardianFire): String {
        val acres = r.fire.acres ?: return context.getString(R.string.guardian_fire_text_no_size)
        val n = NumberFormat.getNumberInstance(Locale.getDefault()).format(acres)
        val contained = r.fire.containedPercent ?: return context.getString(R.string.guardian_fire_text_acres, n)
        return context.getString(R.string.guardian_fire_text, n, contained.roundToInt().toString())
    }

    private fun floodText(r: GuardianFlood): String {
        val cat = context.getString(
            when (r.category) {
                FloodCategory.MINOR -> R.string.guardian_flood_minor
                FloodCategory.MODERATE -> R.string.guardian_flood_moderate
                FloodCategory.MAJOR -> R.string.guardian_flood_major
            },
        )
        val stage = r.stageFeet ?: return context.getString(R.string.guardian_flood_text, cat)
        return context.getString(R.string.guardian_flood_text_stage, cat, String.format(Locale.getDefault(), "%.1f", stage))
    }

    private fun airName(c: AqiCategory): String = context.getString(
        when (c) {
            AqiCategory.UNHEALTHY -> R.string.guardian_air_unhealthy
            AqiCategory.VERY_UNHEALTHY -> R.string.guardian_air_very_unhealthy
            AqiCategory.HAZARDOUS -> R.string.guardian_air_hazardous
            else -> R.string.guardian_air_other
        },
    )
}

/** Guardian's notifications: one per report, each saying plainly it isn't an official evacuation warning. */
object GuardianNotifications {
    const val CHANNEL = "guardian"

    /** Set on the app's launch intent: open the Guardian page. */
    const val EXTRA_ITEM = "com.jamesellette.trailmaster.GUARDIAN_ITEM"
    val selectedItem = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    const val EXTRA_OPEN_GUARDIAN = "com.jamesellette.trailmaster.OPEN_GUARDIAN"

    internal fun post(context: Context, notice: GuardianNotice, line: GuardianText.Line) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.guardian_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.guardian_channel_description)
                },
            )
        }
        val text = line.text + "\n\n" + context.getString(R.string.guardian_not_official)
        // SINGLE_TOP so a running app gets the extra too (a plain launch intent only brings it to the front).
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_GUARDIAN, true)
            putExtra(EXTRA_ITEM, notice.report.key)
        }
        val id = notice.report.key.hashCode()
        val tap = PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .apply {
                val warning = notice.report as? GuardianWarning
                val end = listOfNotNull(warning?.ends, warning?.expires).minOrNull()
                if (end != null) setTimeoutAfter((end.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(1L))
            }
            .setContentTitle(line.title)
            .setContentText(line.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .build()
        runCatching { nm.notify(CHANNEL, id, n) }
        summarize(context, nm, open?.let { Intent(it).apply { removeExtra(EXTRA_ITEM) } })
    }

    /**
     * Guardian's own group, with a summary that opens the Guardian page. Without it Android bundles the app's
     * notifications together once there are a few, and tapping that bundle can open another one's screen
     * (seen on the emulator: the Record tab, from "Recording interrupted").
     */
    private const val GROUP = "com.jamesellette.trailmaster.GUARDIAN"
    private const val SUMMARY_ID = 0x6A4D

    private fun summarize(context: Context, nm: NotificationManager, open: android.content.Intent?) {
        val count = runCatching {
            nm.activeNotifications.count { it.tag == CHANNEL && it.id != SUMMARY_ID && it.notification.group == GROUP }
        }.getOrDefault(0)
        if (count < 2) return
        val tap = PendingIntent.getActivity(context, SUMMARY_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = context.resources.getQuantityString(R.plurals.guardian_summary, count, count)
        val summary = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.guardian_not_official))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .build()
        runCatching { nm.notify(CHANNEL, SUMMARY_ID, summary) }
    }
}

/** A refresh hint has to be confirmed against the active local feed before any notification. */
@HiltWorker
class GuardianRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val watch: GuardianWatch,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!watch.acceptsTopic(inputData.getString("zone"))) return Result.success()
        watch.checkPush(mapOf("zone" to inputData.getString("zone").orEmpty(),
            "type" to "guardian_nws_refresh", "id" to inputData.getString("id").orEmpty(),
            "deadline" to inputData.getString("deadline").orEmpty()))
        return Result.success()
    }
}

/** Connected fallback check. WorkManager may run it later in Doze. */
@HiltWorker
class GuardianWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val watch: GuardianWatch,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { watch.check() }
        return Result.success()
    }

    companion object {
        const val NAME = "guardian"
        private const val NOW = "guardian-now"
        const val EVERY_MINUTES = 60L

        fun refreshNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<GuardianWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        }

        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) {
                work.cancelUniqueWork(NAME)
                work.cancelUniqueWork(NOW)
                return
            }
            val request = PeriodicWorkRequestBuilder<GuardianWorker>(EVERY_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/**
 * The stand-alone Guardian app (Ridgeline GPS: Guardian), not built yet. When it's on the phone, Guardian Lite
 * here turns off so the same alert never comes twice, and the "Upgrade to Guardian Pro" link shows. How the
 * apps find each other is for the Guardian app's sessions: until then there's no package to look for.
 */
object GuardianApp {
    /** The Guardian app's package, once it exists. */
    val PACKAGE: String? = null

    /** Whether the "Upgrade to Guardian Pro" link shows: only once the Guardian app exists. */
    val UPGRADE_LINK: Boolean get() = PACKAGE != null

    fun installed(context: Context): Boolean {
        val pkg = PACKAGE ?: return false
        return runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }
}
