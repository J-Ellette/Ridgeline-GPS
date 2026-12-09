/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Session 23G: photos on the track, the hike timeline, trail completion and progress along long lines. */
class HikeStoryTest {
    private val start = Instant.parse("2026-07-04T15:00:00Z")

    /** A line due north from 40°N 105°W, a point every ~11 m. */
    private fun line(points: Int, fromLat: Double = 40.0, lon: Double = -105.0) =
        List(points) { GeoPoint(fromLat + it * 0.0001, lon) }

    /** A track along [points], one fix a minute. */
    private fun track(points: List<GeoPoint>, segmentAt: Int? = null) = points.mapIndexed { i, p ->
        TrackPoint(recordingId = 1, timestamp = start.plusSeconds(60L * i), point = p, segment = if (segmentAt != null && i >= segmentAt) 1 else 0)
    }

    // --- Photos ---

    @Test
    fun photoIsPlacedByTimeBetweenTrackPoints() {
        val t = track(line(10))
        val p = PhotoPlacing.atTime(t, start.plusSeconds(90))!!
        assertEquals(40.00015, p.latitude, 1e-7)
        assertEquals(-105.0, p.longitude, 1e-9)
    }

    @Test
    fun photoOutsideTheHikeIsNotPlaced() {
        val t = track(line(10))
        assertNull(PhotoPlacing.atTime(t, start.minus(Duration.ofHours(2))))
        assertEquals(PhotoPlacement.NOT_PLACED, PhotoPlacing.place(t, start.plus(Duration.ofHours(3)), null).second)
        // Just before the start, within the slack: at the start.
        assertEquals(t.first().point, PhotoPlacing.atTime(t, start.minus(Duration.ofMinutes(10))))
    }

    @Test
    fun photosOwnLocationWins() {
        val own = GeoPoint(41.0, -106.0)
        assertEquals(own to PhotoPlacement.PHOTO_GPS, PhotoPlacing.place(track(line(10)), start.plusSeconds(60), own))
    }

    // --- Timeline ---

    @Test
    fun timelineRunsFromStartToFinishWithPlacesPhotosAndGaps() {
        val points = line(30).mapIndexed { i, p -> p.copy(elevationMeters = 2_000.0 + if (i == 15) 200.0 else i.toDouble()) }
        // A gap: the second segment starts ~500 m on.
        val t = track(points.take(20)) + track(points.drop(20).map { it.copy(latitude = it.latitude + 0.0045) }).mapIndexed { i, p ->
            p.copy(timestamp = start.plusSeconds(60L * (20 + i)), segment = 1)
        }
        val peak = Poi("p", "Bald Knob", PoiCategory.PEAK, GeoPoint(40.0015, -105.0003), updatedAt = start)
        val far = Poi("f", "Far Spring", PoiCategory.SPRING, GeoPoint(40.2, -105.0), updatedAt = start)
        val photo = HikePhoto(1, 1, "photos/1/a.jpg", GeoPoint(40.0005, -105.0), start.plusSeconds(300), PhotoPlacement.CAMERA)
        val moments = HikeTimeline.build(t, photos = listOf(photo), places = listOf(peak, far), ascentMeters = 300.0)

        assertTrue(moments.first() is Moment.Start)
        assertTrue(moments.last() is Moment.Finish)
        val place = moments.filterIsInstance<Moment.Place>().single()
        assertEquals("Bald Knob", place.name)
        assertTrue("the high point is at the peak", place.summit)
        assertTrue("no separate high point when the summit is named", moments.none { it is Moment.HighPoint })
        assertEquals(1, moments.filterIsInstance<Moment.Photo>().size)
        val gap = moments.filterIsInstance<Moment.Gap>().single()
        assertTrue(gap.meters > 400)
        assertEquals(moments.map { it.time }.drop(1).dropLast(1), moments.map { it.time }.drop(1).dropLast(1).sorted())
    }

    @Test
    fun trailheadAtTheStartIsNotAMoment() {
        val t = track(line(30))
        val th = Poi("t", "Lower Lot", PoiCategory.TRAILHEAD_PARKING, GeoPoint(40.0, -105.0001), updatedAt = start)
        assertTrue(HikeTimeline.build(t, places = listOf(th)).none { it is Moment.Place })
    }

    // --- Coverage ---

    @Test
    fun coverageCountsWhatWasWalkedWithinThirtyMeters() {
        val trail = line(100)
        val samples = Coverage.samples(listOf(trail))
        // Walked the first half, 15 m to the side (GPS wander).
        val index = CoverageIndex().apply { addSegments(listOf(line(50, lon = -105.00018))) }
        val share = Coverage.share(Coverage.covered(samples, index))
        assertTrue("share $share", share in 0.4..0.6)

        // 100 m away covers nothing.
        val farIndex = CoverageIndex().apply { addSegments(listOf(line(100, lon = -105.0012))) }
        assertEquals(0.0, Coverage.share(Coverage.covered(samples, farIndex)), 0.0)
    }

    @Test
    fun sparseFixesStillCoverTheTrailBetweenThem() {
        val trail = line(100)
        // A fix every ~110 m (battery saver): filled in between.
        val sparse = line(100).filterIndexed { i, _ -> i % 10 == 0 } + trail.last()
        val index = CoverageIndex().apply { addSegments(listOf(sparse)) }
        assertTrue(Coverage.share(Coverage.covered(Coverage.samples(listOf(trail)), index)) >= Coverage.DONE_SHARE)
    }

    @Test
    fun bitsPackAndUnpack() {
        val bits = BooleanArray(19) { it % 3 == 0 }
        assertTrue(bits.contentEquals(Coverage.unpack(Coverage.pack(bits), bits.size)))
    }

    @Test
    fun coverageWorksNearTheTopOfTheMap() {
        val north = List(50) { GeoPoint(64.8, -147.7 + it * 0.0002) }
        val index = CoverageIndex().apply { addSegments(listOf(north)) }
        assertTrue(index.near(GeoPoint(64.80015, -147.695)))
        assertFalse(index.near(GeoPoint(64.802, -147.695)))
    }

    // --- Long lines ---

    @Test
    fun lineProgressCountsSectionsAndMeters() {
        val a = line(100)
        val b = line(100, fromLat = 40.0099)
        val walked = listOf(listOf(a))
        val p = LineProgresses.of(listOf(a to 30.0, b to 30.0), walked)
        assertEquals(1, p.partsDone)
        assertEquals(2, p.parts)
        assertTrue("share ${p.share}", p.share in 0.4..0.6)
    }

    @Test
    fun uncertainHistoricLinesCountFromFurtherAway() {
        assertTrue(LineProgresses.historicRadius(Confidence.APPROXIMATE) > LineProgresses.historicRadius(Confidence.VERIFIED))
        val old = line(100)
        // Walked today's trail 300 m east of where the old line is drawn.
        val today = listOf(listOf(line(100, lon = -104.9965)))
        assertEquals(0, LineProgresses.of(listOf(old to LineProgresses.historicRadius(Confidence.VERIFIED)), today).partsDone)
        assertEquals(1, LineProgresses.of(listOf(old to LineProgresses.historicRadius(Confidence.RECONSTRUCTED)), today).partsDone)
    }

    // --- Story stops spoken while following ---

    @Test
    fun waypointIsAnnouncedOnce() {
        val announcer = Announcer()
        val stop = NamedPoint("Mount Ritter", GeoPoint(37.69, -119.2), story = "Sept. 1872 · We climbed...")
        val first = announcer.update(100.0, null, null, null, null, offRoute = false, waypoint = stop, waypointAlong = 120.0)
        assertEquals(listOf(Announcement.Waypoint(stop)), first)
        assertTrue(announcer.update(110.0, null, null, null, null, offRoute = false, waypoint = stop, waypointAlong = 120.0).isEmpty())
    }
}
