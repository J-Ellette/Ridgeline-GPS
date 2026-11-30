/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.vectormap.PmtilesDirectory
import com.jamesellette.trailmaster.core.data.vectormap.PmtilesEntry
import com.jamesellette.trailmaster.core.data.vectormap.PmtilesHeader
import com.jamesellette.trailmaster.core.data.vectormap.PmtilesReader
import com.jamesellette.trailmaster.core.data.vectormap.PmtilesTileId
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PmtilesReaderTest {
    @Test
    fun tileIdsMatchTheReferenceImplementation() {
        // Values from the official pmtiles Python library.
        val expected = mapOf(
            Triple(0, 0, 0) to 0L, Triple(1, 0, 0) to 1L, Triple(1, 0, 1) to 2L, Triple(1, 1, 1) to 3L,
            Triple(1, 1, 0) to 4L, Triple(2, 0, 0) to 5L, Triple(3, 7, 0) to 84L,
            Triple(12, 850, 1550) to 8_939_687L, Triple(14, 3401, 6200) to 143_035_006L,
        )
        expected.forEach { (zxy, id) -> assertEquals(zxy.toString(), id, PmtilesTileId.of(zxy.first, zxy.second, zxy.third)) }
    }

    @Test
    fun directoryRoundTripsIncludingContiguousOffsets() {
        val entries = listOf(
            PmtilesEntry(tileId = 0, offset = 0, length = 10, runLength = 1),
            PmtilesEntry(tileId = 5, offset = 10, length = 20, runLength = 3), // right after the previous one
            PmtilesEntry(tileId = 100, offset = 500, length = 7, runLength = 0), // a leaf directory
        )
        assertEquals(entries, PmtilesDirectory.decode(PmtilesDirectory.encode(entries)))
    }

    @Test
    fun findUsesRunsAndLeaves() {
        val entries = listOf(PmtilesEntry(5, 0, 10, 3), PmtilesEntry(20, 10, 10, 0))
        assertEquals(5L, PmtilesDirectory.find(entries, 7)!!.tileId) // inside the run 5..7
        assertNull(PmtilesDirectory.find(entries, 8)) // just past it
        assertEquals(20L, PmtilesDirectory.find(entries, 99)!!.tileId) // after a leaf pointer
        assertNull(PmtilesDirectory.find(entries, 2))
    }

    @Test
    fun readsGzippedTilesFromAnArchiveWithALeafDirectory() {
        val tileA = "tile 12/850/1550".toByteArray()
        val tileB = "tile 13/1701/3100".toByteArray()
        val archive = buildArchive(
            mapOf(Triple(12, 850, 1550) to tileA, Triple(13, 1701, 3100) to tileB),
            leafFrom = Triple(13, 0, 0),
        )
        var reads = 0
        val reader = PmtilesReader { offset, length ->
            reads++
            archive.copyOfRange(offset.toInt(), minOf(archive.size, (offset + length).toInt()))
        }
        assertEquals(12, reader.header().minZoom)
        assertArrayEquals(tileA, reader.tile(12, 850, 1550))
        assertArrayEquals(tileB, reader.tile(13, 1701, 3100))
        assertNull(reader.tile(12, 851, 1550))
        assertNull(reader.tile(5, 0, 0)) // outside the archive's zooms
        val before = reads
        reader.tile(13, 1701, 3100)
        assertTrue("leaf directory should be cached", reads == before + 1)
    }

    /** A tiny PMTiles v3 archive: gzip everywhere, tiles at or past [leafFrom] behind one leaf directory. */
    private fun buildArchive(tiles: Map<Triple<Int, Int, Int>, ByteArray>, leafFrom: Triple<Int, Int, Int>): ByteArray {
        val sorted = tiles.entries.map { PmtilesTileId.of(it.key.first, it.key.second, it.key.third) to gzip(it.value) }.sortedBy { it.first }
        val data = ByteArrayOutputStream()
        val entries = sorted.map { (id, bytes) -> PmtilesEntry(id, data.size().toLong(), bytes.size.toLong(), 1).also { data.write(bytes) } }
        val split = PmtilesTileId.of(leafFrom.first, leafFrom.second, leafFrom.third)
        val leaf = gzip(PmtilesDirectory.encode(entries.filter { it.tileId >= split }))
        val rootEntries = entries.filter { it.tileId < split } + PmtilesEntry(split, 0, leaf.size.toLong(), 0)
        val root = gzip(PmtilesDirectory.encode(rootEntries))

        val rootOffset = PmtilesHeader.LENGTH.toLong()
        val leafOffset = rootOffset + root.size
        val dataOffset = leafOffset + leaf.size
        val header = ByteBuffer.allocate(PmtilesHeader.LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()).put(3)
        header.putLong(rootOffset).putLong(root.size.toLong())
        header.putLong(0).putLong(0) // metadata
        header.putLong(leafOffset).putLong(leaf.size.toLong())
        header.putLong(dataOffset).putLong(data.size().toLong())
        header.putLong(tiles.size.toLong()).putLong(tiles.size.toLong()).putLong(tiles.size.toLong())
        header.put(1).put(PmtilesReader.COMPRESSION_GZIP.toByte()).put(PmtilesReader.COMPRESSION_GZIP.toByte())
        header.put(PmtilesHeader.TILE_TYPE_MVT.toByte()).put(12).put(13)
        return header.array() + root + leaf + data.toByteArray()
    }

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

}
