/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.watch

import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.distanceMeters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPicturesTest {
    private val here = GeoPoint(40.3967, -105.6965)

    @Test
    fun thePictureReachesPastTheScreenTheSameDistanceEveryWay() {
        val ask = WatchPictures.ask(here, 500.0, 454, 2f)
        assertEquals(636, ask.pixels)
        val b = WatchPictures.bounds(ask)
        val east = distanceMeters(here, GeoPoint(here.latitude, b.east))
        val north = distanceMeters(here, GeoPoint(b.north, here.longitude))
        val south = distanceMeters(here, GeoPoint(b.south, here.longitude))
        assertEquals(700.0, east, 5.0)
        assertEquals(east, north, 5.0)
        assertEquals(east, south, 5.0)
        assertEquals(500.0, b.radiusMeters, 0.0)
    }

    @Test
    fun aBigWatchIsCappedAndDensityKeptSensible() {
        val ask = WatchPictures.ask(here, 500.0, 900, 7f)
        assertEquals(WatchPictures.MAX_PIXELS, ask.pixels)
        assertEquals(3f, ask.density, 0f)
    }

    @Test
    fun aNewPictureOnlyWhenTheScreenWouldPassItsEdgeOrTheZoomChanges() {
        val picture = WatchPictures.bounds(WatchPictures.ask(here, 500.0, 454, 2f))
        assertTrue(WatchPictures.needed(null, here, 500.0))
        assertFalse(WatchPictures.needed(picture, here, 500.0))
        // 150 m north: the screen still sits inside the 700 m picture.
        assertFalse(WatchPictures.needed(picture, GeoPoint(here.latitude + 150 / 111_320.0, here.longitude), 500.0))
        // 250 m east: its edge would show.
        assertTrue(WatchPictures.needed(picture, GeoPoint(here.latitude, here.longitude + 250 / 85_000.0), 500.0))
        // Zoomed in or out.
        assertTrue(WatchPictures.needed(picture, here, 250.0))
        assertTrue(WatchPictures.needed(picture, here, 1_000.0))
    }

    @Test
    fun aPictureGoesAndComesBackWhole() {
        val header = WatchPictures.bounds(WatchPictures.ask(here, 1_000.0, 454, 2f))
        val image = ByteArray(5_000) { (it * 31).toByte() }
        val back = WatchJson.picture(WatchJson.encode(WatchPicture(header, image)))
        assertNotNull(back)
        assertEquals(header, back!!.header)
        assertArrayEquals(image, back.image)
        val off = WatchJson.picture(WatchJson.encode(WatchPicture(WatchPictureHeader(WatchPictureResult.OFF))))
        assertEquals(WatchPictureResult.OFF, off?.header?.result)
        assertEquals(0, off?.image?.size)
    }

    @Test
    fun brokenPicturesAreNull() {
        assertNull(WatchJson.picture(ByteArray(0)))
        assertNull(WatchJson.picture(byteArrayOf(0, 0, 0, 50, 1, 2)))
        assertNull(WatchJson.picture(byteArrayOf(0x7F, 0, 0, 0)))
        assertNull(WatchJson.picture(ByteArray(200_000)))
    }

    @Test
    fun anOlderPhoneMeansThePictureIsOn() {
        val state = WatchJson.state("""{"hike":"RECORDING"}""".encodeToByteArray())
        assertTrue(state!!.mapPicture)
    }
}
