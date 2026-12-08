/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.library

import android.content.Context
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.interop.GeoFiles
import com.jamesellette.trailmaster.core.interop.GeoFormat
import com.jamesellette.trailmaster.core.interop.HikeStats
import com.jamesellette.trailmaster.core.interop.HikeStatsCsv
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Writes files to share into the app's cache (`exports/`, shared through the app's FileProvider).
 * Old exports are cleared each time, so the folder never grows.
 */
@Singleton
class Exports @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val dir get() = File(context.cacheDir, DIR)

    suspend fun write(file: GeoFile, format: GeoFormat, baseName: String): File = withContext(Dispatchers.IO) {
        val out = target(baseName, format.extension)
        out.outputStream().use { GeoFiles.write(file, format, it) }
        out
    }

    suspend fun writeCsv(rows: List<HikeStats>, baseName: String): File = withContext(Dispatchers.IO) {
        val out = target(baseName, "csv")
        out.outputStream().use { HikeStatsCsv.write(rows, it) }
        out
    }

    /** Each of [files] as its own GPX file, in one zip (Session 23D: exporting a collection). */
    suspend fun writeZip(files: List<GeoFile>, baseName: String): File = withContext(Dispatchers.IO) {
        val out = target(baseName, "zip")
        val used = HashSet<String>()
        java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
            files.forEachIndexed { i, file ->
                val stem = safeName(file.name ?: "Item ${i + 1}")
                var name = "$stem.gpx"
                var n = 2
                while (!used.add(name.lowercase())) name = "$stem (${n++}).gpx"
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                // GeoFiles.write may close what it's given; the zip must stay open for the next file.
                val bytes = java.io.ByteArrayOutputStream().also { GeoFiles.write(file, GeoFormat.GPX, it) }.toByteArray()
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        out
    }

    private fun target(baseName: String, extension: String): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        return File(dir, "${safeName(baseName)}.$extension")
    }

    companion object {
        /** Must match res/xml/file_paths.xml in the app. */
        const val DIR = "exports"

        /** A name any file system and app accepts: letters, digits, spaces, dashes. */
        fun safeName(name: String): String =
            name.replace(Regex("""[^\p{L}\p{N} ._-]"""), "").trim().replace(Regex("""\s+"""), " ").take(60).ifBlank { "Ridgeline GPS" }
    }
}
