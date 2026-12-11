/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchPaths
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Debug builds only: stands in for the Data Layer between emulators (tools/watch/bridge.py). */
@AndroidEntryPoint
class WatchBridgeReceiver : BroadcastReceiver() {
    @Inject lateinit var link: WatchLink

    override fun onReceive(context: Context, intent: Intent) {
        link.wire = Bridge
        val path = intent.getStringExtra("path") ?: return
        val bytes = Base64.decode(intent.getStringExtra("data").orEmpty(), Base64.URL_SAFE)
        val id = intent.getStringExtra("id")
        if (path == WatchPaths.HEART_RATE) {
            WatchJson.heartRate(bytes)?.let { link.onHeartRate(it.bpm) }
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            val reply = link.handle(WatchJson.command(bytes) ?: WatchCommand())
            Bridge.log("reply:$id", WatchJson.encode(reply))
            pending.finish()
        }
    }

    private object Bridge : WatchWire {
        override suspend fun watches() = listOf("bridge")
        override suspend fun send(watch: String, path: String, bytes: ByteArray): Boolean {
            log(path, bytes)
            return true
        }

        fun log(what: String, bytes: ByteArray) {
            Log.i("WatchBridge", "$what ${Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP)}")
        }
    }
}
