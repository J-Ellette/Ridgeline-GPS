/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.UnitSystem
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The phone and the watch (Session 24). The phone does the GPS and the recording; the watch shows it,
 * sends commands and adds its heart rate. Everything goes as small messages straight between the two.
 *
 * The apps update separately, so either side may be older: new fields need defaults, and a value one
 * side doesn't know falls back to that field's default ([WatchJson]).
 */
object WatchPaths {
    /** Watch to phone, answered with a [WatchReply]. */
    const val COMMAND = "/ridgeline/command"

    /** Watch to phone: a [WatchHeartRate]. */
    const val HEART_RATE = "/ridgeline/heart-rate"

    /** Phone to watch: a [WatchState]. */
    const val STATE = "/ridgeline/state"

    /** Phone to watch: a [WatchAlert]. */
    const val ALERT = "/ridgeline/alert"

    /** Watch to phone, answered with a [WatchMap] (Session 24C). */
    const val MAP = "/ridgeline/map"

    /** Watch to phone: a [WatchPictureAsk], answered with a [WatchPicture] (Session 24F). */
    const val MAP_PICTURE = "/ridgeline/map-picture"

    /** What each app declares, so the other can find it (res/values/wear.xml on both sides). */
    const val WATCH_CAPABILITY = "ridgeline_watch"
    const val PHONE_CAPABILITY = "ridgeline_phone"
}

/** How often the watch wants the numbers. */
@Serializable
enum class WatchFeed {
    /** On screen: every couple of seconds. */
    LIVE,

    /** Screen dimmed: now and then. */
    SLOW,

    /** Not looking: only starts, stops and alerts. */
    OFF,
}

@Serializable
enum class WatchAction {
    /** Just the current state (and the [WatchFeed]). */
    STATE,
    START,
    PAUSE,
    RESUME,
    STOP,
    MARKER,
    RETURN_TO_START,
    STOP_FOLLOWING,

    /** From a newer watch app than this phone app understands. */
    UNKNOWN,
}

@Serializable
data class WatchCommand(
    val action: WatchAction = WatchAction.UNKNOWN,
    val feed: WatchFeed = WatchFeed.LIVE,
    /** For [WatchAction.MARKER]: a `MarkerKind` name, and what the watch called it. */
    val markerKind: String? = null,
    val markerLabel: String? = null,
)

@Serializable
enum class WatchResult {
    OK,

    /** Android won't let the phone start GPS from the background: open this link on the phone to start. */
    OPEN_PHONE,

    /** The phone app hasn't been allowed to use location yet. */
    NEEDS_LOCATION,

    /** Location is turned off on the phone, so it would record with no GPS. An older watch reads this as [FAILED]. */
    LOCATION_OFF,

    /** An interrupted hike is waiting on the phone to be resumed or finished first. */
    INTERRUPTED,

    /** No GPS position yet, so nowhere to put a marker. */
    NO_POSITION,
    NOT_RECORDING,
    FAILED,
}

@Serializable
data class WatchReply(
    val result: WatchResult = WatchResult.FAILED,
    val state: WatchState = WatchState(),
    /** For [WatchResult.OPEN_PHONE]. */
    val link: String? = null,
)

@Serializable
enum class WatchHike { NONE, RECORDING, PAUSED }

@Serializable
enum class WatchGps {
    GOOD,
    POOR,
    NONE,

    /** Location is turned off on the phone. An older watch reads this as [NONE]. */
    OFF,
}

/** Everything the watch shows. Distances in metres, as the phone has them; the watch formats them in [units]. */
@Serializable
data class WatchState(
    val hike: WatchHike = WatchHike.NONE,
    /** When the phone sent it (epoch ms, the phone's clock). */
    val sentAt: Long = 0,
    val units: UnitSystem = UnitSystem.IMPERIAL,
    val distanceMeters: Double = 0.0,
    val movingMillis: Long = 0,
    val ascentMeters: Double = 0.0,
    val descentMeters: Double = 0.0,
    val altitudeMeters: Double? = null,
    val gps: WatchGps = WatchGps.NONE,
    /** Already in the format chosen on the phone. */
    val coordinates: String? = null,
    /** Degrees east, for turning the watch's compass to true north; null before a position. */
    val declination: Double? = null,
    /** The phone's setting: show bearings from magnetic north. */
    val magneticNorth: Boolean = false,
    val following: WatchGuidance? = null,
    /** The phone's position, for the watch's map (Session 24C). */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Which [WatchMap] goes with this: when it changes, the watch asks for the new one. Null with nothing to map. */
    val mapKey: String? = null,
    /** The phone's setting: the Outdoors map under the watch's map (Session 24F). Off, the watch doesn't ask for it. */
    val mapPicture: Boolean = true,
) {
    /** The same thing to look at, whenever it was sent. */
    fun sameAs(other: WatchState?): Boolean = other != null && copy(sentAt = 0) == other.copy(sentAt = 0)
}

/** The route, trail or way back being followed. */
@Serializable
data class WatchGuidance(
    val name: String = "",
    val remainingMeters: Double? = null,
    val remainingSeconds: Long? = null,
    val offRoute: Boolean = false,
    val offMeters: Double = 0.0,
    val arrived: Boolean = false,
    /** The way to go, degrees from true north: back to the line when off it, else to the next place. */
    val bearing: Double? = null,
    val nextName: String? = null,
    val nextMeters: Double? = null,
    /** The next junction: "keep left", the arrow's angle (0 ahead, negative left), and how far. */
    val turn: String? = null,
    val turnDegrees: Float? = null,
    val turnMeters: Double? = null,
    /** How far along the line, for the complication's progress (Session 24C). */
    val alongMeters: Double? = null,
)

@Serializable
enum class WatchAlertKind {
    OFF_ROUTE,
    BACK_ON_ROUTE,
    JUNCTION,
    SECTION,
    WAYPOINT,

    /** A hike began on the phone: the watch offers to show it. */
    HIKE_STARTED,
    OTHER,
}

/** Something to buzz for, in the phone's own words. */
@Serializable
data class WatchAlert(
    val kind: WatchAlertKind = WatchAlertKind.OTHER,
    val title: String = "",
    val text: String = "",
    val turnDegrees: Float? = null,
    /** The phone's vibration setting. */
    val vibrate: Boolean = true,
    val sentAt: Long = 0,
)

@Serializable
data class WatchHeartRate(val bpm: Int = 0)

/** A named place on the watch's map. */
@Serializable
data class WatchMapPlace(val name: String = "", val latitude: Double = 0.0, val longitude: Double = 0.0)

/**
 * The watch's map (Session 24C): the stretch of the followed line around the hiker, the track walked so far
 * and the places along the way, as encoded polylines (`PolylineCodec.encodeParts`). The watch draws them
 * with the live position; there are no map tiles.
 */
@Serializable
data class WatchMap(
    val key: String = "",
    val name: String? = null,
    val line: String = "",
    val track: String = "",
    val places: List<WatchMapPlace> = emptyList(),
)

/** The watch's map wants the Outdoors map under it: around [latitude], [longitude], for [radiusMeters] to the screen's edge. */
@Serializable
data class WatchPictureAsk(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val radiusMeters: Double = 0.0,
    /** How wide the picture should be, in the watch's pixels. */
    val pixels: Int = 0,
    /** The watch's screen density, so lines and labels come out the size they are on the phone. */
    val density: Float = 2f,
)

@Serializable
enum class WatchPictureResult {
    OK,

    /** Turned off in the phone's settings. */
    OFF,

    /** No Outdoors map here: not downloaded, and the phone is offline. */
    NOT_DOWNLOADED,

    /** No hike, or the map couldn't be drawn. */
    FAILED,
}

/** What a [WatchPicture] shows: the [radiusMeters] it was made for, and the edges of the picture. */
@Serializable
data class WatchPictureHeader(
    val result: WatchPictureResult = WatchPictureResult.FAILED,
    val radiusMeters: Double = 0.0,
    val north: Double = 0.0,
    val south: Double = 0.0,
    val west: Double = 0.0,
    val east: Double = 0.0,
)

/** The Outdoors map around the hiker, drawn on the phone (Session 24F): a WebP [image], empty unless [WatchPictureHeader.result] is OK. */
class WatchPicture(val header: WatchPictureHeader, val image: ByteArray = ByteArray(0))

/** Reads and writes the messages. Anything unreadable is null, never an exception. */
object WatchJson {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    /** Larger than any of these messages should be. */
    private const val MAX_BYTES = 16_384

    /** The map is bigger, and kept under the Data Layer's 100 KB a message ([WatchMaps.MAX_BYTES]). */
    private const val MAX_MAP_BYTES = 96_000

    fun encode(command: WatchCommand): ByteArray = write(WatchCommand.serializer(), command)
    fun encode(reply: WatchReply): ByteArray = write(WatchReply.serializer(), reply)
    fun encode(state: WatchState): ByteArray = write(WatchState.serializer(), state)
    fun encode(alert: WatchAlert): ByteArray = write(WatchAlert.serializer(), alert)
    fun encode(heartRate: WatchHeartRate): ByteArray = write(WatchHeartRate.serializer(), heartRate)
    fun encode(map: WatchMap): ByteArray = write(WatchMap.serializer(), map)
    fun encode(ask: WatchPictureAsk): ByteArray = write(WatchPictureAsk.serializer(), ask)

    /** The header's length (4 bytes), the header, then the image as it is. */
    fun encode(picture: WatchPicture): ByteArray {
        val header = write(WatchPictureHeader.serializer(), picture.header)
        val out = ByteArray(4 + header.size + picture.image.size)
        for (i in 0 until 4) out[i] = (header.size ushr (24 - 8 * i)).toByte()
        header.copyInto(out, 4)
        picture.image.copyInto(out, 4 + header.size)
        return out
    }

    fun command(bytes: ByteArray): WatchCommand? = read(WatchCommand.serializer(), bytes)
    fun reply(bytes: ByteArray): WatchReply? = read(WatchReply.serializer(), bytes)
    fun state(bytes: ByteArray): WatchState? = read(WatchState.serializer(), bytes)
    fun alert(bytes: ByteArray): WatchAlert? = read(WatchAlert.serializer(), bytes)
    fun heartRate(bytes: ByteArray): WatchHeartRate? = read(WatchHeartRate.serializer(), bytes)
    fun map(bytes: ByteArray): WatchMap? = read(WatchMap.serializer(), bytes, MAX_MAP_BYTES)
    fun pictureAsk(bytes: ByteArray): WatchPictureAsk? = read(WatchPictureAsk.serializer(), bytes)

    fun picture(bytes: ByteArray): WatchPicture? {
        if (bytes.size < 4 || bytes.size > MAX_MAP_BYTES) return null
        var length = 0
        for (i in 0 until 4) length = (length shl 8) or (bytes[i].toInt() and 0xFF)
        if (length <= 0 || 4 + length > bytes.size) return null
        val header = read(WatchPictureHeader.serializer(), bytes.copyOfRange(4, 4 + length)) ?: return null
        return WatchPicture(header, bytes.copyOfRange(4 + length, bytes.size))
    }

    private fun <T> write(serializer: KSerializer<T>, value: T): ByteArray = json.encodeToString(serializer, value).encodeToByteArray()

    private fun <T> read(serializer: KSerializer<T>, bytes: ByteArray, max: Int = MAX_BYTES): T? =
        if (bytes.size > max) null else runCatching { json.decodeFromString(serializer, bytes.decodeToString()) }.getOrNull()
}

/**
 * When to send the watch another state: at the pace it asked for, only if something changed, and at least
 * every [HEARTBEAT_MILLIS] so it can tell a steady phone from one out of reach. The watch has to keep
 * asking: after [LEASE_MILLIS] without a word the phone stops, so a watch left behind costs nothing.
 */
class WatchPacer {
    private var feed = WatchFeed.OFF
    private var leaseEnds = 0L
    private var lastSent: WatchState? = null
    private var lastSentAt = Long.MIN_VALUE / 2

    /** The watch spoke at [now] and wants [feed]. */
    fun asked(feed: WatchFeed, now: Long) {
        this.feed = feed
        leaseEnds = now + LEASE_MILLIS
    }

    /** True while the watch is showing the hike. */
    fun watching(now: Long): Boolean = feed != WatchFeed.OFF && now < leaseEnds

    /** Should [state] go now? Starting, pausing and stopping always do. Call [sent] if it went. */
    fun due(state: WatchState, now: Long): Boolean {
        if (state.hike != (lastSent?.hike ?: WatchHike.NONE)) return true
        if (!watching(now) || state.hike == WatchHike.NONE) return false
        val since = now - lastSentAt
        if (since >= HEARTBEAT_MILLIS) return true
        val pace = if (feed == WatchFeed.LIVE) LIVE_MILLIS else HEARTBEAT_MILLIS
        return since >= pace && !state.sameAs(lastSent)
    }

    fun sent(state: WatchState, now: Long) {
        lastSent = state
        lastSentAt = now
    }

    companion object {
        const val LIVE_MILLIS = 2_000L
        const val HEARTBEAT_MILLIS = 30_000L

        /** The watch renews every [RENEW_MILLIS], so one lost message doesn't end it. */
        const val LEASE_MILLIS = 150_000L
        const val RENEW_MILLIS = 60_000L

        /** A state older than this while recording means the phone is out of reach. */
        const val STALE_MILLIS = 75_000L
    }
}
