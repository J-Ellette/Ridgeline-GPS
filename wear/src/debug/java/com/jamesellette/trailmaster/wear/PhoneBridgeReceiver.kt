/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

/** Debug builds only: stands in for the Data Layer between emulators (tools/watch/bridge.py). */
class PhoneBridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.wearApp.phone.wire = Bridge
        val path = intent.getStringExtra("path") ?: return
        // A long message comes as a file the bridge wrote into our own files.
        val file = intent.getStringExtra("file")?.takeIf { it.matches(Regex("bridge-[A-Za-z0-9]+")) }?.let { java.io.File(context.filesDir, it) }
        val text = file?.let { f -> runCatching { f.readText().also { f.delete() } }.getOrNull() } ?: intent.getStringExtra("data").orEmpty()
        val bytes = Base64.decode(text.trim(), Base64.URL_SAFE)
        if (path.startsWith("reply:")) Bridge.waiting.remove(path.removePrefix("reply:"))?.complete(bytes)
        else PhoneMessageService.receive(context.wearApp, path, bytes)
    }

    private object Bridge : PhoneWire {
        val waiting = ConcurrentHashMap<String, CompletableDeferred<ByteArray>>()

        override suspend fun find() = PhoneStatus.READY to "bridge"
        override suspend fun request(phone: String, path: String, bytes: ByteArray): ByteArray {
            val id = UUID.randomUUID().toString().take(8)
            val answer = CompletableDeferred<ByteArray>()
            waiting[id] = answer
            log(path, id, bytes)
            return answer.await()
        }

        override suspend fun send(phone: String, path: String, bytes: ByteArray) = log(path, "-", bytes)
        override suspend fun open(phone: String, link: String) = log("open", "-", link.encodeToByteArray())

        private fun log(what: String, id: String, bytes: ByteArray) {
            Log.i("WatchBridge", "$what $id ${Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP)}")
        }
    }
}
