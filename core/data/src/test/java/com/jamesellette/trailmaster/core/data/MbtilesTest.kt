/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.usermaps.Mbtiles
import com.jamesellette.trailmaster.core.data.usermaps.TileFormat
import com.jamesellette.trailmaster.core.data.usermaps.UserMapException
import com.jamesellette.trailmaster.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MbtilesTest {
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    private val webp = "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)
    private val gzip = byteArrayOf(0x1F, 0x8B.toByte(), 8, 0)

    @Test
    fun recognisesSqliteFiles() {
        assertTrue(Mbtiles.isSqlite("SQLite format 3\u0000rest".toByteArray(Charsets.US_ASCII)))
        assertFalse(Mbtiles.isSqlite("<?xml version".toByteArray()))
        assertFalse(Mbtiles.isSqlite(ByteArray(3)))
    }

    @Test
    fun tileRowsCountFromTheSouth() {
        assertEquals(0, Mbtiles.tmsRow(0, 0))
        assertEquals(7, Mbtiles.tmsRow(3, 0))
        assertEquals(0, Mbtiles.tmsRow(3, 7))
        assertEquals((1 shl 14) - 1 - 6200, Mbtiles.tmsRow(14, 6200))
    }

    @Test
    fun tileFormatComesFromTheTilesBeforeTheMetadata() {
        assertEquals(TileFormat.PNG, Mbtiles.formatOf("jpg", png))
        assertEquals(TileFormat.JPEG, Mbtiles.formatOf(null, jpeg))
        assertEquals(TileFormat.WEBP, Mbtiles.formatOf("png", webp))
        assertEquals(TileFormat.JPEG, Mbtiles.formatOf("jpeg", ByteArray(4)))
    }

    @Test
    fun vectorFilesAreTurnedAwayWithAReason() {
        for ((declared, sample) in listOf("pbf" to ByteArray(4), null to gzip, "mvt" to ByteArray(4))) {
            try {
                Mbtiles.formatOf(declared, sample)
                fail("accepted $declared")
            } catch (e: UserMapException) {
                assertTrue(e.message!!.contains("vector"))
            }
        }
    }

    @Test
    fun infoReadsTheMetadataAndClampsZoomsToTheTiles() {
        val info = Mbtiles.info(
            mapOf(
                "name" to "Boulder topo", "format" to "png", "minzoom" to "8", "maxzoom" to "18",
                "bounds" to "-105.4,39.9,-105.2,40.1", "attribution" to "<a href=\"x\">USGS</a>", "type" to "overlay",
            ),
            zooms = 10..15,
            sample = png,
            fallbackName = "file",
        )
        assertEquals("Boulder topo", info.name)
        assertEquals(10, info.minZoom)
        assertEquals(15, info.maxZoom)
        assertEquals(BoundingBox(39.9, -105.4, 40.1, -105.2), info.bounds)
        assertEquals("USGS", info.attribution)
        assertTrue(info.overlay)
        assertEquals(12, Mbtiles.previewZoom(info))
    }

    @Test
    fun missingMetadataFallsBack() {
        val info = Mbtiles.info(emptyMap(), zooms = 12..12, sample = jpeg, fallbackName = "trip")
        assertEquals("trip", info.name)
        assertEquals(12, info.minZoom)
        assertNull(info.bounds)
        assertFalse(info.overlay)
        assertEquals(12, Mbtiles.previewZoom(info))
    }

    @Test(expected = UserMapException::class)
    fun aFileWithNoTilesIsRefused() {
        Mbtiles.info(mapOf("format" to "png"), zooms = null, sample = null, fallbackName = "x")
    }

    @Test
    fun badBoundsAreIgnored() {
        assertNull(Mbtiles.info(mapOf("bounds" to "1,2,3"), 1..2, png, "x").bounds)
        assertNull(Mbtiles.info(mapOf("bounds" to "10,50,5,40"), 1..2, png, "x").bounds)
    }
}
