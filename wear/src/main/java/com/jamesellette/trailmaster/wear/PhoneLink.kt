/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.net.toUri
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.jamesellette.trailmaster.core.watch.WatchAction
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchFeed
import com.jamesellette.trailmaster.core.watch.WatchHeartRate
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchPaths
import com.jamesellette.trailmaster.core.watch.WatchReply
import com.jamesellette.trailmaster.core.watch.WatchResult
import com.jamesellette.trailmaster.core.watch.WatchState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/** The phone, as far as the watch can tell. */
enum class PhoneStatus { LOOKING, READY, OUT_OF_REACH, NO_APP }

/** What the watch knows of the hike. */
data class HikeView(
    val phone: PhoneStatus = PhoneStatus.LOOKING,
    val state: WatchState = WatchState(),
    /** When the phone last said anything (elapsedRealtime). */
    val heardAt: Long = 0,
    /** This watch's own sensor. */
    val heartRate: Int? = null,
) {
    val hiking: Boolean get() = state.hike != WatchHike.NONE
}

/** How messages reach the phone. */
interface PhoneWire {
    /** The phone with our app on it, or why there's none. */
    suspend fun find(): Pair<PhoneStatus, String?>
    suspend fun request(phone: String, path: String, bytes: ByteArray): ByteArray
    suspend fun send(phone: String, path: String, bytes: ByteArray)

    /** Opens [link] on the phone. */
    suspend fun open(phone: String, link: String)
}

/** Google's Wearable Data Layer, straight to the phone only: heart rate isn't relayed through a server. */
class DataLayerPhoneWire(private val context: Context) : PhoneWire {
    override suspend fun find(): Pair<PhoneStatus, String?> {
        val phone = Wearable.getCapabilityClient(context)
            .getCapability(WatchPaths.PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE).await()
            .nodes.firstOrNull { it.isNearby }
        if (phone != null) return PhoneStatus.READY to phone.id
        val connected = Wearable.getNodeClient(context).connectedNodes.await().any { it.isNearby }
        return (if (connected) PhoneStatus.NO_APP else PhoneStatus.OUT_OF_REACH) to null
    }

    override suspend fun request(phone: String, path: String, bytes: ByteArray): ByteArray =
        Wearable.getMessageClient(context).sendRequest(phone, path, bytes).await()

    override suspend fun send(phone: String, path: String, bytes: ByteArray) {
        Wearable.getMessageClient(context).sendMessage(phone, path, bytes).await()
    }

    override suspend fun open(phone: String, link: String) {
        RemoteActivityHelper(context).startRemoteActivity(
            Intent(Intent.ACTION_VIEW, link.toUri()).addCategory(Intent.CATEGORY_BROWSABLE),
            phone,
        ).await()
    }
}

/** The watch's side of the link to the phone (Session 24): the hike as last heard, and commands to it. */
class PhoneLink(context: Context) {
    @Volatile var wire: PhoneWire = DataLayerPhoneWire(context)

    private val _view = MutableStateFlow(HikeView())
    val view: StateFlow<HikeView> = _view.asStateFlow()

    @Volatile private var phone: String? = null

    /** The phone sent the hike's state. */
    fun heard(state: WatchState) = _view.update { it.copy(phone = PhoneStatus.READY, state = state, heardAt = SystemClock.elapsedRealtime()) }

    /** Sends a command and waits for how it went; null if the phone can't be reached. */
    suspend fun command(command: WatchCommand): WatchReply? {
        var status = PhoneStatus.OUT_OF_REACH
        val reply = attempt {
            val found = wire.find()
            status = found.first
            phone = found.second
            found.second?.let { WatchJson.reply(wire.request(it, WatchPaths.COMMAND, WatchJson.encode(command))) }
        }
        if (reply == null) {
            // The app is there but didn't answer: as good as out of reach.
            _view.update { it.copy(phone = if (status == PhoneStatus.READY) PhoneStatus.OUT_OF_REACH else status) }
            return null
        }
        heard(reply.state)
        val link = reply.link
        val id = phone
        if (reply.result == WatchResult.OPEN_PHONE && link != null && id != null) attempt { wire.open(id, link) }
        return reply
    }

    /** Asks how things stand, and how often to be told. */
    suspend fun refresh(feed: WatchFeed): WatchReply? = command(WatchCommand(WatchAction.STATE, feed))

    /** The sensor's reading, for this screen. */
    fun heartRate(bpm: Int?) = _view.update { it.copy(heartRate = bpm) }

    /** Sends a reading to the phone. A lost one is no matter: the next is seconds away. */
    suspend fun sendHeartRate(bpm: Int) {
        val sent = attempt {
            val id = phone ?: wire.find().second.also { phone = it }
            id?.let {
                wire.send(it, WatchPaths.HEART_RATE, WatchJson.encode(WatchHeartRate(bpm)))
                true
            }
        }
        if (sent == null) phone = null
    }

    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        withTimeout(TIMEOUT_MILLIS) { block() }
    } catch (e: TimeoutCancellationException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TIMEOUT_MILLIS = 12_000L
    }
}
