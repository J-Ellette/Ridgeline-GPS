/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import kotlin.math.abs
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizonsTest {
    private val here = GeoPoint(40.0, -105.0)
    private val metersPerDegree = 111_195.0

    /** Flat ground at 1,000 m, with a ridge [ridge] m high from 4.9 to 5.1 km north, and nothing past [known] m. */
    private fun terrain(ridge: Double? = null, known: Double = 100_000.0) = ElevationLookup { lat, _, _ ->
        val north = (lat - here.latitude) * metersPerDegree
        when {
            north > known -> null
            ridge != null && north in 4_900.0..5_100.0 -> ridge
            else -> 1_000.0
        }
    }

    private fun peak(id: String, metersNorth: Double, ele: Double, metersEast: Double = 0.0) = Poi(
        id, "Peak $id", PoiCategory.PEAK,
        GeoPoint(here.latitude + metersNorth / metersPerDegree, here.longitude + metersEast / (metersPerDegree * 0.766), ele),
        updatedAt = Instant.EPOCH,
    )

    @Test
    fun aRidgeInFrontHidesAPeakBehindIt() {
        val eye = Horizons.eyeAt(here, terrain(ridge = 1_300.0))!!
        val peaks = Horizons.peaks(here, eye, listOf(peak("a", 10_000.0, 1_200.0)), terrain(ridge = 1_300.0))
        assertEquals(Sight.HIDDEN, peaks.single().sight)
    }

    @Test
    fun withoutTheRidgeThePeakIsVisible() {
        val eye = Horizons.eyeAt(here, terrain())!!
        val p = Horizons.peaks(here, eye, listOf(peak("a", 10_000.0, 1_200.0)), terrain()).single()
        assertEquals(Sight.VISIBLE, p.sight)
        assertEquals(0.0, Horizons.turn(0.0, p.bearingDegrees), 0.1)
        assertEquals(10_000.0, p.distanceMeters, 30.0)
    }

    @Test
    fun aLowRidgeUnderTheSightLineDoesNotHideIt() {
        // The sight line is about 95 m above the eyes 5 km out; a ridge 60 m up stays under it.
        val t = terrain(ridge = 1_060.0)
        val p = Horizons.peaks(here, Horizons.eyeAt(here, t)!!, listOf(peak("a", 10_000.0, 1_200.0)), t).single()
        assertEquals(Sight.VISIBLE, p.sight)
    }

    @Test
    fun missingElevationOnTheWayIsUnchecked() {
        val t = terrain(known = 8_000.0)
        // The peak's own height comes from its tag, since the ground there is unknown.
        val p = Horizons.peaks(here, Horizons.eyeAt(here, t)!!, listOf(peak("a", 20_000.0, 1_500.0)), t).single()
        assertEquals(Sight.UNCHECKED, p.sight)
    }

    @Test
    fun theEarthsCurveLowersFarPeaks() {
        // A peak as high as the eyes 50 km away sits below level: about 0.2 degrees with refraction.
        val a = Horizons.angle(1_000.0, 1_000.0, 50_000.0)
        assertEquals(-0.2248 * (1 - Horizons.REFRACTION), a, 0.005)
        assertEquals(196.2 * (1 - Horizons.REFRACTION), Horizons.drop(50_000.0), 1.0)
    }

    @Test
    fun peaksOutOfRangeOrWithoutHeightAreLeftOut() {
        val noHeight = ElevationLookup { _, _, _ -> null }
        val far = peak("far", 70_000.0, 3_000.0)
        val bare = Poi("bare", "Bare", PoiCategory.PEAK, GeoPoint(40.05, -105.0), updatedAt = Instant.EPOCH)
        assertTrue(Horizons.peaks(here, 1_000.0, listOf(far, bare), noHeight).isEmpty())
    }

    @Test
    fun theSkylineIsTheHighestGroundInEachDirection() {
        val t = terrain(ridge = 1_300.0)
        val sky = Horizons.skyline(here, Horizons.eyeAt(here, t)!!, t, range = 20_000.0)
        assertEquals(720, sky.size)
        // North: the ridge, about 298 m above the eyes 5 km out.
        assertEquals(Math.toDegrees(kotlin.math.atan((1_300.0 - Horizons.drop(4_900.0) - 1_001.7) / 4_900.0)), sky[0], 0.05)
        // South: flat ground, just below level.
        assertTrue(sky[360] < 0.0 && sky[360] > -1.0)
        assertEquals(sky[0], Horizons.skylineAt(sky, 0.2), 0.05)
    }

    @Test
    fun straightAheadIsTheCentreAndTurnsMoveAcross() {
        val pose = CameraPose(0.0, 0.0, 0.0)
        val f = 1_000.0
        val (cx, cy) = Horizons.project(0.0, 0.0, pose, f, 500.0, 800.0)!!
        assertEquals(500.0, cx, 1e-6)
        assertEquals(800.0, cy, 1e-6)
        val (rx, ry) = Horizons.project(10.0, 0.0, pose, f, 500.0, 800.0)!!
        assertEquals(500.0 + f * tan(Math.toRadians(10.0)), rx, 1e-6)
        assertEquals(800.0, ry, 1e-6)
        // Up is up the screen.
        val (_, uy) = Horizons.project(0.0, 5.0, pose, f, 500.0, 800.0)!!
        assertTrue(uy < 800.0)
        // Behind the camera.
        assertNull(Horizons.project(180.0, 0.0, pose, f, 500.0, 800.0))
    }

    @Test
    fun lookingUpMovesThingsDownAndRollTurnsThem() {
        val f = 1_000.0
        val (_, y) = Horizons.project(0.0, 0.0, CameraPose(0.0, 5.0, 0.0), f, 0.0, 0.0)!!
        assertEquals(f * tan(Math.toRadians(5.0)), y, 1e-6)
        // The camera turned a quarter clockwise: something to the right now shows above the centre.
        val (x, y2) = Horizons.project(10.0, 0.0, CameraPose(0.0, 0.0, 90.0), f, 0.0, 0.0)!!
        assertEquals(0.0, x, 1e-6)
        assertTrue(y2 < -100.0)
    }

    @Test
    fun thePoseComesFromTheSensorsVectors() {
        // Facing magnetic east, level, upright, where north is 10 degrees east of magnetic north.
        val pose = Horizons.poseOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 0.0, 1.0), 10.0)
        assertEquals(100.0, pose.headingDegrees, 1e-6)
        assertEquals(0.0, pose.pitchDegrees, 1e-6)
        assertEquals(0.0, pose.rollDegrees, 1e-6)
        // Tilted up 30 degrees facing north, with the picture's top turned towards the east (clockwise).
        val up = doubleArrayOf(0.5 * 0.2, -0.5 * 0.98, 0.866 * 0.98)
        val tilted = Horizons.poseOf(doubleArrayOf(0.0, 0.866, 0.5), up, 0.0)
        assertEquals(30.0, tilted.pitchDegrees, 0.05)
        assertTrue(tilted.rollDegrees > 5.0)
        // And a pose projects its own forward direction to the centre.
        assertEquals(0.0, Horizons.project(tilted.headingDegrees, tilted.pitchDegrees, tilted, 1_000.0, 0.0, 0.0)!!.first, 1e-6)
    }

    @Test
    fun draggingTheLineCorrectsTheSensors() {
        val f = 1_000.0
        val c = HorizonCalibration().moved(dx = 100.0, dy = -50.0, turnDegrees = 2.0, scale = 1.1, focalPixels = f)
        assertEquals(-Math.toDegrees(kotlin.math.atan(0.1)), c.headingDegrees, 1e-6)
        assertEquals(-Math.toDegrees(kotlin.math.atan(0.05)), c.pitchDegrees, 1e-6)
        assertEquals(-2.0, c.rollDegrees, 1e-6)
        assertEquals(1.1, c.zoom, 1e-6)
        // Dragged right, a peak straight ahead by the sensors now shows to the right, where the drag put it.
        val shown = HorizonCalibration().moved(100.0, 0.0, 0.0, 1.0, f).applyTo(CameraPose(0.0, 0.0, 0.0))
        val (x, _) = Horizons.project(0.0, 0.0, shown, f, 0.0, 0.0)!!
        assertEquals(100.0, x, 1e-6)
        assertTrue(HorizonCalibration().isDefault)
    }

    @Test
    fun labelsThatWouldOverlapTakeTheNextRow() {
        val xs = listOf(100.0, 120.0, 140.0, 400.0)
        val placed = Horizons.rows(xs, { it }, { 30.0 }, rows = 2, gap = 4.0)
        assertEquals(listOf(100.0 to 0, 120.0 to 1, 400.0 to 0), placed)
    }

    @Test
    fun visiblePeaksComeFirstAndHiddenOnesAreDropped() {
        fun p(id: String, sight: Sight, angle: Double) = HorizonPeak(id, id, here, 0.0, 1_000.0, 0.0, angle, sight)
        val ranked = Horizons.ranked(listOf(p("u", Sight.UNCHECKED, 9.0), p("h", Sight.HIDDEN, 9.0), p("v1", Sight.VISIBLE, 1.0), p("v2", Sight.VISIBLE, 3.0)))
        assertEquals(listOf("v2", "v1", "u"), ranked.map { it.id })
    }

    @Test
    fun fieldOfViewAndFocalLengthAgree() {
        val f = Horizons.focalFor(60.0, 1_080.0)
        assertEquals(60.0, Horizons.fieldOfView(f, 1_080.0), 1e-9)
        assertNotNull(f)
        assertTrue(abs(f - 935.3) < 1.0)
    }
}
