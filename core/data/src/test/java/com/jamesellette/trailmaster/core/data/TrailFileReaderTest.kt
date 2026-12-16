/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.trails.DefaultTrailRegionRepository
import com.jamesellette.trailmaster.core.data.trails.TrailFileException
import com.jamesellette.trailmaster.core.data.trails.TrailFileReader
import com.jamesellette.trailmaster.core.database.asModel
import com.jamesellette.trailmaster.core.database.entity.TrailRegionEntity
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.TrailManifest
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import com.jamesellette.trailmaster.core.model.TrailRegionState
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.VerificationStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailFileReaderTest {
    private val now = Instant.parse("2026-12-01T00:00:00Z")
    private val region = TrailRegionFile("CO", "Colorado", "2026-12-01", "trails/2026-12-01/CO.ndjson.gz", 0, "", 2, BoundingBox(37.0, -109.1, 41.0, -102.0))

    private fun header(count: Int = 2, region: String = "CO", formatVersion: Int = 1) =
        """{"format":"ridgeline-trails","format_version":$formatVersion,"region":"$region","name":"Colorado","version":"2026-12-01","count":$count}"""

    // As tools/mapbuild/trails.py writes them (Mount Sanitas Trail, trimmed).
    private val sanitas =
        """{"id":"w73591190","name":"Mount Sanitas Trail","description":"","length_m":1931.5,"ascent_m":393.4,"descent_m":0.0,""" +
            """"shape":"POINT_TO_POINT","difficulty":"MODERATE","land_manager":"LOCAL_PARK","verification":"VERIFIED",""" +
            """"start":[40.020607,-105.296279],"bounds":[40.020607,-105.296279,40.0226,-105.2938],""" +
            """"geometry":"}ftikAlxwygEad@uhAovAgpA _luikAvnuygEvj@wcA","long_distance":false,"dogs":null,"permit":null,""" +
            """"updated":"2026-12-01T01:00:00Z","ref":null,"agency_match":1.0,"sources":["osm","usgs-ndt"]}"""
    private val future =
        """{"id":"r42","name":"A new kind of trail","length_m":100,"ascent_m":1,"descent_m":1,"shape":"FIGURE_EIGHT",""" +
            """"difficulty":"EXTREME","land_manager":"TRIBAL","verification":"AUDITED","start":[40,-105],"bounds":[40,-105,40.1,-104.9],""" +
            """"geometry":"__lhkA~buggE_ibE_ibE","long_distance":true,"dogs":false}"""

    private fun gz(vararg lines: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).bufferedWriter().use { w -> lines.forEach { w.write(it); w.write("\n") } }
        return bytes.toByteArray()
    }

    private fun contents(vararg lines: String) = TrailFileReader.read(ByteArrayInputStream(gz(*lines)), region, now)
    private fun read(vararg lines: String) = contents(*lines).trails

    @Test
    fun readsTrailsWithBranchesUnknownsAndNewerValues() {
        val trails = read(header(), sanitas, future)
        val s = trails[0]
        assertEquals("Mount Sanitas Trail", s.name)
        assertEquals(1931.5, s.lengthMeters, 0.0)
        assertEquals(TrailShape.POINT_TO_POINT, s.shape)
        assertEquals(LandManager.LOCAL_PARK, s.landManager)
        assertEquals(VerificationStatus.VERIFIED, s.verificationStatus)
        assertEquals(40.020607, s.startLat, 0.0)
        assertTrue(s.geometryPolyline.contains(' ')) // main line plus a branch
        assertNull(s.dogsAllowed)
        assertNull(s.permitRequired)
        assertEquals(Instant.parse("2026-12-01T01:00:00Z"), s.updatedAt)

        // Values from a newer pipeline fall back to the safest meaning; missing fields to unknown.
        val f = trails[1]
        assertEquals(TrailShape.POINT_TO_POINT, f.shape)
        assertEquals(Difficulty.MODERATE, f.difficulty)
        assertEquals(LandManager.UNKNOWN, f.landManager)
        assertEquals(VerificationStatus.UNVERIFIED, f.verificationStatus)
        assertEquals(false, f.dogsAllowed)
        assertNull(f.permitRequired)
        assertEquals(now, f.updatedAt)
    }

    @Test
    fun debugCatalogFindsDenverAndSeattleAndDefersToNewFiles() {
        org.junit.Assume.assumeTrue(javaClass.getResource("/d07.tsv") != null)
        fun fixture(id: String, start: String) = sanitas.replace("w73591190", id)
            .replace("40.020607,-105.296279", start).replace("40.0226,-105.2938", start)
        val denver = fixture("w31653593", "39.740777,-104.998821")
        val seattle = fixture("w284558567", "47.647868,-122.300498")
        val (creek, lane) = read(header(), denver, seattle)
        assertEquals("Bus 49", creek.asModel().transitRoutes)
        assertEquals(88, creek.asModel().transitMeters)
        assertTrue(lane.asModel().transitRoutes.orEmpty().contains("Light rail 1 Line"))
        val alaska = fixture("w519404657", "61.204626,-149.900016")
        val hawaii = fixture("w442173831", "21.314204,-157.829044")
        val (lagoon, arboretum) = read(header(), alaska, hawaii)
        assertEquals("Bus 35", lagoon.asModel().transitRoutes)
        assertEquals(352, arboretum.asModel().transitMeters)
        val newer = header().dropLast(1) + ""","transit":true}"""
        assertNull(read(newer, denver, seattle).first().asModel().transitRoutes)
    }

    @Test
    fun readsOnlyCompleteTransitMatches() {
        val linked = sanitas.replace(""""agency_match":1.0""", """"transit":{"routes":"Bus 204","meters":800},"agency_match":1.0""")
        val odd = future.replace(""""dogs":false""", """"dogs":false,"transit":{"routes":"Train A","meters":801}""")
        val (s, f) = read(header(), linked, odd)
        assertEquals("Bus 204", s.asModel().transitRoutes)
        assertEquals(800, s.asModel().transitMeters)
        assertNull(f.asModel().transitRoutes)
    }

    @Test
    fun readsATrailsWikipediaSummaryWhenThereIsOne() {
        // Session D06; older files have none, and a malformed one is left out rather than failing the trail.
        val linked = sanitas.replace(""""agency_match":1.0""", """"wikipedia":{"title":"Mount Sanitas","summary":"Mount Sanitas is a mountain in Boulder."},"agency_match":1.0""")
        val odd = future.replace(""""dogs":false""", """"dogs":false,"wikipedia":"Mount Sanitas"""")
        val (s, f) = read(header(), linked, odd)
        assertEquals("Mount Sanitas", s.asModel().wikipedia?.title)
        assertEquals("Mount Sanitas is a mountain in Boulder.", s.asModel().wikipedia?.text)
        assertNull(f.asModel().wikipedia)
        assertNull(read(header(), sanitas, future)[0].asModel().wikipedia)
    }

    @Test
    fun rejectsTheWrongRegionACountMismatchAndANewerFormat() {
        assertThrows(TrailFileException::class.java) { read(header(region = "UT"), sanitas, future) }
        assertThrows(TrailFileException::class.java) { read(header(count = 3), sanitas, future) }
        val newer = assertThrows(TrailFileException::class.java) { read(header(formatVersion = 3), sanitas, future) }
        assertTrue(newer.message!!.contains("newer version of the app"))
    }

    @Test
    fun rejectsABadTrailOrADuplicate() {
        assertThrows(TrailFileException::class.java) { read(header(), sanitas, sanitas) }
        assertThrows(TrailFileException::class.java) { read(header(), sanitas, sanitas.replace("\"length_m\":1931.5", "\"length_m\":-1")) }
        assertThrows(TrailFileException::class.java) { read(header(), sanitas, future.replace("__lhkA~buggE_ibE_ibE", "_gayjA")) }
        assertThrows(TrailFileException::class.java) { read(header(), sanitas, "{not json") }
    }

    // As trails.py writes them: the species list in the header, indices on each trail.
    private val speciesHeader = header().dropLast(1) +
        ""","species":[["Odocoileus hemionus","Mule deer","MAMMAL"],["Castilleja miniata","Giant red paintbrush","PLANT"],""" +
        """["Unlisted species",null,"SOMETHING_NEW"]]}"""

    @Test
    fun readsSpeciesNearEachTrail() {
        val withSpecies = sanitas.dropLast(1) + ""","species":[[1,12,96],[0,4,4095]]}"""
        val c = contents(speciesHeader, withSpecies, future)
        assertEquals(2, c.trailSpecies.size)
        val paintbrush = c.trailSpecies.first { it.scientificName == "Castilleja miniata" }
        assertEquals("w73591190", paintbrush.trailId)
        assertEquals(12, paintbrush.observations)
        assertEquals(96, paintbrush.monthBits) // June and July
        // Only species some trail lists are kept.
        assertEquals(setOf("Odocoileus hemionus", "Castilleja miniata"), c.species.map { it.scientificName }.toSet())
        assertEquals("PLANT", c.species.first { it.scientificName == "Castilleja miniata" }.group)
        // Files without wildlife still read.
        assertTrue(contents(header(), sanitas, future).species.isEmpty())
    }

    @Test
    fun rejectsBadSpeciesEntries() {
        fun withSpecies(entries: String) = sanitas.dropLast(1) + ",\"species\":$entries}"
        assertThrows(TrailFileException::class.java) { contents(speciesHeader, withSpecies("[[7,1,1]]"), future) }
        assertThrows(TrailFileException::class.java) { contents(speciesHeader, withSpecies("[[0,0,1]]"), future) }
        assertThrows(TrailFileException::class.java) { contents(speciesHeader, withSpecies("[[0,1,4096]]"), future) }
        assertThrows(TrailFileException::class.java) { contents(speciesHeader, withSpecies("[[0,1,1],[0,2,1]]"), future) }
    }

    @Test
    fun verifyChecksSizeAndChecksum() {
        val bytes = gz(header(1), sanitas)
        val file = File.createTempFile("trails", ".gz").apply { writeBytes(bytes); deleteOnExit() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        TrailFileReader.verify(file, region.copy(bytes = bytes.size.toLong(), sha256 = sha))
        assertThrows(TrailFileException::class.java) { TrailFileReader.verify(file, region.copy(bytes = bytes.size + 1L, sha256 = sha)) }
        assertThrows(TrailFileException::class.java) { TrailFileReader.verify(file, region.copy(bytes = bytes.size.toLong(), sha256 = "00$sha".take(64))) }
    }

    @Test
    fun readsTheManifest() {
        val manifest = TrailFileReader.manifest(
            """{"format":"ridgeline-trails","format_version":1,"version":"2026-12-01","regions":[
              {"code":"CO","name":"Colorado","version":"2026-12-01","path":"trails/2026-12-01/CO.ndjson.gz","bytes":3000000,
               "sha256":"ab","count":8769,"bounds":[36.9925,-109.0602,41.0034,-102.0415]}],"license":"ODbL-1.0"}""",
        )
        assertEquals("2026-12-01", manifest.version)
        assertEquals("trails/2026-12-01/CO.ndjson.gz", manifest.regions.single().path)
        assertEquals(8769, manifest.regions.single().trailCount)
    }

    @Test
    fun mergeShowsAvailableInstalledAndUpdates() {
        val manifest = TrailManifest("v2", listOf(region.copy(version = "v2"), region.copy(code = "UT", name = "Utah", version = "v2")))
        val installed = listOf(
            TrailRegionEntity("CO", "Colorado", "v1", 10, 1, now),
            TrailRegionEntity("WY", "Wyoming", "v1", 5, 1, now), // no longer on the host: still listed
        )
        val regions = DefaultTrailRegionRepository.merge(manifest, installed, emptyMap()).associateBy { it.code }
        assertTrue(regions.getValue("CO").updateAvailable)
        assertEquals(TrailRegionState.INSTALLED, regions.getValue("CO").state)
        assertEquals(TrailRegionState.AVAILABLE, regions.getValue("UT").state)
        assertFalse(regions.getValue("UT").isInstalled)
        assertEquals(TrailRegionState.INSTALLED, regions.getValue("WY").state)
        assertFalse(regions.getValue("WY").updateAvailable)
    }

    @Test
    fun readsPoisAfterTheTrails() {
        val spring = """{"poi":"n42","category":"SPRING","name":"Bear Spring","lat":40.01,"lon":-105.29,"ele_m":2100.5,"details":{"seasonal":"summer","fee":"no"}}"""
        val future = """{"poi":"n43","category":"HOT_SPRING","name":"New kind","lat":40.0,"lon":-105.0,"ele_m":null,"details":{}}"""
        val header2 = header(count = 1, formatVersion = 2).replace("\"count\":1", "\"count\":1,\"poi_count\":2")
        val contents = contents(header2, sanitas, spring, future)
        assertEquals(1, contents.trails.size)
        // A category from a newer pipeline is skipped, not guessed.
        val poi = contents.pois.single()
        assertEquals("Bear Spring", poi.name)
        assertEquals(com.jamesellette.trailmaster.core.model.PoiCategory.SPRING, poi.category)
        assertEquals("CO", poi.regionCode)
        assertEquals(2100.5, poi.elevationMeters!!, 1e-9)
        assertEquals(mapOf("seasonal" to "summer", "fee" to "no"), com.jamesellette.trailmaster.core.database.decodeDetails(poi.details))
        assertThrows(TrailFileException::class.java) { contents(header2, sanitas, spring) }
    }

    @Test
    fun readsGnisPlacesAndOtherNames() {
        // Session D02: a USGS GNIS waterfall OSM lacks, with its source and the names it also goes by.
        val falls = """{"poi":"g178133","category":"WATERFALL","name":"Ouzel Falls","lat":40.198,"lon":-105.583,"ele_m":2865.0,"details":{"data_source":"USGS GNIS","gnis_id":"178133"},"alt_names":["Ouzel Fall"," ",7]}"""
        val header2 = header(count = 1, formatVersion = 2).replace("\"count\":1", "\"count\":1,\"poi_count\":1")
        val poi = contents(header2, sanitas, falls).pois.single().asModel()
        assertEquals(com.jamesellette.trailmaster.core.model.PoiCategory.WATERFALL, poi.category)
        assertTrue(poi.fromGnis)
        assertEquals(listOf("Ouzel Fall"), poi.altNames)
    }
}
