/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import com.jamesellette.trailmaster.core.data.recording.RecordingFinishedListener
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Queues each finished hike for the connected apps hikes are sent to (Session 19B: Strava). The queue
 * is in the database and runs through WorkManager, so it goes when there's a connection, even later.
 */
@Singleton
class SendOnFinish @Inject constructor(private val manager: Provider<IntegrationManager>) : RecordingFinishedListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onRecordingFinished(recordingId: Long) {
        scope.launch { runCatching { manager.get().hikeFinished(recordingId) } }
    }
}
