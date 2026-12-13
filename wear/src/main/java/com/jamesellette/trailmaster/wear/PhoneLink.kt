/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.wear

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.watch.WatchAction
import com.jamesellette.trailmaster.core.watch.WatchCommand
import com.jamesellette.trailmaster.core.watch.WatchFeed
import com.jamesellette.trailmaster.core.watch.WatchHeartRate
import com.jamesellette.trailmaster.core.watch.WatchHike
import com.jamesellette.trailmaster.core.watch.WatchJson
import com.jamesellette.trailmaster.core.watch.WatchMap
import com.jamesellette.trailmaster.core.watch.WatchPaths
import com.jamesellette.trailmaster.core.watch.WatchPictureHeader
import com.jamesellette.trailmaster.core.watch.WatchPictureResult
import com.jamesellette.trailmaster.core.watch.WatchPictures
import com.jamesellette.trailmaster.core.watch.WatchReply
import com.jamesellette.trailmaster.core.watch.WatchResult
import com.jamesellette.trailmaster.core.watch.WatchState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
    /** The map from the phone (Session 24C), and the positions heard since it came. */
    val map: WatchMap? = null,
    val trail: List<GeoPoint> = emptyList(),
    /** The Outdoors map under it (Session 24F), drawn on the phone. */
    val picture: MapPicture? = null,
    /** The phone has no Outdoors map here: not downloaded, and offline. */
    val pictureMissing: Boolean = false,
) {
    val hiking: Boolean get() = state.hike != WatchHike.NONE
}

/** The Outdoors map around the hiker, and where its edges are. */
class MapPicture(val header: WatchPictureHeader, val image: ImageBitmap)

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

    /** Told of every new state, for the tile and the complication. */
    @Volatile var onChange: ((before: WatchState, after: WatchState) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fetching = AtomicBoolean(false)
    @Volatile private var mapTriedAt = Long.MIN_VALUE / 2
    @Volatile private var mapTriedKey: String? = null
    private val picturing = AtomicBoolean(false)
    @Volatile private var pictureTriedAt = Long.MIN_VALUE / 2
    @Volatile private var pictureTried: WatchPictureHeader? = null

    /** The phone sent the hike's state. */
    fun heard(state: WatchState) {
        val before = _view.value.state
        _view.update { view ->
            val hiking = state.hike != WatchHike.NONE
            val here = position(state)
            view.copy(
                phone = PhoneStatus.READY,
                state = state,
                heardAt = SystemClock.elapsedRealtime(),
                map = view.map.takeIf { hiking },
                picture = view.picture.takeIf { hiking && state.mapPicture },
                pictureMissing = view.pictureMissing && hiking && state.mapPicture,
                trail = when {
                    !hiking -> emptyList()
                    here == null || view.trail.lastOrNull()?.let { distanceMeters(it, here) < TRAIL_STEP_METERS } == true -> view.trail
                    else -> (view.trail + here).takeLast(TRAIL_POINTS)
                },
            )
        }
        onChange?.invoke(before, state)
        val key = state.mapKey
        if (state.hike != WatchHike.NONE && key != null && key != _view.value.map?.key) fetchMap(key)
    }

    /**
     * Asks the phone for the map that goes with [key]. A failed try waits a while before the next, unless the
     * phone has a newer map by then.
     */
    private fun fetchMap(key: String) {
        val now = SystemClock.elapsedRealtime()
        if (key == mapTriedKey && now - mapTriedAt < MAP_RETRY_MILLIS) return
        if (!fetching.compareAndSet(false, true)) return
        mapTriedKey = key
        mapTriedAt = now
        scope.launch {
            try {
                val map = attempt {
                    val id = phone ?: wire.find().second.also { phone = it }
                    id?.let { WatchJson.map(wire.request(it, WatchPaths.MAP, ByteArray(0))) }
                }
                if (map != null && map.key.isNotEmpty()) {
                    // The map's track runs to now: the trail starts again from here.
                    _view.update { v -> if (!v.hiking) v else v.copy(map = map, trail = listOfNotNull(position(v.state))) }
                }
            } finally {
                fetching.set(false)
            }
        }
    }

    /**
     * The map page is showing [radiusMeters] around [centre] on a screen [pixels] across: asks the phone for the
     * Outdoors map under it if the one held doesn't reach the edge (Session 24F). Only while it's on screen, and
     * a try that failed for the same place and zoom waits a while.
     */
    fun wantPicture(centre: GeoPoint, radiusMeters: Double, pixels: Int, density: Float) {
        val view = _view.value
        if (!view.hiking || !view.state.mapPicture) return
        if (!WatchPictures.needed(view.picture?.header, centre, radiusMeters)) return
        val now = SystemClock.elapsedRealtime()
        if (now - pictureTriedAt < PICTURE_RETRY_MILLIS && !WatchPictures.needed(pictureTried, centre, radiusMeters)) return
        if (!picturing.compareAndSet(false, true)) return
        val ask = WatchPictures.ask(centre, radiusMeters, pixels, density)
        pictureTried = WatchPictures.bounds(ask)
        pictureTriedAt = now
        scope.launch {
            try {
                val picture = attempt(PICTURE_TIMEOUT_MILLIS) {
                    val id = phone ?: wire.find().second.also { phone = it }
                    id?.let { WatchJson.picture(wire.request(it, WatchPaths.MAP_PICTURE, WatchJson.encode(ask))) }
                }
                val header = picture?.header
                val image = picture?.takeIf { it.header.result == WatchPictureResult.OK }
                    ?.let { BitmapFactory.decodeByteArray(it.image, 0, it.image.size) }?.asImageBitmap()
                _view.update { v ->
                    when {
                        !v.hiking -> v
                        image != null && header != null -> v.copy(picture = MapPicture(header, image), pictureMissing = false)
                        // Nothing here: an older picture from elsewhere would only hide the note.
                        header?.result == WatchPictureResult.NOT_DOWNLOADED -> v.copy(picture = null, pictureMissing = true)
                        else -> v
                    }
                }
            } finally {
                picturing.set(false)
            }
        }
    }

    private fun position(state: WatchState): GeoPoint? {
        val lat = state.latitude ?: return null
        val lon = state.longitude ?: return null
        return GeoPoint(lat, lon)
    }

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

    private suspend fun <T> attempt(timeout: Long = TIMEOUT_MILLIS, block: suspend () -> T?): T? = try {
        withTimeout(timeout) { block() }
    } catch (e: TimeoutCancellationException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TIMEOUT_MILLIS = 12_000L
        const val MAP_RETRY_MILLIS = 30_000L

        /** The phone may have to load the map style and read the tiles first. */
        const val PICTURE_TIMEOUT_MILLIS = 30_000L
        const val PICTURE_RETRY_MILLIS = 45_000L
        const val TRAIL_STEP_METERS = 5.0
        const val TRAIL_POINTS = 2_000
    }
}
