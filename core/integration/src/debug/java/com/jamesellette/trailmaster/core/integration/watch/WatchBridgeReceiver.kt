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
        // A long message comes as a file the bridge wrote into our own files.
        val file = intent.getStringExtra("file")?.takeIf { it.matches(Regex("bridge-[A-Za-z0-9]+")) }?.let { java.io.File(context.filesDir, it) }
        val text = file?.let { f -> runCatching { f.readText().also { f.delete() } }.getOrNull() } ?: intent.getStringExtra("data").orEmpty()
        val bytes = Base64.decode(text.trim(), Base64.URL_SAFE)
        val id = intent.getStringExtra("id")
        if (path == WatchPaths.HEART_RATE) {
            WatchJson.heartRate(bytes)?.let { link.onHeartRate(it.bpm) }
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            val reply = when (path) {
                WatchPaths.MAP -> link.map()
                WatchPaths.MAP_PICTURE -> link.picture(bytes)
                else -> WatchJson.encode(link.handle(WatchJson.command(bytes) ?: WatchCommand()))
            }
            Bridge.log("reply:$id", reply)
            pending.finish()
        }
    }

    private object Bridge : WatchWire {
        override suspend fun watches() = listOf("bridge")
        override suspend fun send(watch: String, path: String, bytes: ByteArray): Boolean {
            log(path, bytes)
            return true
        }

        /** A log line holds about 4,000 characters: a map goes in parts, joined again by the bridge. */
        fun log(what: String, bytes: ByteArray) {
            val text = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP)
            if (text.length <= PART) {
                Log.i("WatchBridge", "$what $text")
                return
            }
            val parts = text.chunked(PART)
            parts.forEachIndexed { i, part -> Log.i("WatchBridge", "part:${i + 1}/${parts.size}:$what $part") }
        }

        private const val PART = 3_000
    }
}
