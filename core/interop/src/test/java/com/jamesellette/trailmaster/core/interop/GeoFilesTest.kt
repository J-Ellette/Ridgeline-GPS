/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.interop

import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoFilesTest {
    private val t0 = Instant.parse("2026-11-28T15:00:00Z")

    /** Everything a file can hold: two segments with times, elevation, heart rate and cadence; a route; waypoints. */
    private val sample = GeoFile(
        name = "Mount Sanitas & back",
        tracks = listOf(
            Track(
                "Morning hike",
                listOf(
                    listOf(
                        TrackPoint(GeoPoint(40.0206, -105.2963, 1702.4), t0, 98, 52, 18.5, 55.0, 1013.25),
                        TrackPoint(GeoPoint(40.0215, -105.2971, 1731.0), t0.plusSeconds(60), 121, 55),
                    ),
                    listOf(
                        TrackPoint(GeoPoint(40.0226, -105.2938, 1790.6), t0.plusSeconds(900), 132, 50),
                        TrackPoint(GeoPoint(40.0231, -105.2925, 1805.2), t0.plusSeconds(960), 128, 49),
                    ),
                ),
            ),
        ),
        routes = listOf(PlannedLine("Planned loop", listOf(GeoPoint(40.02, -105.30, 1700.0), GeoPoint(40.03, -105.29, 1800.0)), "Clockwise")),
        waypoints = listOf(FileWaypoint("Summit <Sanitas>", GeoPoint(40.0336, -105.3055, 2097.0), "Views & wind", t0.plusSeconds(3600), "Summit")),
    )

    private fun roundTrip(file: GeoFile, format: GeoFormat): GeoFile {
        val bytes = ByteArrayOutputStream().also { GeoFiles.write(file, format, it) }.toByteArray()
        assertEquals(format, GeoFormat.detect(bytes.copyOf(minOf(bytes.size, 512)), null))
        return GeoFiles.read(ByteArrayInputStream(bytes), format)
    }

    @Test
    fun roundTripsKeepWhatTheFormatMatrixSays() {
        for (format in GeoFormat.EXPORTABLE) {
            val back = roundTrip(sample, format)
            val keeps = { f: GeoField -> FormatMatrix.keeps(format, f) }
            val track = back.tracks.single()
            val original = sample.tracks.single()
            assertEquals("$format points", original.points.map { it.point.latitude }, track.points.map { it.point.latitude })
            assertEquals("$format lon", original.points.map { it.point.longitude }, track.points.map { it.point.longitude })
            if (keeps(GeoField.NAMES)) {
                assertEquals("$format name", "Morning hike", track.name)
                assertEquals("$format file name", "Mount Sanitas & back", back.name)
            }
            if (keeps(GeoField.SEGMENTS)) assertEquals("$format segments", 2, track.segments.size)
            if (keeps(GeoField.TIMES)) assertEquals("$format times", original.points.map { it.time }, track.points.map { it.time })
            if (keeps(GeoField.ELEVATION)) assertEquals("$format ele", original.points.map { it.point.elevationMeters }, track.points.map { it.point.elevationMeters })
            assertEquals("$format hr", if (keeps(GeoField.HEART_RATE)) original.points.map { it.heartRate } else List(4) { null }, track.points.map { it.heartRate })
            assertEquals("$format cad", if (keeps(GeoField.CADENCE)) original.points.map { it.cadence } else List(4) { null }, track.points.map { it.cadence })
            assertEquals("$format temperature", if (keeps(GeoField.TEMPERATURE)) original.points.map { it.temperatureC } else List(4) { null }, track.points.map { it.temperatureC })
            assertEquals("$format humidity", if (keeps(GeoField.HUMIDITY)) original.points.map { it.humidityPercent } else List(4) { null }, track.points.map { it.humidityPercent })
            assertEquals("$format pressure", if (keeps(GeoField.PRESSURE)) original.points.map { it.pressureHpa } else List(4) { null }, track.points.map { it.pressureHpa })
            if (keeps(GeoField.ROUTES)) {
                val route = back.routes.single()
                assertEquals("$format route", sample.routes[0].points, route.points)
                assertEquals("Planned loop", route.name)
            }
            if (keeps(GeoField.WAYPOINTS)) {
                val wpt = back.waypoints.single()
                assertEquals("$format wpt name", "Summit <Sanitas>", wpt.name)
                assertEquals(sample.waypoints[0].point, wpt.point)
                if (keeps(GeoField.WAYPOINT_DESCRIPTIONS)) assertEquals("Views & wind", wpt.description)
                assertEquals("$format sym", if (keeps(GeoField.WAYPOINT_SYMBOLS)) "Summit" else null, wpt.symbol)
            }
            // A second round trip changes nothing more: "re-imports unchanged".
            assertEquals("$format stable", back, roundTrip(back, format))
        }
    }

    /** Leaves FIT and TCX samples in build/ so outside tools can check them (fitdecode, Garmin's TCX schema). */
    @Test
    fun activityFilesForOutsideChecks() {
        val dir = java.io.File("build/activity-samples").apply { mkdirs() }
        for (format in GeoFormat.ACTIVITY_ONLY) {
            java.io.File(dir, "sample.${format.extension}").outputStream().use { GeoFiles.write(sample, format, it) }
        }
    }

    // --- Files as other apps write them ---

    private fun read(text: String, format: GeoFormat) = GeoFiles.read(ByteArrayInputStream(text.toByteArray()), format)

    @Test
    fun stravaGpxWithHeartRate() {
        val gpx = """<?xml version="1.0" encoding="UTF-8"?>
<gpx creator="StravaGPX" version="1.1" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
 <metadata><time>2026-11-28T15:00:00Z</time></metadata>
 <trk><name>Morning Hike</name><type>hiking</type><trkseg>
  <trkpt lat="40.0206000" lon="-105.2963000"><ele>1702.4</ele><time>2026-11-28T15:00:00Z</time>
   <extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>98</gpxtpx:hr><gpxtpx:cad>52</gpxtpx:cad></gpxtpx:TrackPointExtension></extensions></trkpt>
  <trkpt lat="40.0215000" lon="-105.2971000"><ele>1731.0</ele><time>2026-11-28T15:01:00Z</time></trkpt>
 </trkseg></trk></gpx>"""
        assertEquals(GeoFormat.GPX, GeoFormat.detect(gpx.toByteArray(), "activity.gpx"))
        val t = read(gpx, GeoFormat.GPX).tracks.single()
        assertEquals("Morning Hike", t.name)
        assertEquals(listOf(98, null), t.points.map { it.heartRate })
        assertEquals(t0, t.startTime)
    }

    @Test
    fun allTrailsAndGaiaGpxWithWaypointsAndGpx10() {
        val gpx = """<?xml version="1.0"?>
<gpx version="1.0" creator="Gaia GPS" xmlns="http://www.topografix.com/GPX/1/0">
 <wpt lat="40.0336" lon="-105.3055"><ele>2097</ele><name>Summit</name><desc>Great views</desc><sym>Summit</sym></wpt>
 <rte><name>Sanitas Loop</name><rtept lat="40.02" lon="-105.30"/><rtept lat="40.03" lon="-105.29"/></rte>
 <trk><name>Mount Sanitas Trail</name><trkseg><trkpt lat="40.02" lon="-105.30"><ele>1700</ele></trkpt><trkpt lat="40.03" lon="-105.29"/></trkseg></trk>
</gpx>"""
        val f = read(gpx, GeoFormat.GPX)
        assertEquals("Summit", f.waypoints.single().name)
        assertEquals("Great views", f.waypoints.single().description)
        assertEquals("Sanitas Loop", f.routes.single().name)
        assertTrue(!f.tracks.single().hasTimes)
    }

    @Test
    fun calTopoKmlWithFoldersAndGoogleEarthKmz() {
        val kml = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>Weekend</name>
 <Folder><name>Markers</name><Placemark><name>Camp</name><description>Flat spot</description><Point><coordinates>-105.30,40.03,2000</coordinates></Point></Placemark></Folder>
 <Folder><name>Lines</name><Placemark><name>Day 1</name><LineString><coordinates>
   -105.30,40.02,1700 -105.29,40.03,1800
 </coordinates></LineString></Placemark></Folder>
</Document></kml>"""
        val f = read(kml, GeoFormat.KML)
        assertEquals("Weekend", f.name)
        assertEquals("Camp", f.waypoints.single().name)
        assertEquals(2000.0, f.waypoints.single().point.elevationMeters!!, 1e-9)
        assertEquals(listOf(GeoPoint(40.02, -105.30, 1700.0), GeoPoint(40.03, -105.29, 1800.0)), f.routes.single().points)

        val kmz = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("files/doc.kml")); z.write(kml.toByteArray()); z.closeEntry() }
        }.toByteArray()
        assertEquals(GeoFormat.KMZ, GeoFormat.detect(kmz, "trip.kmz"))
        assertEquals(f, GeoFiles.read(ByteArrayInputStream(kmz), GeoFormat.KMZ))
    }

    @Test
    fun googleEarthGxTrackKeepsTimes() {
        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2"><Document><Placemark><name>Recorded</name>
<gx:Track><when>2026-11-28T15:00:00Z</when><when>2026-11-28T15:01:00Z</when><gx:coord>-105.2963 40.0206 1702</gx:coord><gx:coord>-105.2971 40.0215 1731</gx:coord></gx:Track>
</Placemark></Document></kml>"""
        val t = read(kml, GeoFormat.KML).tracks.single()
        assertEquals(listOf(t0, t0.plusSeconds(60)), t.points.map { it.time })
    }

    @Test
    fun calTopoAndTogeojsonGeoJson() {
        val json = """{"type":"FeatureCollection","features":[
 {"type":"Feature","properties":{"title":"Camp","description":"Flat"},"geometry":{"type":"Point","coordinates":[-105.30,40.03,2000]}},
 {"type":"Feature","properties":{"title":"Plan"},"geometry":{"type":"LineString","coordinates":[[-105.30,40.02],[-105.29,40.03]]}},
 {"type":"Feature","properties":{"name":"Track","coordTimes":["2026-11-28T15:00:00Z","2026-11-28T15:01:00Z"]},
  "geometry":{"type":"LineString","coordinates":[[-105.2963,40.0206,1702],[-105.2971,40.0215,1731]]}},
 {"type":"Feature","properties":{"name":"Area"},"geometry":{"type":"Polygon","coordinates":[[[-105,40],[-104,40],[-104,41],[-105,40]]]}}
]}"""
        assertEquals(GeoFormat.GEOJSON, GeoFormat.detect(json.toByteArray(), "export.json"))
        val f = read(json, GeoFormat.GEOJSON)
        assertEquals("Camp", f.waypoints.single().name)
        assertEquals("Plan", f.routes.single().name)
        assertEquals(t0, f.tracks.single().startTime)
    }

    @Test
    fun garminTcx() {
        val tcx = """<?xml version="1.0" encoding="UTF-8"?>
<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Other"><Id>2026-11-28T15:00:00Z</Id>
<Lap StartTime="2026-11-28T15:00:00Z"><Track>
 <Trackpoint><Time>2026-11-28T15:00:00Z</Time><Position><LatitudeDegrees>40.0206</LatitudeDegrees><LongitudeDegrees>-105.2963</LongitudeDegrees></Position><AltitudeMeters>1702.4</AltitudeMeters><HeartRateBpm><Value>98</Value></HeartRateBpm><Cadence>52</Cadence></Trackpoint>
 <Trackpoint><Time>2026-11-28T15:00:30Z</Time><HeartRateBpm><Value>100</Value></HeartRateBpm></Trackpoint>
 <Trackpoint><Time>2026-11-28T15:01:00Z</Time><Position><LatitudeDegrees>40.0215</LatitudeDegrees><LongitudeDegrees>-105.2971</LongitudeDegrees></Position></Trackpoint>
</Track></Lap></Activity></Activities></TrainingCenterDatabase>"""
        assertEquals(GeoFormat.TCX, GeoFormat.detect(tcx.toByteArray(), "x.tcx"))
        val t = read(tcx, GeoFormat.TCX).tracks.single()
        assertEquals(2, t.points.size) // the point without a position is skipped
        assertEquals(98, t.points[0].heartRate)
        assertEquals(52, t.points[0].cadence)
        assertEquals(1702.4, t.points[0].point.elevationMeters!!, 1e-9)
    }

    /** A FIT activity written field by field: file_id, two records, a timer stop, a compressed-timestamp record. */
    @Test
    fun fitActivity() {
        val body = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        // Definition, local 0 -> record (20): timestamp, lat, lon, enhanced_altitude, heart_rate, cadence.
        body.put(0x40.toByte()).put(0).put(0).putShort(20).put(6)
        listOf(intArrayOf(253, 4, 0x86), intArrayOf(0, 4, 0x85), intArrayOf(1, 4, 0x85), intArrayOf(78, 4, 0x86), intArrayOf(3, 1, 2), intArrayOf(4, 1, 2))
            .forEach { body.put(it[0].toByte()).put(it[1].toByte()).put(it[2].toByte()) }
        // Definition, local 1 -> event (21): timestamp, event, event_type.
        body.put(0x41.toByte()).put(0).put(0).putShort(21).put(3)
        listOf(intArrayOf(253, 4, 0x86), intArrayOf(0, 1, 0), intArrayOf(1, 1, 0)).forEach { body.put(it[0].toByte()).put(it[1].toByte()).put(it[2].toByte()) }
        val fitTime = (t0.epochSecond - Instant.parse("1989-12-31T00:00:00Z").epochSecond).toInt()
        fun semis(deg: Double) = Math.round(deg / (180.0 / 2147483648.0)).toInt()
        fun record(seconds: Int, lat: Double, lon: Double, alt: Double, hr: Int, cad: Int) {
            body.put(0x00).putInt(fitTime + seconds).putInt(semis(lat)).putInt(semis(lon)).putInt(((alt + 500) * 5).toInt()).put(hr.toByte()).put(cad.toByte())
        }
        record(0, 40.0206, -105.2963, 1702.4, 98, 52)
        record(60, 40.0215, -105.2971, 1731.0, 121, 55)
        body.put(0x01).putInt(fitTime + 61).put(0).put(4) // timer stop all
        // A record with a compressed timestamp header (local 0, offset from the last timestamp).
        val compressedOffset = (fitTime + 70) and 0x1F
        body.put((0x80 or compressedOffset).toByte()).putInt(0).putInt(semis(40.0226)).putInt(semis(-105.2938)).putInt(((1790.6 + 500) * 5).toInt()).put(132.toByte()).put(50)
        val data = body.array().copyOf(body.position())
        val header = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).put(14).put(0x20).putShort(2132).putInt(data.size).put(".FIT".toByteArray()).putShort(0)
        val file = header.array() + data + byteArrayOf(0, 0)

        assertEquals(GeoFormat.FIT, GeoFormat.detect(file, "Morning_Hike.fit"))
        val t = GeoFiles.read(ByteArrayInputStream(file), GeoFormat.FIT).tracks.single()
        assertEquals(2, t.segments.size)
        assertEquals(40.0206, t.points[0].point.latitude, 1e-6)
        assertEquals(1702.4, t.points[0].point.elevationMeters!!, 0.2)
        assertEquals(listOf(98, 121, 132), t.points.map { it.heartRate })
        assertEquals(t0, t.points[0].time)
        assertEquals(t0.plusSeconds(70), t.points[2].time)
    }

    @Test
    fun badFilesFailCleanly() {
        assertThrows(GeoFormatException::class.java) { read("<gpx><trk><trkseg></trkseg></trk></gpx>", GeoFormat.GPX) }
        assertThrows(GeoFormatException::class.java) { read("not xml at all", GeoFormat.GPX) }
        assertThrows(GeoFormatException::class.java) { read("""<gpx><wpt lat="95" lon="0"/></gpx>""", GeoFormat.GPX) }
        // XXE: a DOCTYPE is refused outright.
        assertThrows(GeoFormatException::class.java) {
            read("""<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><wpt lat="1" lon="1"><name>&x;</name></wpt></gpx>""", GeoFormat.GPX)
        }
        assertNull(GeoFormat.detect("hello".toByteArray(), "notes.txt"))
    }

    @Test
    fun hikeStatsCsv() {
        val out = ByteArrayOutputStream()
        HikeStatsCsv.write(listOf(HikeStats("Sanitas, \"loop\"", t0, 5000.0, 5400, 6000, 400.0, 400.0)), out, java.time.ZoneOffset.UTC)
        val lines = out.toString(Charsets.UTF_8).trim().split("\r\n")
        assertEquals(2, lines.size)
        assertEquals("\"Sanitas, \"\"loop\"\"\",2026-11-28,15:00,5.00,3.11,1:30:00,1:40:00,400,1312,400,1312,3.33,2.07", lines[1])
    }

    @Test
    fun aMultiDayRouteKeepsItsDaysInGpx() {
        fun day(n: Int) = Track("Day $n", listOf((0..3).map { k -> TrackPoint(com.jamesellette.trailmaster.core.model.GeoPoint((40_000 + n * 10 + k * 2) / 1000.0, -105.3, 2000.0 + k)) }))
        val file = GeoFile(
            "Lost Creek loop",
            tracks = listOf(day(1), day(2)),
            waypoints = listOf(FileWaypoint("Bear Lake camp", com.jamesellette.trailmaster.core.model.GeoPoint(40.016, -105.3), "Night 1", symbol = "Campground")),
            staged = true,
        )
        val back = roundTrip(file, GeoFormat.GPX)
        assertEquals(true, back.staged)
        assertEquals("Lost Creek loop", back.name)
        assertEquals(listOf("Day 1", "Day 2"), back.tracks.map { it.name })
        assertEquals(file.tracks.map { t -> t.points.map { it.point } }, back.tracks.map { t -> t.points.map { it.point } })
        assertEquals("Campground", back.waypoints.single().symbol)
        // An ordinary file isn't taken for one.
        assertEquals(false, roundTrip(file.copy(staged = false), GeoFormat.GPX).staged)
    }
}
