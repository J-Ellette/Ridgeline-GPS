/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import com.jamesellette.trailmaster.core.data.usermaps.geopdf.ByteArraySource
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.Datum
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.Ellipsoid
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.FileSource
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdf
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfException
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.Nad27
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.PdfDocument
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.PdfName
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.PdfString
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.Projection
import com.jamesellette.trailmaster.core.data.usermaps.geopdf.Pt
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

class GeoPdfTest {
    // Reference values from PROJ 9 (pyproj 3.8).
    private val a = 39.3822 to -105.13632
    private val b = 37.19165 to -104.61215

    private fun check(p: Projection, point: Pair<Double, Double>, x: Double, y: Double, tol: Double = 0.01) {
        val r = p.forward(point.first, point.second)
        assertEquals("x", x, r[0], tol)
        assertEquals("y", y, r[1], tol)
        val back = p.inverse(r[0], r[1])
        assertNotNull(back)
        assertEquals(point.first, back!![0], 1e-8)
        assertEquals(point.second, back[1], 1e-8)
    }

    @Test
    fun transverseMercatorMatchesProj() {
        val utm = Projection.fromEpsg(26913)
        check(utm, a, 488259.5784, 4359199.9841)
        check(utm, b, 534422.6343, 4116203.4999)
    }

    @Test
    fun conicsMatchProj() {
        val albers = Projection.Albers(Ellipsoid.GRS80, Datum.NAD83, "", 37.74275580080033, 39.09499120980033, 40.0, -105.7397494479252, 0.0, 0.0)
        check(albers, a, 51993.9281, -68410.7552)
        check(albers, b, 100130.2128, -311125.4802)
        val eqdc = Projection.EquidistantConic(Ellipsoid.GRS80, Datum.NAD83, "", 37.81922658466863, 39.02451463066862, 40.0, -105.620021179, 0.0, 0.0)
        check(eqdc, a, 41678.3103, -68484.2055, tol = 0.05)
        check(eqdc, b, 89500.2942, -311259.6562, tol = 0.05)
        val lcc = Projection.LambertConformalConic(Ellipsoid.GRS80, Datum.NAD83, "", 33.0, 45.0, 39.0, -96.0, 1.0, 0.0, 0.0)
        check(lcc, a, -781564.9353, 81521.6685)
        check(lcc, b, -759750.6570, -163637.7145)
        val lcc1 = Projection.LambertConformalConic(Ellipsoid.GRS80, Datum.NAD83, "", 40.0, 40.0, 40.0, -105.0, 0.9999, 200000.0, 100000.0)
        check(lcc1, a, 188255.3836, 31420.9857)
        check(lcc1, b, 234473.4671, -211765.7843)
    }

    @Test
    fun cylindricalMatchProj() {
        check(Projection.Mercator(Ellipsoid.WGS84, Datum.WGS84, "", 0.0, 1.0, 0.0, 0.0, sphere = false), a, -11703721.6063, 4749451.6113)
        check(Projection.fromEpsg(3857), a, -11703721.6063, 4776567.2520)
        check(Projection.fromEpsg(3857), b, -11645371.2688, 4465854.0992)
        check(Projection.EquidistantCylindrical(Ellipsoid.WGS84, Datum.WGS84, "", 0.0, 0.0, 0.0, 0.0, ellipsoidal = true), a, -11703721.6063, 4360935.4967, tol = 0.05)
    }

    @Test
    fun readsWktAsEsriWritesIt() {
        val utm = Projection.fromWkt(FSTOPO_WKT)
        assertTrue(utm is Projection.TransverseMercator)
        assertEquals(Datum.NAD83, utm.datum)
        check(utm, a, 488259.5784, 4359199.9841)
        val eqdc = Projection.fromWkt(PIKE_WKT)
        assertTrue(eqdc is Projection.EquidistantConic)
        check(eqdc, a, 41678.3103, -68484.2055, tol = 0.05)
        val web = Projection.fromWkt(WEB_WKT)
        check(web, a, -11703721.6063, 4776567.2520)
        val nad27 = Projection.fromWkt(FSTOPO_WKT.replace("North_American_1983", "North_American_1927").replace("GRS_1980\",6378137.0,298.257222101", "Clarke_1866\",6378206.4,294.9786982"))
        assertEquals(Datum.NAD27, nad27.datum)
        try {
            Projection.fromWkt(FSTOPO_WKT.replace("Transverse_Mercator", "Polyconic"))
            fail()
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("Polyconic"))
        }
    }

    @Test
    fun shiftsNad27WithinTenMetres() {
        // PROJ with the NADCON grids: (39.3, -105.1) NAD27 is (39.2999844, -105.1005697) WGS84.
        val w = Nad27.toWgs84(39.3, -105.1)
        assertTrue(dist(w, doubleArrayOf(39.29998440309342, -105.10056972610475)) < 10)
        val e = Nad27.toWgs84(35.5, -81.0)
        assertTrue(dist(e, doubleArrayOf(35.50009982373083, -80.99981121739211)) < 10)
        val back = Nad27.fromWgs84(w[0], w[1])
        assertTrue(dist(back, doubleArrayOf(39.3, -105.1)) < 0.5)
    }

    @Test
    fun readsStringsNamesAndEscapes() {
        val doc = PdfDocument(ByteArraySource(Builder().apply {
            add("<< /Type /Catalog /Pages 2 0 R /Odd /A#20B /S (a\\(b\\)\\101\\\n c) /H <48 65 6C 6C 6F> >>")
            add("<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 100 200] >>")
            add("<< /Type /Page /Parent 2 0 R >>")
        }.classic()))
        val root = doc.dict(PdfRefOf(1))!!
        assertEquals(PdfName("A B"), root["Odd"])
        assertEquals("a(b)A c", (root["S"] as PdfString).text())
        assertEquals("Hello", (root["H"] as PdfString).text())
        // PDFDocEncoding: 0x85 is an en dash (the Pike and San Isabel map's Author has one), not a control character.
        assertEquals("A\u2013B\u2122", PdfString(byteArrayOf(0x41, 0x85.toByte(), 0x42, 0x92.toByte())).text())
        val pages = doc.pages()
        assertEquals(1, pages.size)
        // MediaBox comes from the parent.
        assertEquals(listOf(0.0, 0.0, 100.0, 200.0), pages[0]["MediaBox"])
    }

    @Test
    fun readsIsoViewportFromClassicFile() {
        val map = GeoPdf.read(PdfDocument(ByteArraySource(fstopoLike().classic())))
        checkFstopo(map)
    }

    @Test
    fun readsIsoViewportFromCompressedFile() {
        // Cross-reference stream with a PNG predictor, objects in an object stream: as US Topo is written.
        val map = GeoPdf.read(PdfDocument(ByteArraySource(fstopoLike().compressed())))
        checkFstopo(map)
    }

    @Test
    fun rebuildsADamagedCrossReferenceTable() {
        val bytes = fstopoLike().classic()
        val text = String(bytes, Charsets.ISO_8859_1)
        val broken = text.replace(Regex("startxref\\s+\\d+"), "startxref\n999999").toByteArray(Charsets.ISO_8859_1)
        checkFstopo(GeoPdf.read(PdfDocument(ByteArraySource(broken))))
    }

    private fun checkFstopo(map: com.jamesellette.trailmaster.core.data.usermaps.geopdf.GeoPdfMap) {
        assertEquals("FSTopo Devils Head", map.title)
        // Cropped to the 7.5-minute quad: 39.25-39.375 N, 105.125-105.0 W.
        assertEquals(39.25, map.bounds.south, 1e-4)
        assertEquals(39.375, map.bounds.north, 1e-4)
        assertEquals(-105.125, map.bounds.west, 1e-4)
        assertEquals(-105.0, map.bounds.east, 1e-4)
        assertTrue("residual ${map.residualMeters}", map.residualMeters < 3)
        assertEquals(24000.0, map.scale.toDouble(), 600.0)
        // A corner control point lands on its page position. GPTS (39.3822, -105.13632) is LPTS (0, 1):
        // the viewport's top-left, (32.6592, 1944) in PDF space, which is (32.6592, 2016 - 1944) drawn.
        val p = map.toPage(39.3822, -105.13632)
        assertEquals(32.6592, p.x, 0.5)
        assertEquals(72.0, p.y, 0.5)
        val ll = map.toLatLon(Pt(p.x, p.y))!!
        assertEquals(39.3822, ll[0], 1e-6)
    }

    @Test
    fun readsAViewportWrittenTopLeftFirst() {
        // US Topo's Devils Head: the BBox is written top-left then bottom-right, and the control points are
        // measured from its first corner, so LPTS (0, 0) is the top-left. Its 7.5-minute neatline,
        // 39.375 N 105.125 W, is printed at about (45.4, 105.9) on the page as drawn.
        val doc = PdfDocument(ByteArraySource(Builder().apply {
            add("<< /Type /Catalog /Pages 2 0 R >>")
            add("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
            add(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 1728 2088] /VP [ << /Type /Viewport /BBox [5.39988 2088 1713.56032 60.29374] " +
                    "/Measure << /Type /Measure /Subtype /GEO /Bounds [0 1.00062 -0.00084 0 1 -0.00062 1.00084 1] " +
                    "/GPTS [39.23338 -105.14634 39.38816 -105.14666 39.38825 -104.97859 39.23347 -104.97864] " +
                    "/LPTS [0 1.00062 -0.00084 0 1 -0.00062 1.00084 1] /GCS << /Type /PROJCS /WKT (${pdfEscape(FSTOPO_WKT)}) >> >> >> ] >>",
            )
        }.classic()))
        val map = GeoPdf.read(doc)
        // North is up: the north-west corner is above and left of the south-east one.
        val nw = map.toPage(39.375, -105.125)
        val se = map.toPage(39.25, -105.0)
        assertTrue(nw.y < se.y && nw.x < se.x)
        // The quad corner, from the control points: 39.375 is (39.375 - 39.23338) / (39.38816 - 39.23338) of the
        // way up a viewport 2027.7 points tall, whose top is at 0 when drawn.
        val v = (39.38816 - 39.375) / (39.38816 - 39.23338) * (2088 - 60.29374)
        assertEquals(v, nw.y, 3.0)
        assertEquals(39.375, map.bounds.north, 1e-4)
    }

    @Test
    fun readsOgcLgiDict() {
        // A UTM 13N map: 1 point = 10 m, the page's origin at (480000, 4340000).
        val doc = PdfDocument(ByteArraySource(Builder().apply {
            add("<< /Type /Catalog /Pages 2 0 R >>")
            add("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
            add(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 2000 2500] /LGIDict << /Type /LGIDict /Version (2.1) " +
                    "/CTM [(10) (0) (0) (10) (480000) (4340000)] /Neatline [(100) (100) (1900) (100) (1900) (2400) (100) (2400)] " +
                    "/Projection << /Type /Projection /ProjectionType (UT) /Datum (NAR) /Zone 13 /Hemisphere (N) >> >> >>",
            )
        }.classic()))
        val map = GeoPdf.read(doc)
        assertEquals("UTM zone 13N", map.projection.label)
        val utm = Projection.fromEpsg(26913)
        val q = utm.forward(39.3, -105.1)
        val p = map.toPage(39.3, -105.1)
        assertEquals((q[0] - 480000) / 10, p.x, 0.01)
        assertEquals(2500 - (q[1] - 4340000) / 10, p.y, 0.01)
        assertEquals(10.0, map.metersPerPoint, 0.1)
    }

    @Test
    fun refusesAPlainPdf() {
        val doc = PdfDocument(ByteArraySource(Builder().apply {
            add("<< /Type /Catalog /Pages 2 0 R >>")
            add("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
            add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>")
        }.classic()))
        try {
            GeoPdf.read(doc)
            fail()
        } catch (e: GeoPdfException) {
            assertEquals(GeoPdfException.Reason.NOT_GEOREFERENCED, e.reason)
        }
    }

    @Test
    fun namesAProjectionItCantRead() {
        val doc = PdfDocument(ByteArraySource(fstopoLike(wkt = FSTOPO_WKT.replace("Transverse_Mercator", "Polyconic")).classic()))
        try {
            GeoPdf.read(doc)
            fail()
        } catch (e: GeoPdfException) {
            assertEquals(GeoPdfException.Reason.UNKNOWN_PROJECTION, e.reason)
            assertEquals("Polyconic", e.detail)
        }
    }

    /** The real files, when GEOPDF_SAMPLES names a folder of them (they're too big for the repo). */
    @Test
    fun readsRealSamples() {
        val dir = System.getenv("GEOPDF_SAMPLES")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        dir!!.listFiles { f -> f.extension.equals("pdf", true) }!!.sorted().forEach { f ->
            PdfDocument(FileSource(f)).use { doc ->
                val map = GeoPdf.read(doc)
                println(
                    "${f.name}: '${map.title}' page ${map.pageIndex} ${map.pageWidth.toInt()}x${map.pageHeight.toInt()} ${map.projection.label} " +
                        "1:${map.scale} residual ${"%.2f".format(map.residualMeters)} m bounds ${map.bounds} frame ${map.frame.size} points",
                )
            }
        }
    }

    private fun dist(p: DoubleArray, q: DoubleArray): Double {
        val dy = (p[0] - q[0]) * 111_132
        val dx = (p[1] - q[1]) * 111_320 * Math.cos(Math.toRadians(p[0]))
        return Math.hypot(dx, dy)
    }

    @Suppress("FunctionName")
    private fun PdfRefOf(n: Int) = com.jamesellette.trailmaster.core.data.usermaps.geopdf.PdfRef(n, 0)

    /** A page like FSTopo's Devils Head: its real viewport, measure and control points. */
    private fun fstopoLike(wkt: String = FSTOPO_WKT) = Builder().apply {
        add("<< /Type /Catalog /Pages 2 0 R >>")
        add("<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        add(
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 1584 2016] /VP [ << /Type /Viewport /BBox [32.6592 97.2756 1533.341621363 1944] /Measure 5 0 R >> " +
                "<< /Type /Viewport /BBox [1035.4428 21.114 1125.634797215 111.079685897] /Measure << /Type /Measure /Subtype /GEO " +
                "/GPTS [39.1124 -105.26259 39.51262 -105.26259 39.51262 -104.86243 39.1124 -104.86243] /LPTS [0 0 0 1 1 1 1 0] >> >> ] >>",
        )
        add("<< /Title (FSTopo Devils Head) >>")
        add(
            "<< /Type /Measure /Subtype /GEO /Bounds [0 1 0 0 1 0 1 1] /GCS << /Type /PROJCS /WKT (${pdfEscape(wkt)}) >> " +
                "/GPTS [39.3822 -105.13632 39.24131 -105.13617 39.24131 -104.98894 39.3822 -104.98879] /LPTS [0 1 0 0 1 0 1 1] >>",
        )
        info = 4
    }

    /** Writes the WKT the way FSTopo does: escaped brackets and a line break in the middle. */
    private fun pdfEscape(s: String): String {
        val e = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
        val mid = e.length / 2
        return e.substring(0, mid) + "\\\r\n" + e.substring(mid)
    }

    /** Builds small PDFs, as a classic file or a compressed (PDF 1.5) one. */
    private class Builder {
        val objects = ArrayList<String>()
        var info: Int? = null
        fun add(body: String) { objects.add(body) }

        fun classic(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("%PDF-1.4\n%âã\n".toByteArray(Charsets.ISO_8859_1))
            val offsets = objects.mapIndexed { i, body ->
                val at = out.size()
                out.write("${i + 1} 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
                at
            }
            val xref = out.size()
            val sb = StringBuilder("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
            offsets.forEach { sb.append("%010d 00000 n \n".format(it)) }
            sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R${info?.let { " /Info $it 0 R" } ?: ""} >>\nstartxref\n$xref\n%%EOF\n")
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            return out.toByteArray()
        }

        fun compressed(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("%PDF-1.6\n%âã\n".toByteArray(Charsets.ISO_8859_1))
            // Objects 1..n in object stream n+1; the cross-reference stream is n+2.
            val n = objects.size
            val header = StringBuilder()
            val body = StringBuilder()
            objects.forEachIndexed { i, o ->
                header.append("${i + 1} ${body.length} ")
                body.append(o).append('\n')
            }
            val first = header.length
            val objStm = deflate((header.toString() + body).toByteArray(Charsets.ISO_8859_1))
            val stmAt = out.size()
            out.write("${n + 1} 0 obj\n<< /Type /ObjStm /N $n /First $first /Filter /FlateDecode /Length ${objStm.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            out.write(objStm)
            out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            val xrefAt = out.size()
            // Rows: type (1 byte), field 2 (4 bytes), field 3 (1 byte), with a PNG Up predictor.
            val rows = ArrayList<ByteArray>()
            rows.add(byteArrayOf(0, 0, 0, 0, 0, 0xFF.toByte()))
            for (i in 0 until n) rows.add(byteArrayOf(2, 0, 0, 0, (n + 1).toByte(), i.toByte()))
            rows.add(byteArrayOf(1, (stmAt ushr 24).toByte(), (stmAt ushr 16).toByte(), (stmAt ushr 8).toByte(), stmAt.toByte(), 0))
            rows.add(byteArrayOf(1, (xrefAt ushr 24).toByte(), (xrefAt ushr 16).toByte(), (xrefAt ushr 8).toByte(), xrefAt.toByte(), 0))
            val raw = ByteArrayOutputStream()
            var prev = ByteArray(6)
            rows.forEach { r ->
                raw.write(2)
                raw.write(ByteArray(6) { k -> (r[k] - prev[k]).toByte() })
                prev = r
            }
            val xs = deflate(raw.toByteArray())
            out.write(
                ("${n + 2} 0 obj\n<< /Type /XRef /Size ${n + 3} /W [1 4 1] /Root 1 0 R${info?.let { " /Info $it 0 R" } ?: ""} " +
                    "/Filter /FlateDecode /DecodeParms << /Columns 6 /Predictor 12 >> /Length ${xs.size} >>\nstream\r\n").toByteArray(Charsets.ISO_8859_1),
            )
            out.write(xs)
            out.write("\r\nendstream\nendobj\nstartxref\n$xrefAt\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
            return out.toByteArray()
        }

        private fun deflate(b: ByteArray): ByteArray {
            val d = Deflater()
            d.setInput(b)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            d.end()
            return out.toByteArray()
        }
    }

    private companion object {
        const val FSTOPO_WKT = "PROJCS[\"GCS North American 1983 UTM Zone 13N (Calculated)\",GEOGCS[\"GCS_North_American_1983\"," +
            "DATUM[\"D_North_American_1983\",SPHEROID[\"GRS_1980\",6378137.0,298.257222101]],PRIMEM[\"Greenwich\",0.0]," +
            "UNIT[\"Degree\",0.0174532925199433]],PROJECTION[\"Transverse_Mercator\"],PARAMETER[\"False_Easting\",500000.0]," +
            "PARAMETER[\"False_Northing\",0.0],PARAMETER[\"Central_Meridian\",-105.0],PARAMETER[\"Scale_Factor\",0.9996]," +
            "PARAMETER[\"Latitude_Of_Origin\",0.0],UNIT[\"Meter\",1.0]]"
        const val PIKE_WKT = "PROJCS[\"North_America_Equidistant_Conic\",GEOGCS[\"GCS_North_American_1983\",DATUM[\"D_North_American_1983\"," +
            "SPHEROID[\"GRS_1980\",6378137.0,298.257222101]],PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]," +
            "PROJECTION[\"Equidistant_Conic\"],PARAMETER[\"False_Easting\",0.0],PARAMETER[\"False_Northing\",0.0]," +
            "PARAMETER[\"Central_Meridian\",-105.620021179],PARAMETER[\"Standard_Parallel_1\",37.81922658466863]," +
            "PARAMETER[\"Standard_Parallel_2\",39.02451463066862],PARAMETER[\"Latitude_Of_Origin\",40.0],UNIT[\"Meter\",1.0]]"
        const val WEB_WKT = "PROJCS[\"WGS_1984_Web_Mercator_Auxiliary_Sphere\",GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\"," +
            "SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],PRIMEM[\"Greenwich\",0.0],UNIT[\"Degree\",0.0174532925199433]]," +
            "PROJECTION[\"Mercator_Auxiliary_Sphere\"],PARAMETER[\"False_Easting\",0.0],PARAMETER[\"False_Northing\",0.0]," +
            "PARAMETER[\"Central_Meridian\",0.0],PARAMETER[\"Standard_Parallel_1\",0.0],PARAMETER[\"Auxiliary_Sphere_Type\",0.0],UNIT[\"Meter\",1.0]]"
    }
}
