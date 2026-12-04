/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CompassTest {
    @Test
    fun trueAndMagneticAcrossNorth() {
        // Boulder: about 7.6° E. A compass reading 355° M is 2.6° true.
        assertEquals(2.6, Compass.magneticToTrue(355.0, 7.6), 1e-9)
        assertEquals(355.0, Compass.trueToMagnetic(2.6, 7.6), 1e-9)
        // Maine: about 14° W.
        assertEquals(346.0, Compass.magneticToTrue(0.0, -14.0), 1e-9)
    }

    @Test
    fun shownFollowsTheSetting() {
        assertEquals(92.4, Compass.shown(100.0, NorthReference.MAGNETIC, 7.6), 1e-9)
        assertEquals(100.0, Compass.shown(100.0, NorthReference.TRUE, 7.6), 1e-9)
        // No declination yet (no position): stays true.
        assertEquals(100.0, Compass.shown(100.0, NorthReference.MAGNETIC, null), 1e-9)
    }

    @Test
    fun smoothingTakesTheShortWayRound() {
        assertEquals(-20.0, Compass.difference(10.0, 350.0), 1e-9)
        assertEquals(20.0, Compass.difference(350.0, 10.0), 1e-9)
        // From 350° toward 10°, a fifth of the way is 354°, not 334°.
        assertEquals(354.0, Compass.smooth(350.0, 10.0), 1e-9)
        assertEquals(42.0, Compass.smooth(null, 42.0), 1e-9)
    }

    @Test
    fun pointsAndDeclinationText() {
        assertEquals("N", Compass.point(359.0))
        assertEquals("NE", Compass.point(30.0))
        assertEquals("W", Compass.point(-90.0))
        assertEquals("7.6° E", Compass.declinationText(7.61))
        assertEquals("14.0° W", Compass.declinationText(-13.98))
        assertEquals("0.0°", Compass.declinationText(0.02))
    }
}
