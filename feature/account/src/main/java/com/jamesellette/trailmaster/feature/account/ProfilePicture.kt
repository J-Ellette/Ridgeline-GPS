/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns a photo the user picked into the profile picture (Session 22B): turned upright (from its EXIF),
 * cut to the middle square, scaled to [SIZE] pixels and saved as JPEG. Location and other EXIF data are
 * dropped, because a new image is written rather than the photo sent.
 */
object PictureMaker {
    const val SIZE = 512
    const val PHOTO_SIZE = 1600
    private const val QUALITY = 85

    suspend fun fromUri(context: Context, uri: Uri): ByteArray? = decode(context, uri, SIZE) { bitmap, degrees -> square(bitmap, degrees) }

    /**
     * A photo of a trail sign (Session 22C): the whole photo, turned upright, at most [PHOTO_SIZE] pixels on
     * its long side, as JPEG with no EXIF (so no location).
     */
    suspend fun photoFromUri(context: Context, uri: Uri): ByteArray? = decode(context, uri, PHOTO_SIZE, byShortSide = false) { bitmap, degrees ->
        val scale = min(1f, PHOTO_SIZE.toFloat() / max(bitmap.width, bitmap.height))
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postRotate(degrees)
        }
        jpeg(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true))
    }

    /** Decodes [uri] at about [target] pixels (on the short side, or the long one) and hands it over with its EXIF turn. */
    private suspend fun decode(
        context: Context,
        uri: Uri,
        target: Int,
        byShortSide: Boolean = true,
        make: (Bitmap, Float) -> ByteArray,
    ): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val side = if (byShortSide) min(bounds.outWidth, bounds.outHeight) else max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (side / (sample * 2) >= target) sample *= 2
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return@runCatching null
            val rotation = resolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
            make(decoded, rotation)
        }.getOrNull()
    }

    /** The middle square of [bitmap], turned by [degrees] and scaled to [SIZE], as JPEG. */
    fun square(bitmap: Bitmap, degrees: Float = 0f): ByteArray {
        val side = min(bitmap.width, bitmap.height)
        val matrix = Matrix().apply {
            val scale = SIZE.toFloat() / side
            postScale(scale, scale)
            postRotate(degrees)
        }
        return jpeg(Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side, matrix, true))
    }

    private fun jpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        out.toByteArray()
    }
}

/** The round profile picture, or the name's first letter on a coloured disc when there's none. */
@Composable
fun ProfilePicture(file: File?, version: Long, name: String, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val image by produceState<ImageBitmap?>(null, file, version) {
        value = file?.let { f -> withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(f.path)?.asImageBitmap() }.getOrNull() } }
    }
    val description = stringResource(R.string.account_picture)
    Box(
        modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(bitmap, contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            Text(
                name.trim().firstOrNull()?.uppercase() ?: "?",
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = (size.value * 0.42f).sp,
            )
        }
    }
}
