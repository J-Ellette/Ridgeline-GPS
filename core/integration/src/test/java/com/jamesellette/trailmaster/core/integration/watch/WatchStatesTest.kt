/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import com.jamesellette.trailmaster.core.data.navigation.NavigationSignal
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.model.FixQuality
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.Follower
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.LiveStats
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.RecordingMode
import com.jamesellette.trailmaster.core.model.Turn
import com.jamesellette.trailmaster.core.model.TurnCue
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UserPreferences
import com.jamesellette.trailmaster.core.watch.WatchAlertKind
import com.jamesellette.trailmaster.core.watch.WatchGps
import com.jamesellette.trailmaster.core.watch.WatchHike
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchStatesTest {
    private val here = GeoPoint(40.0, -105.0)
    private val active = RecorderState.Active(
        recordingId = 1, name = "Morning hike", startedAt = Instant.EPOCH, paused = false, mode = RecordingMode.HIGH_ACCURACY,
        stats = LiveStats(distanceMeters = 1200.0, movingMillis = 900_000, ascentMeters = 80.0, altitudeMeters = 1700.0, position = here),
        quality = FixQuality.GOOD, segment = 0,
    )

    private fun state(recorder: RecorderState, guidance: Guidance? = null, prefs: UserPreferences = UserPreferences(), locationOn: Boolean = true) =
        WatchStates.of(recorder, guidance, prefs, now = 5, declination = { 8.0 }, turnText = { it.name }, endName = "The end", returning = { "Back to $it" }, locationOn = locationOn)

    private fun guidance(kind: FollowKind, off: Boolean = false, next: NamedPoint? = NamedPoint(Follower.FINISH, GeoPoint(40.0, -104.9)), cue: TurnCue? = null) = Guidance(
        target = FollowTarget(kind, "1", "the start"), lengthMeters = 2000.0, alongMeters = 500.0, remainingMeters = 1500.0,
        offMeters = if (off) 90.0 else 4.0, offRoute = off, nearest = here, bearingDegrees = 200.0,
        next = next, nextMeters = 1500.0, cue = cue, cueMeters = cue?.let { -5.0 },
    )

    @Test
    fun nothingRecordingSendsNoPosition() {
        val s = state(RecorderState.Idle, guidance(FollowKind.ROUTE), UserPreferences(unitSystem = UnitSystem.METRIC))
        assertEquals(WatchHike.NONE, s.hike)
        assertEquals(UnitSystem.METRIC, s.units)
        assertNull(s.coordinates)
        assertNull(s.following)
    }

    @Test
    fun theHikesNumbers() {
        val s = state(active.copy(paused = true, quality = FixQuality.POOR), prefs = UserPreferences(northReference = NorthReference.MAGNETIC))
        assertEquals(WatchHike.PAUSED, s.hike)
        assertEquals(WatchGps.POOR, s.gps)
        assertEquals(1200.0, s.distanceMeters, 0.0)
        assertEquals("40.00000, -105.00000", s.coordinates)
        // The watch's map (Session 24C) draws round these.
        assertEquals(40.0, s.latitude!!, 0.0)
        assertEquals(-105.0, s.longitude!!, 0.0)
        assertEquals(8.0, s.declination!!, 0.0)
        assertTrue(s.magneticNorth)
    }

    @Test
    fun locationTurnedOffOnThePhoneIsSaidSo() {
        // The last fix may still read as good; with Location off no more are coming.
        assertEquals(WatchGps.OFF, state(active.copy(quality = FixQuality.GOOD), locationOn = false).gps)
        assertEquals(WatchGps.GOOD, state(active.copy(quality = FixQuality.GOOD)).gps)
    }

    @Test
    fun theArrowPointsToTheNextPlaceThenBackToTheLineWhenOff() {
        // East along the parallel; not the few metres back to the line.
        assertEquals(90.0, state(active, guidance(FollowKind.ROUTE)).following!!.bearing!!, 0.1)
        assertEquals(500.0, state(active, guidance(FollowKind.ROUTE)).following!!.alongMeters!!, 0.0)
        assertNull(state(active, guidance(FollowKind.POINT)).following!!.alongMeters)
        val off = state(active, guidance(FollowKind.ROUTE, off = true)).following!!
        assertTrue(off.offRoute)
        assertEquals(200.0, off.bearing!!, 0.0)
        assertNull(state(active, guidance(FollowKind.ROUTE, next = null)).following!!.nextMeters)
    }

    @Test
    fun theWayBackIsNamedAsOne() {
        val route = state(active, guidance(FollowKind.ROUTE)).following!!
        assertEquals("the start", route.name)
        assertEquals("The end", route.nextName)
        val back = state(active, guidance(FollowKind.RETURN)).following!!
        assertEquals("Back to the start", back.name)
        assertEquals("The start", back.nextName)
    }

    @Test
    fun turnsCarryTheirArrow() {
        val g = state(active, guidance(FollowKind.ROUTE, cue = TurnCue(495.0, Turn.KEEP_LEFT, here))).following!!
        assertEquals("KEEP_LEFT", g.turn)
        assertEquals(-35f, g.turnDegrees)
        // Just past it, within GPS wobble: at it, not minus five metres.
        assertEquals(0.0, g.turnMeters!!, 0.0)
        val alert = WatchStates.of(NavigationSignal(NavigationSignal.Kind.JUNCTION, "Fork ahead", "Keep left.", -35f, vibrate = false), now = 9)
        assertEquals(WatchAlertKind.JUNCTION, alert.kind)
        assertEquals(-35f, alert.turnDegrees)
        assertEquals(false, alert.vibrate)
    }
}
