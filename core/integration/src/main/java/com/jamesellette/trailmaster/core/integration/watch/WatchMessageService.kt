/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchPaths
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.tasks.asTask

/**
 * Messages from the watch app (Session 24). Google Play services delivers them only between apps with the
 * same ID and signature, so they come from our own watch app; it starts the phone app if need be.
 */
@AndroidEntryPoint
class WatchMessageService : WearableListenerService() {
    @Inject lateinit var link: WatchLink

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchPaths.HEART_RATE) WatchJson.heartRate(event.data)?.let { link.onHeartRate(it.bpm) }
    }

    override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
        return when (path) {
            WatchPaths.COMMAND -> {
                val command = WatchJson.command(request) ?: WatchCommand()
                scope.async { WatchJson.encode(link.handle(command)) }.asTask()
            }
            WatchPaths.MAP -> scope.async { link.map() }.asTask()
            WatchPaths.MAP_PICTURE -> scope.async { link.picture(request) }.asTask()
            else -> null
        }
    }

    private companion object {
        /** Outlives this service, which goes as soon as the message is handed over. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
