/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.navigation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.jamesellette.trailmaster.core.data.recording.Recorder
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.model.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/** A position and when it was taken. */
data class TimedPosition(val point: GeoPoint, val time: Instant, val accuracyMeters: Float? = null)

/**
 * The best position the phone has right now without waiting for a fix (Session 20A): the recording's
 * latest, else the newest of the phone's last known locations, else where the last recording ended.
 * Works offline and without Google services.
 */
@Singleton
class LastPosition @Inject constructor(
    @ApplicationContext private val context: Context,
    private val recorder: Recorder,
    private val recordings: RecordingRepository,
) {
    @SuppressLint("MissingPermission") // checked first
    suspend fun latest(): TimedPosition? {
        (recorder.state.value as? RecorderState.Active)?.stats?.position?.let { return TimedPosition(it, Instant.now(), (recorder.state.value as RecorderState.Active).stats.accuracyMeters) }
        if (allowed()) {
            val manager = context.getSystemService(LocationManager::class.java)
            val best = manager?.getProviders(true)?.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }?.maxByOrNull { it.time }
            if (best != null) {
                return TimedPosition(
                    GeoPoint(best.latitude, best.longitude, if (best.hasAltitude()) best.altitude else null),
                    Instant.ofEpochMilli(best.time),
                    if (best.hasAccuracy()) best.accuracy else null,
                )
            }
        }
        val last = recordings.observeRecordings().first().maxByOrNull { it.startedAt } ?: return null
        val point = recordings.observeTrackPoints(last.id).first().maxByOrNull { it.timestamp } ?: return null
        return TimedPosition(point.point, point.timestamp, point.accuracyMeters)
    }

    private fun allowed() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
}
