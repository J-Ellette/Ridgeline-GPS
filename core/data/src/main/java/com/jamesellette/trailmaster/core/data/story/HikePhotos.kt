/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.story

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.database.dao.StoryDao
import com.jamesellette.trailmaster.core.database.entity.HikePhotoEntity
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikePhoto
import com.jamesellette.trailmaster.core.model.PhotoPlacement
import com.jamesellette.trailmaster.core.model.PhotoPlacing
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The photo journal (Session 23G). Photos are kept in the app's private storage, one folder per hike
 * (`files/photos/<hike>/`): taken from the Record tab straight into it, or copied in when picked with
 * Android's photo picker (which needs no permission to the gallery). Nothing is uploaded. A copy that leaves
 * the phone has its location removed unless the hiker chooses to keep it.
 */
@Singleton
class HikePhotos @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: StoryDao,
    private val recordings: RecordingRepository,
    private val clock: Clock,
) {
    private val root get() = File(context.filesDir, DIR)

    fun observe(recordingId: Long): Flow<List<HikePhoto>> = dao.observePhotos(recordingId).map { list -> list.map(::model) }

    suspend fun photos(recordingId: Long): List<HikePhoto> = dao.photos(recordingId).map(::model)

    /** The file the camera app writes a new photo to, before [addTaken]. */
    fun newCameraFile(recordingId: Long): File =
        File(File(root, recordingId.toString()).apply { mkdirs() }, "cam-${clock.millis()}.jpg")

    /** A photo just taken from the Record tab, at [point]; dropped if the camera wrote nothing. */
    suspend fun addTaken(recordingId: Long, file: File, point: GeoPoint?): Long? = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            file.delete()
            return@withContext null
        }
        dao.insertPhoto(
            HikePhotoEntity(
                recordingId = recordingId,
                file = file.relativeTo(context.filesDir).path.replace('\\', '/'),
                lat = point?.latitude,
                lon = point?.longitude,
                takenAt = clock.instant(),
                placedBy = (if (point != null) PhotoPlacement.CAMERA else PhotoPlacement.NOT_PLACED).name,
            ),
        )
    }

    /**
     * Photos picked for a hike: each is copied in, then placed by its own location if it has one, else by the
     * time it was taken against the track (Android's picker usually removes locations, but keeps the time).
     * Returns how many were added and how many of those are on the track.
     */
    suspend fun addPicked(recordingId: Long, uris: List<Uri>): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val track = recordings.observeTrackPoints(recordingId).first()
        val dir = File(root, recordingId.toString()).apply { mkdirs() }
        var added = 0
        var placed = 0
        uris.forEachIndexed { i, uri ->
            val out = File(dir, "pick-${clock.millis()}-$i.jpg")
            try {
                context.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return@forEachIndexed
                val exif = runCatching { ExifInterface(out.path) }.getOrNull()
                val own = exif?.let(::exifPoint)
                val takenAt = exif?.let(::exifTime) ?: mediaTime(uri) ?: run {
                    // No time and no place: nothing to put it on the hike with.
                    out.delete()
                    return@forEachIndexed
                }
                val (point, how) = PhotoPlacing.place(track, takenAt, own)
                dao.insertPhoto(HikePhotoEntity(0, recordingId, out.relativeTo(context.filesDir).path.replace('\\', '/'), point?.latitude, point?.longitude, takenAt, how.name))
                added++
                if (point != null) placed++
            } catch (e: IOException) {
                out.delete()
            } catch (e: SecurityException) {
                out.delete()
            }
        }
        added to placed
    }

    suspend fun delete(photo: HikePhoto) = withContext(Dispatchers.IO) {
        dao.deletePhoto(photo.id)
        file(photo).delete()
    }

    fun file(photo: HikePhoto): File = File(context.filesDir, photo.file)

    /**
     * A copy of [photo] to share or export, in [dir]. Without [keepLocation] its GPS tags are removed; a
     * format that can't be edited in place is re-saved as a JPEG with no metadata at all.
     */
    suspend fun shareableCopy(photo: HikePhoto, dir: File, name: String, keepLocation: Boolean): File? = withContext(Dispatchers.IO) {
        val source = file(photo).takeIf { it.exists() } ?: return@withContext null
        dir.mkdirs()
        val out = File(dir, name)
        source.copyTo(out, overwrite = true)
        if (keepLocation) return@withContext out
        val stripped = runCatching {
            ExifInterface(out.path).apply {
                GPS_TAGS.forEach { setAttribute(it, null) }
                saveAttributes()
            }
        }.isSuccess
        if (stripped) out else reencode(source, out)
    }

    /** Removes the folders of hikes that no longer exist (deleted hikes take their photos with them). */
    suspend fun cleanUp() = withContext(Dispatchers.IO) {
        val hikes = dao.recordingIds().toSet()
        root.listFiles()?.forEach { dir -> if (dir.name.toLongOrNull()?.let { it !in hikes } == true) dir.deleteRecursively() }
    }

    private fun reencode(source: File, out: File): File? {
        val bitmap = BitmapFactory.decodeFile(source.path) ?: return null
        val degrees = when (runCatching { ExifInterface(source.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val upright = if (degrees == 0f) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        out.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return out
    }

    private fun exifPoint(exif: ExifInterface): GeoPoint? {
        val latLon = FloatArray(2)
        @Suppress("DEPRECATION")
        if (!exif.getLatLong(latLon)) return null
        val p = GeoPoint(latLon[0].toDouble(), latLon[1].toDouble())
        return p.takeIf { !(it.latitude == 0.0 && it.longitude == 0.0) }
    }

    /** When the photo was taken, from its EXIF date and (if given) its time zone offset; else the phone's zone. */
    private fun exifTime(exif: ExifInterface): Instant? {
        val text = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME) ?: return null
        val local = try {
            LocalDateTime.parse(text.trim(), EXIF_FORMAT)
        } catch (e: DateTimeParseException) {
            return null
        }
        val offset = exif.getAttribute(TAG_OFFSET_TIME_ORIGINAL) ?: exif.getAttribute(TAG_OFFSET_TIME)
        return offset?.let { o -> runCatching { OffsetDateTime.parse("${local}$o").toInstant() }.getOrNull() }
            ?: local.atZone(ZoneId.systemDefault()).toInstant()
    }

    /** The gallery's own "date taken" for a picked photo, when the picker gives it. */
    private fun mediaTime(uri: Uri): Instant? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) Instant.ofEpochMilli(c.getLong(0)).takeIf { it.toEpochMilli() > 0 } else null
        }
    }.getOrNull()

    private fun model(e: HikePhotoEntity) = HikePhoto(
        id = e.id,
        recordingId = e.recordingId,
        file = e.file,
        point = e.lat?.let { lat -> e.lon?.let { lon -> GeoPoint(lat, lon) } },
        takenAt = e.takenAt,
        placedBy = runCatching { PhotoPlacement.valueOf(e.placedBy) }.getOrDefault(PhotoPlacement.NOT_PLACED),
    )

    companion object {
        /** Under the app's files folder; must match res/xml/file_paths.xml for the camera to write here. */
        const val DIR = "photos"

        private val EXIF_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
        private const val TAG_OFFSET_TIME_ORIGINAL = "OffsetTimeOriginal"
        private const val TAG_OFFSET_TIME = "OffsetTime"

        private val GPS_TAGS = listOf(
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_PROCESSING_METHOD,
            "GPSSpeed", "GPSSpeedRef", "GPSImgDirection", "GPSImgDirectionRef", "GPSDestBearing", "GPSDestBearingRef",
            "GPSHPositioningError", "GPSAreaInformation", "GPSMapDatum", "GPSTrack", "GPSTrackRef", "GPSVersionID",
        )
    }
}
