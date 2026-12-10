/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripReportTest {
    private val t0 = Instant.parse("2026-12-05T14:00:00Z")

    /** A wiggly loop of [n] points, about 10 m apart, so simplifying has something to drop. */
    private fun track(n: Int, lat: Double = 40.0, lon: Double = -105.3) = List(n) { i ->
        val a = i / n.toDouble() * 2 * Math.PI
        GeoPoint(lat + 0.02 * sin(a) + 0.0002 * sin(i * 1.7), lon + 0.025 * cos(a) + 0.0002 * cos(i * 2.3))
    }

    private fun doc(points: Int = 200, moments: Int = 6) = TripReportDoc(
        title = "Mount \"Sanitas\" loop\n",
        start = t0,
        end = t0.plusSeconds(10_000),
        zone = "America/Denver",
        metric = false,
        distanceMeters = 5_212.4,
        ascentMeters = 400.6,
        descentMeters = 399.0,
        movingSeconds = 7_200,
        segments = listOf(track(points), track(points / 4, 40.03)),
        moments = List(moments) { i ->
            ReportMoment(t0.plusSeconds(i * 600L), if (i == 2) "photo" else "place", "Moment $i <b>", GeoPoint(40.0 + i * 0.001, -105.3), photo = if (i == 2) 1 else null)
        },
        photos = listOf(ReportPhoto(1, t0.plusSeconds(1_200), null)),
    )

    @Test
    fun json_escapesTextAndRoundsNumbers() {
        val json = TripReports.json(doc())
        assertTrue(json, json.startsWith("{\"v\":1,\"title\":\"Mount \\\"Sanitas\\\" loop\""))
        assertTrue(json.contains("\"distance\":5212,"))
        assertTrue(json.contains("\"ascent\":401,"))
        assertTrue(json.contains("\"zone\":\"America/Denver\""))
        assertTrue(json.contains("\"at\":[40.000000,-105.300000]"))
        assertTrue(json.contains("\"photo\":1}"))
        assertTrue(json.contains("\"photos\":[{\"n\":1,\"t\":"))
        assertFalse("no raw newlines", json.contains('\n'))
    }

    @Test
    fun freeLink_roundTripsWithoutPhotos() {
        val link = TripReports.freeLink(doc())
        assertTrue(link, link.startsWith("https://share.ridgelinegps.com/h#1."))
        assertTrue(link.length <= TripReports.MAX_FREE_LINK)
        val json = TripReports.readFreeLink(link)
        assertNotNull(json)
        json!!
        assertTrue(json.contains("\"photos\":[]"))
        assertFalse("photo moments go with the photos", json.contains("\"kind\":\"photo\""))
        assertTrue(json.contains("Moment 1 <b>"))
        assertEquals(5, Regex("\"kind\":").findAll(json).count())
    }

    @Test
    fun freeLink_fitsEvenForALongHike() {
        val long = doc(points = 30_000, moments = 150)
        val link = TripReports.freeLink(long)
        assertTrue("${link.length}", link.length <= TripReports.MAX_FREE_LINK)
        assertNotNull(TripReports.readFreeLink(link))
    }

    @Test
    fun fit_keepsEverySegmentUnderTheLimit() {
        val fitted = TripReports.fit(listOf(track(5_000), track(3_000, 40.1), listOf(GeoPoint(1.0, 1.0))), 2_000)
        assertEquals("a one-point segment is dropped", 2, fitted.size)
        assertTrue(fitted.sumOf { it.size } <= 2_000)
        assertTrue(fitted.all { it.size >= 2 })
    }

    @Test
    fun readFreeLink_refusesOtherLinks() {
        assertNull(TripReports.readFreeLink("https://evil.example/h#1.abc"))
        assertNull(TripReports.readFreeLink("https://share.ridgelinegps.com/h#1.%%%"))
        assertEquals("https://share.ridgelinegps.com/h/AAAAAAAAAAAAAAAA", TripReports.pageLink("AAAAAAAAAAAAAAAA"))
    }

    @Test
    fun kinds_matchThePage() {
        val p = GeoPoint(40.0, -105.0)
        assertEquals("summit", TripReports.kindOf(Moment.Place(t0, p, "Green Mountain", PoiCategory.PEAK, summit = true)))
        assertEquals("place", TripReports.kindOf(Moment.Place(t0, p, "Spring", PoiCategory.SPRING)))
        assertEquals("high", TripReports.kindOf(Moment.HighPoint(t0, p, 2_400.0)))
        assertEquals("gap", TripReports.kindOf(Moment.Gap(t0, p, p, 300.0, java.time.Duration.ofMinutes(5))))
    }
}
