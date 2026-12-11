/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchPaths

/** Messages from the phone app, which arrive whether or not the watch app is open. */
class PhoneMessageService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) = receive(wearApp, event.path, event.data)

    companion object {
        fun receive(app: WearApp, path: String, bytes: ByteArray) {
            when (path) {
                WatchPaths.STATE -> WatchJson.state(bytes)?.let { state ->
                    app.phone.heard(state)
                    app.alerts.onState(state)
                }
                WatchPaths.ALERT -> WatchJson.alert(bytes)?.let(app.alerts::give)
            }
        }
    }
}
