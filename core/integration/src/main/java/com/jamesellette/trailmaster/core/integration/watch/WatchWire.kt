/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.jamesellette.trailmaster.core.watch.WatchPaths
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** How messages reach the watch. */
interface WatchWire {
    /** Watches with our app that are connected straight to this phone; none without Google Play services. */
    suspend fun watches(): List<String>

    /** True if it was handed over. */
    suspend fun send(watch: String, path: String, bytes: ByteArray): Boolean
}

/**
 * Google's Wearable Data Layer. Only watches connected directly (Bluetooth or the same Wi-Fi) are used:
 * for others Google would relay messages through its servers, and these hold heart rate and position.
 */
@Singleton
class DataLayerWire @Inject constructor(@ApplicationContext private val context: Context) : WatchWire {
    override suspend fun watches(): List<String> = quietly(emptyList()) {
        Wearable.getCapabilityClient(context)
            .getCapability(WatchPaths.WATCH_CAPABILITY, CapabilityClient.FILTER_REACHABLE).await()
            .nodes.filter { it.isNearby }.map { it.id }
    }

    override suspend fun send(watch: String, path: String, bytes: ByteArray): Boolean = quietly(false) {
        Wearable.getMessageClient(context).sendMessage(watch, path, bytes).await()
        true
    }

    /** No Play services, no watch, out of range: all the same to the phone, which records either way. */
    private inline fun <T> quietly(otherwise: T, block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        otherwise
    }
}
