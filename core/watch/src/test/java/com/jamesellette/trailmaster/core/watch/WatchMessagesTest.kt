/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchMessagesTest {
    private val walking = WatchState(hike = WatchHike.RECORDING, distanceMeters = 100.0, units = UnitSystem.METRIC)

    @Test
    fun messagesComeBackAsSent() {
        val state = walking.copy(
            altitudeMeters = 1655.2,
            coordinates = "40.01500, -105.27050",
            following = WatchGuidance(name = "Mesa Trail", remainingMeters = 2400.0, turn = "keep left", turnDegrees = -35f, turnMeters = 90.0),
        )
        assertEquals(state, WatchJson.state(WatchJson.encode(state)))
        val reply = WatchReply(WatchResult.OPEN_PHONE, state, "app://watch/start?t=1")
        assertEquals(reply, WatchJson.reply(WatchJson.encode(reply)))
        val command = WatchCommand(WatchAction.MARKER, markerKind = "WATER_DRY", markerLabel = "Water dry")
        assertEquals(command, WatchJson.command(WatchJson.encode(command)))
        val alert = WatchAlert(WatchAlertKind.OFF_ROUTE, "Off route", "200 ft from Mesa Trail.")
        assertEquals(alert, WatchJson.alert(WatchJson.encode(alert)))
        assertEquals(88, WatchJson.heartRate(WatchJson.encode(WatchHeartRate(88)))?.bpm)
    }

    @Test
    fun anOlderAppReadsANewerOnesMessages() {
        val newer = """{"action":"TAKE_PHOTO","feed":"TURBO","flash":true}""".encodeToByteArray()
        assertEquals(WatchCommand(WatchAction.UNKNOWN, WatchFeed.LIVE), WatchJson.command(newer))
        val state = """{"hike":"RECORDING","distanceMeters":12.5,"tide":{"high":3}}""".encodeToByteArray()
        assertEquals(12.5, WatchJson.state(state)!!.distanceMeters, 0.0)
    }

    @Test
    fun rubbishIsNullNotACrash() {
        assertNull(WatchJson.state("not json".encodeToByteArray()))
        assertNull(WatchJson.command(byteArrayOf()))
        assertNull(WatchJson.reply(ByteArray(20_000) { '['.code.toByte() }))
    }

    @Test
    fun startsAndStopsAlwaysGo() {
        val pacer = WatchPacer()
        assertFalse(pacer.due(WatchState(), 0))
        assertTrue(pacer.due(walking, 0))
        pacer.sent(walking, 0)
        // Nobody is looking: distance alone isn't sent.
        assertFalse(pacer.due(walking.copy(distanceMeters = 500.0), 60_000))
        assertTrue(pacer.due(walking.copy(hike = WatchHike.PAUSED), 60_000))
        assertTrue(pacer.due(WatchState(), 60_000))
    }

    @Test
    fun liveSlowAndHeartbeat() {
        val pacer = WatchPacer()
        pacer.sent(walking, 0)
        pacer.asked(WatchFeed.LIVE, 0)
        val further = walking.copy(distanceMeters = 110.0)
        assertFalse(pacer.due(further, 1_000))
        assertTrue(pacer.due(further, 2_000))
        // Nothing to say but the time it was sent: only the heartbeat.
        assertFalse(pacer.due(walking.copy(sentAt = 9), 10_000))
        assertTrue(pacer.due(walking, 30_000))
        pacer.asked(WatchFeed.SLOW, 2_000)
        assertFalse(pacer.due(further, 20_000))
        assertTrue(pacer.due(further, 30_000))
    }

    @Test
    fun aSilentWatchIsForgotten() {
        val pacer = WatchPacer()
        pacer.sent(walking, 0)
        pacer.asked(WatchFeed.LIVE, 0)
        assertTrue(pacer.watching(WatchPacer.LEASE_MILLIS - 1))
        assertFalse(pacer.watching(WatchPacer.LEASE_MILLIS))
        assertFalse(pacer.due(walking.copy(distanceMeters = 900.0), WatchPacer.LEASE_MILLIS))
        pacer.asked(WatchFeed.OFF, 1_000)
        assertFalse(pacer.watching(1_001))
    }
}
