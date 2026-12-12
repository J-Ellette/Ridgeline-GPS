/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map.horizons

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.SizeF
import android.view.Surface
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.graphics.withTranslation
import androidx.core.view.doOnLayout
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.CameraPose
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HorizonCalibration
import com.jamesellette.trailmaster.core.model.Horizons
import com.jamesellette.trailmaster.core.model.Sight
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.feature.map.ProOnlyCard
import com.jamesellette.trailmaster.feature.map.R
import com.jamesellette.trailmaster.feature.map.shareFile
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

const val HORIZONS_SCREEN_TAG = "screen:horizons"
const val HORIZONS_TAKE_TAG = "horizons:take"
const val HORIZONS_SAVE_TAG = "horizons:save"

/**
 * Horizons (Session 24B): the camera's view with the names of the peaks in it, worked out on the phone from
 * the peaks and elevation it has, so it works offline where those are downloaded.
 */
@Composable
fun HorizonsScreen(onBack: () -> Unit, viewModel: HorizonsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val hardware = remember { Hardware.of(context) }
    val pro by viewModel.pro.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Color.Black).testTag(HORIZONS_SCREEN_TAG)) {
        // A Pro feature: Free members see what it does, and nothing is asked for.
        if (!pro) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically),
            ) {
                ProOnlyCard(stringResource(R.string.horizons_title), stringResource(R.string.horizons_pro))
                Button(onClick = onBack) { Text(stringResource(R.string.horizons_back)) }
            }
            return@Box
        }
        if (!hardware.camera || !hardware.compass) {
            Missing(hardware, onBack)
            return@Box
        }
        var allowed by remember { mutableStateOf(permitted(context)) }
        var asked by remember { mutableStateOf(false) }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            asked = true
            allowed = permitted(context)
        }
        LaunchedEffect(Unit) { if (!allowed) ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)) }
        if (!allowed) {
            Explain(asked, onAsk = { ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)) }, onBack = onBack)
            return@Box
        }
        val photo by viewModel.photo.collectAsStateWithLifecycle()
        val current = photo
        if (current == null) Live(viewModel, hardware, onBack) else PhotoView(viewModel, current)
    }
}

/** The live camera with the names over it. */
@Composable
private fun Live(viewModel: HorizonsViewModel, hardware: Hardware, onBack: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val calibration by viewModel.calibration.collectAsStateWithLifecycle()
    val showDistance by viewModel.showDistance.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val position = rememberPosition(context)
    LaunchedEffect(position) { position?.let(viewModel::located) }
    val declination = remember(position?.latitude?.toInt(), position?.longitude?.toInt()) { position?.let(::declinationAt) ?: 0.0 }
    val reading = rememberPose(context, declination)

    var size by remember { mutableStateOf(IntSize.Zero) }
    var optics by remember { mutableStateOf<Optics?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var taking by remember { mutableStateOf(false) }
    val focal = optics?.let { CameraOptics.focalPixels(size.width, size.height, it.focalMm, it.sensor) * calibration.zoom }
    val pose = reading.pose?.let(calibration::applyTo)
    val boxes = remember { ArrayList<RectF>() }
    val insets = WindowInsets.safeDrawing
    // Names start below the app bar and whatever notes are showing.
    var controlsBottom by remember { mutableFloatStateOf(0f) }
    val topInset = maxOf(controlsBottom, with(density) { insets.getTop(this) + 56.dp.toPx() })
    val bottomInset = with(density) { insets.getBottom(this) + 96.dp.toPx() }
    val latestFocal by rememberUpdatedState(focal)
    val latestCalibration by rememberUpdatedState(calibration)

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        AndroidView(
            factory = { ctx -> PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                if (view.tag == null) {
                    view.tag = "bound"
                    view.doOnLayout {
                        scope.launch {
                            val bound = bind(context, lifecycle, view)
                            capture = bound?.first
                            optics = bound?.second ?: Optics(null, null)
                        }
                    }
                }
            },
        )
        val described = state.peaks.take(8).joinToString { it.name }
        val description = stringResource(R.string.horizons_described, described)
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = description }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, rotation ->
                        val f = latestFocal ?: return@detectTransformGestures
                        viewModel.calibrate(latestCalibration.moved(pan.x.toDouble(), pan.y.toDouble(), rotation.toDouble(), zoom.toDouble(), f))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { at -> if (boxes.any { it.contains(at.x, at.y) }) viewModel.toggleLabels() }
                },
        ) {
            if (pose == null || focal == null) return@Canvas
            val scene = HorizonScene(
                pose, focal, state.peaks, state.skyline, showDistance, UnitFormatter(units), density.density, topInset, bottomInset,
            )
            drawIntoCanvas {
                val drawn = HorizonDrawing.draw(it.nativeCanvas, size.width, size.height, scene)
                boxes.clear()
                boxes.addAll(drawn)
            }
        }

        Column(Modifier.fillMaxWidth().onGloballyPositioned { controlsBottom = it.boundsInParent().bottom }.windowInsetsPadding(WindowInsets.safeDrawing).padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.background(Color(0x66000000), CircleShape)) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.horizons_back), tint = Color.White)
                }
                Text(stringResource(R.string.horizons_title), color = Color.White, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = Spacing.m).weight(1f))
                if (!calibration.isDefault) {
                    TextButton(onClick = viewModel::resetCalibration) { Text(stringResource(R.string.horizons_reset), color = Color.White) }
                }
            }
            val note = when {
                position == null -> stringResource(R.string.horizons_waiting_position)
                state.working || state.position == null -> stringResource(R.string.horizons_finding)
                state.noPeaks -> stringResource(R.string.horizons_no_peaks)
                state.noElevation -> stringResource(R.string.horizons_no_elevation)
                reading.needsCalibration -> stringResource(R.string.horizons_calibrate)
                state.peaks.isEmpty() -> stringResource(R.string.horizons_none_in_sight)
                state.partial && state.peaks.any { it.sight == Sight.UNCHECKED } -> stringResource(R.string.horizons_partial)
                calibration.isDefault -> stringResource(R.string.horizons_hint)
                else -> null
            }
            val warnings = listOfNotNull(
                note,
                if (!hardware.gyro) stringResource(R.string.horizons_no_gyro) else null,
                if (!hardware.gps) stringResource(R.string.horizons_no_gps) else null,
            )
            warnings.forEach { Note(it) }
        }

        Box(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = Spacing.l)) {
            val failed = stringResource(R.string.horizons_photo_failed)
            Button(
                onClick = {
                    val c = capture ?: return@Button
                    val p = pose ?: return@Button
                    val f = focal ?: return@Button
                    if (taking) return@Button
                    taking = true
                    scope.launch {
                        val picture = take(context, c)
                        taking = false
                        if (picture == null) {
                            Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
                        } else {
                            // The picture is what was on screen, so its focal length scales with its width.
                            val photoFocal = f / calibration.zoom * picture.width / size.width
                            viewModel.took(HorizonPhoto(picture, reading.pose ?: p, photoFocal, calibration))
                        }
                    }
                },
                enabled = capture != null && pose != null && !taking,
                shape = CircleShape,
                modifier = Modifier.size(72.dp).testTag(HORIZONS_TAKE_TAG),
            ) {
                Icon(painterResource(R.drawable.ic_camera), contentDescription = stringResource(R.string.horizons_take), modifier = Modifier.size(32.dp))
            }
        }
    }
}

/** A photo just taken: the names can be lined up, then it's saved or shared. */
@Composable
private fun PhotoView(viewModel: HorizonsViewModel, photo: HorizonPhoto) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val showDistance by viewModel.showDistance.collectAsStateWithLifecycle()
    val units by viewModel.units.collectAsStateWithLifecycle()
    val credit = stringResource(R.string.horizons_credit)
    val saved = stringResource(R.string.horizons_saved)
    val failed = stringResource(R.string.horizons_save_failed)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val bw = photo.picture.width
    val bh = photo.picture.height
    // The photo fitted to the screen.
    val scale = if (size.width == 0) 1f else min(size.width.toFloat() / bw, size.height.toFloat() / bh)
    val left = (size.width - bw * scale) / 2
    val top = (size.height - bh * scale) / 2
    val latest by rememberUpdatedState(photo)

    fun scene(unit: Float, withCredit: Boolean) = HorizonScene(
        photo.calibration.applyTo(photo.pose), photo.focal * photo.calibration.zoom, state.peaks, state.skyline, showDistance,
        UnitFormatter(units), unit, 8 * unit, 0f, if (withCredit) credit else null,
    )

    val storage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) scope.launch { toast(context, if (saveToGallery(context, render(photo, scene(unitFor(photo, size, density.density), true))) != null) saved else failed) }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { size = it }) {
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, rotation ->
                            val p = latest
                            val s = if (size.width == 0) 1f else min(size.width.toFloat() / p.picture.width, size.height.toFloat() / p.picture.height)
                            viewModel.adjustPhoto(p.calibration.moved(pan.x / s.toDouble(), pan.y / s.toDouble(), rotation.toDouble(), zoom.toDouble(), p.focal * p.calibration.zoom))
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures { viewModel.toggleLabels() } },
            ) {
                drawIntoCanvas {
                    it.nativeCanvas.withTranslation(left, top) {
                        scale(scale, scale)
                        drawBitmap(photo.picture, 0f, 0f, null)
                        HorizonDrawing.draw(this, bw, bh, scene(density.density / scale, true))
                    }
                }
            }
        }
        Text(
            stringResource(R.string.horizons_adjust), color = Color.White, style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(Spacing.s),
        )
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            OutlinedButton(onClick = viewModel::retake, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.horizons_retake), color = Color.White) }
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        val out = render(photo, scene(unitFor(photo, size, density.density), true))
                        val file = withContext(Dispatchers.IO) {
                            File(context.cacheDir, "exports").apply { mkdirs() }.resolve("horizons-${System.currentTimeMillis()}.jpg").also { f ->
                                f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                            }
                        }
                        shareFile(context, file, "image/jpeg")
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.horizons_share)) }
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) {
                        storage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        scope.launch { toast(context, if (saveToGallery(context, render(photo, scene(unitFor(photo, size, density.density), true))) != null) saved else failed) }
                    }
                },
                modifier = Modifier.weight(1f).testTag(HORIZONS_SAVE_TAG),
            ) { Text(stringResource(R.string.horizons_save)) }
        }
    }
}

/** Label sizes on the saved photo match what was on screen. */
private fun unitFor(photo: HorizonPhoto, view: IntSize, density: Float): Float {
    if (view.width == 0) return density
    val scale = min(view.width.toFloat() / photo.picture.width, view.height.toFloat() / photo.picture.height)
    return density / scale
}

private suspend fun render(photo: HorizonPhoto, scene: HorizonScene): Bitmap = withContext(Dispatchers.Default) {
    val out = photo.picture.copy(Bitmap.Config.ARGB_8888, true)
    HorizonDrawing.draw(android.graphics.Canvas(out), out.width, out.height, scene)
    out
}

/** Saves to Pictures/Ridgeline GPS; the new picture's address, or null. */
private suspend fun saveToGallery(context: Context, picture: Bitmap): Uri? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Horizons ${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Ridgeline GPS")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
        resolver.openOutputStream(uri)?.use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }
        uri
    }.getOrNull()
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

@Composable
private fun Note(text: String) {
    M3Surface(color = Color(0x99000000), shape = RoundedCornerShape(8.dp)) {
        Text(text, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s))
    }
}

@Composable
private fun Missing(hardware: Hardware, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically)) {
        Text(stringResource(R.string.horizons_missing_title), color = Color.White, style = MaterialTheme.typography.titleLarge)
        if (!hardware.camera) Text(stringResource(R.string.horizons_missing_camera), color = Color.White)
        if (!hardware.compass) Text(stringResource(R.string.horizons_missing_compass), color = Color.White)
        Button(onClick = onBack) { Text(stringResource(R.string.horizons_back)) }
    }
}

@Composable
private fun Explain(asked: Boolean, onAsk: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically)) {
        Text(stringResource(R.string.horizons_title), color = Color.White, style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.horizons_permission), color = Color.White)
        Button(onClick = onAsk) { Text(stringResource(R.string.horizons_allow)) }
        if (asked) {
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }) { Text(stringResource(R.string.horizons_settings), color = Color.White) }
        }
        TextButton(onClick = onBack) { Text(stringResource(R.string.horizons_back), color = Color.White) }
    }
}

private fun permitted(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
        (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)

/** What the phone has for Horizons. */
internal class Hardware(val camera: Boolean, val compass: Boolean, val gyro: Boolean, val gps: Boolean) {
    companion object {
        fun of(context: Context): Hardware {
            val pm = context.packageManager
            val sensors = context.getSystemService(SensorManager::class.java)
            return Hardware(
                camera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
                compass = sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null || sensors?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) != null,
                gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
                gps = pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS),
            )
        }
    }
}

/** The back camera's focal length and sensor size, when the phone reports them. */
internal class Optics(val focalMm: Float?, val sensor: SizeF?)

/** Turning the camera's optics into a focal length in screen pixels. */
internal object CameraOptics {
    /** A typical phone main camera when the real one isn't known: 66 degrees across the long side of a 4:3 sensor. */
    private const val DEFAULT_LONG_FOV = 66.0

    /**
     * The focal length in pixels of a 4:3 preview filling a [width] × [height] view (cropped to fill, as
     * PreviewView's FILL_CENTER does), from the lens's [focalMm] and the [sensor]'s physical size.
     */
    fun focalPixels(width: Int, height: Int, focalMm: Float?, sensor: SizeF?): Double {
        val long = sensor?.let { max(it.width, it.height).toDouble() } ?: 4.0
        val short = sensor?.let { min(it.width, it.height).toDouble() } ?: 3.0
        val focal = focalMm?.toDouble()?.takeIf { sensor != null && it > 0 } ?: (long / 2 / kotlin.math.tan(Math.toRadians(DEFAULT_LONG_FOV / 2)))
        val portrait = height >= width
        // The preview's long side lies along the view's long side; scaled to cover the whole view.
        val scale = if (portrait) max(width / short, height / long) else max(width / long, height / short)
        return focal * scale
    }
}

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
private suspend fun bind(context: Context, lifecycle: androidx.lifecycle.LifecycleOwner, view: PreviewView): Pair<ImageCapture, Optics>? = runCatching {
    val provider = ProcessCameraProvider.awaitInstance(context)
    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
    val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    // The photo is cropped to what's on screen, so the names land in the same places.
    val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(capture).apply { view.viewPort?.let(::setViewPort) }.build()
    provider.unbindAll()
    val camera = provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, group)
    val info = Camera2CameraInfo.from(camera.cameraInfo)
    val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val sensor = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    capture to Optics(focal, sensor)
}.getOrNull()

/** Takes a photo: cropped to the screen, turned upright and no more than 2,400 pixels long. */
private suspend fun take(context: Context, capture: ImageCapture): Bitmap? = suspendCancellableCoroutine { done ->
    capture.takePicture(
        ContextCompat.getMainExecutor(context),
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val picture = runCatching { upright(image) }.getOrNull()
                image.close()
                done.resume(picture)
            }

            override fun onError(exception: ImageCaptureException) {
                done.resume(null)
            }
        },
    )
}

private fun upright(image: ImageProxy): Bitmap {
    val full = image.toBitmap()
    val crop = image.cropRect
    val cropped = if (crop.width() in 1 until full.width || crop.height() in 1 until full.height) {
        Bitmap.createBitmap(full, crop.left.coerceAtLeast(0), crop.top.coerceAtLeast(0), crop.width().coerceAtMost(full.width - crop.left), crop.height().coerceAtMost(full.height - crop.top))
    } else {
        full
    }
    val long = max(cropped.width, cropped.height)
    val shrink = if (long > 2_400) 2_400f / long else 1f
    val m = Matrix().apply {
        postScale(shrink, shrink)
        postRotate(image.imageInfo.rotationDegrees.toFloat())
    }
    return Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, m, true)
}

/** The pose from the rotation sensor, smoothed, and whether the compass says it needs calibrating. */
internal class PoseReading(val pose: CameraPose?, val needsCalibration: Boolean)

@Composable
private fun rememberPose(context: Context, declination: Double): PoseReading {
    var pose by remember { mutableStateOf<CameraPose?>(null) }
    var low by remember { mutableStateOf(false) }
    val latestDeclination by rememberUpdatedState(declination)
    val manager = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember { manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR) }
    DisposableEffect(sensor) {
        if (sensor == null || manager == null) return@DisposableEffect onDispose { }
        val r = FloatArray(9)
        var forward: DoubleArray? = null
        var up: DoubleArray? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, event.values)
                // World (east, north, up) = R × device. The back camera looks along the device's -Z.
                val f = doubleArrayOf(-r[2].toDouble(), -r[5].toDouble(), -r[8].toDouble())
                // The top of the screen, which depends on how the phone is turned: turned a quarter
                // anticlockwise (ROTATION_90) the phone's right edge (+X) is the top.
                val (a, b) = when (displayRotation(context)) {
                    Surface.ROTATION_90 -> 1.0 to 0.0
                    Surface.ROTATION_180 -> 0.0 to -1.0
                    Surface.ROTATION_270 -> -1.0 to 0.0
                    else -> 0.0 to 1.0
                }
                val u = doubleArrayOf(r[0] * a + r[1] * b, r[3] * a + r[4] * b, r[6] * a + r[7] * b)
                forward = blend(forward, f)
                up = blend(up, u)
                pose = Horizons.poseOf(forward!!, up!!, latestDeclination)
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                low = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE || accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
            }
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { manager.unregisterListener(listener) }
    }
    return PoseReading(pose, low)
}

/** Smooths the sensor's jitter: each reading moves the vector a quarter of the way. */
private fun blend(previous: DoubleArray?, next: DoubleArray): DoubleArray =
    previous?.let { p -> DoubleArray(3) { p[it] + (next[it] - p[it]) * 0.25 } } ?: next

@Suppress("DEPRECATION")
private fun displayRotation(context: Context): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display.rotation
    else context.getSystemService(WindowManager::class.java).defaultDisplay.rotation

/** The current position (last known at first, then GPS every few seconds). */
@SuppressLint("MissingPermission")
@Composable
private fun rememberPosition(context: Context): GeoPoint? {
    val manager = remember { context.getSystemService(LocationManager::class.java) }
    var position by remember {
        mutableStateOf(
            manager?.getProviders(true)?.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }?.maxByOrNull { it.time }?.toPoint(),
        )
    }
    DisposableEffect(manager) {
        if (manager == null) return@DisposableEffect onDispose { }
        val listener = LocationListener { location -> position = location.toPoint() }
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }.forEach {
            runCatching { manager.requestLocationUpdates(it, 3_000L, 5f, listener, Looper.getMainLooper()) }
        }
        onDispose { manager.removeUpdates(listener) }
    }
    return position
}

private fun Location.toPoint() = GeoPoint(latitude, longitude, if (hasAltitude()) altitude else null)

private fun declinationAt(point: GeoPoint): Double =
    GeomagneticField(point.latitude.toFloat(), point.longitude.toFloat(), (point.elevationMeters ?: 0.0).toFloat(), System.currentTimeMillis()).declination.toDouble()
