/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.view.Surface
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.model.Compass
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.ui.component.CoordinateText
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

const val COMPASS_SCREEN_TAG = "screen:compass"
const val COMPASS_HEADING_TAG = "compass:heading"

@HiltViewModel
class CompassViewModel @Inject constructor(private val preferences: UserPreferencesRepository) : ViewModel() {
    val north: StateFlow<NorthReference> = preferences.preferences.map { it.northReference }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NorthReference.TRUE)

    fun setNorth(north: NorthReference) {
        viewModelScope.launch { preferences.setNorthReference(north) }
    }
}

/**
 * The compass tool (Session 18B): the phone's heading from its rotation-vector sensor, in true or
 * magnetic north, with the declination from the World Magnetic Model (Android's `GeomagneticField`,
 * built in and offline) at the current position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompassScreen(onBack: () -> Unit, onOpenHorizons: () -> Unit = {}, onOpenDiagnostics: () -> Unit = {}, viewModel: CompassViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val north by viewModel.north.collectAsStateWithLifecycle()
    val reading = rememberCompassReading(context)
    val position = rememberPosition(context)
    val declination = position?.let { declinationAt(it) }
    val magnetic = reading.magneticHeading
    // Without a position there's no declination: the dial shows magnetic north and says so.
    val showTrue = north == NorthReference.TRUE && declination != null
    val heading = magnetic?.let { if (showTrue) Compass.magneticToTrue(it, declination!!) else it }

    Scaffold(
        modifier = Modifier.testTag(COMPASS_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.compass_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.compass_back))
                    }
                },
                // Session 24B: from the compass to the peaks it points at.
                actions = {
                    IconButton(onClick = onOpenHorizons) {
                        Icon(painterResource(com.jamesellette.trailmaster.feature.map.R.drawable.ic_horizons), contentDescription = stringResource(com.jamesellette.trailmaster.feature.map.R.string.map_horizons))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            val headingText = heading?.let { "${it.roundToInt() % 360}° ${Compass.point(it)}" } ?: "--"
            Text(
                headingText,
                style = MaterialTheme.typography.displayMedium,
                modifier = Modifier.testTag(COMPASS_HEADING_TAG),
            )
            Text(
                stringResource(if (showTrue) R.string.compass_true else R.string.compass_magnetic),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val dialLabel = stringResource(R.string.compass_dial, headingText)
            Dial(heading, Modifier.fillMaxWidth(0.85f).aspectRatio(1f).semantics { contentDescription = dialLabel })
            when {
                !reading.available -> Text(stringResource(R.string.compass_no_sensor), color = MaterialTheme.colorScheme.error)
                reading.needsCalibration -> Text(stringResource(R.string.compass_calibrate), color = MaterialTheme.colorScheme.tertiary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                FilterChip(selected = north == NorthReference.TRUE, onClick = { viewModel.setNorth(NorthReference.TRUE) }, label = { Text(stringResource(R.string.compass_true)) })
                FilterChip(selected = north == NorthReference.MAGNETIC, onClick = { viewModel.setNorth(NorthReference.MAGNETIC) }, label = { Text(stringResource(R.string.compass_magnetic)) })
            }
            if (declination != null) {
                Text(stringResource(R.string.compass_declination, Compass.declinationText(declination)), style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(stringResource(R.string.compass_no_position), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            position?.let { CoordinateText(it, style = MaterialTheme.typography.bodyLarge) }
            Text(stringResource(R.string.compass_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.TextButton(onClick = onOpenDiagnostics) { Text(stringResource(R.string.sensors_open)) }
        }
    }
}

/** The dial turns so north points north; the mark at the top is where the phone points. */
@Composable
private fun Dial(heading: Double?, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val ring = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val northColor = TrailTheme.colors.recording
    val index = MaterialTheme.colorScheme.primary
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val r = min(size.width, size.height) / 2f
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(ring, r - 2.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            rotate(-(heading ?: 0.0).toFloat(), c) {
                for (deg in 0 until 360 step 5) {
                    val major = deg % 30 == 0
                    val len = if (major) 16.dp.toPx() else 8.dp.toPx()
                    val a = Math.toRadians(deg.toDouble())
                    val outer = Offset(c.x + (r - 6.dp.toPx()) * sin(a).toFloat(), c.y - (r - 6.dp.toPx()) * cos(a).toFloat())
                    val inner = Offset(c.x + (r - 6.dp.toPx() - len) * sin(a).toFloat(), c.y - (r - 6.dp.toPx() - len) * cos(a).toFloat())
                    drawLine(if (deg == 0) northColor else if (major) ring else faint, inner, outer, strokeWidth = if (major) 3.dp.toPx() else 1.5.dp.toPx())
                }
                listOf(0 to "N", 90 to "E", 180 to "S", 270 to "W").forEach { (deg, label) ->
                    drawLabel(measurer, label, deg, c, r - 44.dp.toPx(), if (deg == 0) northColor else ring, 26f)
                }
                listOf(30, 60, 120, 150, 210, 240, 300, 330).forEach { deg ->
                    drawLabel(measurer, deg.toString(), deg, c, r - 40.dp.toPx(), faint, 14f)
                }
                // The needle: red to north.
                val needle = Path().apply {
                    moveTo(c.x, c.y - r * 0.45f)
                    lineTo(c.x - 10.dp.toPx(), c.y)
                    lineTo(c.x + 10.dp.toPx(), c.y)
                    close()
                }
                drawPath(needle, northColor)
                val tail = Path().apply {
                    moveTo(c.x, c.y + r * 0.45f)
                    lineTo(c.x - 10.dp.toPx(), c.y)
                    lineTo(c.x + 10.dp.toPx(), c.y)
                    close()
                }
                drawPath(tail, faint)
            }
            // The lubber line: where the top of the phone points.
            val top = Path().apply {
                moveTo(c.x, c.y - r + 2.dp.toPx())
                lineTo(c.x - 9.dp.toPx(), c.y - r - 12.dp.toPx())
                lineTo(c.x + 9.dp.toPx(), c.y - r - 12.dp.toPx())
                close()
            }
            drawPath(top, index)
            drawCircle(index, 5.dp.toPx(), c)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLabel(
    measurer: TextMeasurer, text: String, deg: Int, c: Offset, radius: Float, color: androidx.compose.ui.graphics.Color, sizeSp: Float,
) {
    val layout = measurer.measure(text, TextStyle(color = color, fontSize = sizeSp.sp, fontWeight = FontWeight.Bold))
    val a = Math.toRadians(deg.toDouble())
    val at = Offset(c.x + radius * sin(a).toFloat(), c.y - radius * cos(a).toFloat())
    rotate(deg.toFloat(), at) {
        drawText(layout, topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f))
    }
}

internal class CompassReading(val magneticHeading: Double?, val needsCalibration: Boolean, val available: Boolean)

/** The phone's magnetic heading, smoothed, from the rotation-vector sensor (falling back to the geomagnetic one). */
@Composable
internal fun rememberCompassReading(context: Context): CompassReading {
    var heading by remember { mutableStateOf<Double?>(null) }
    var lowAccuracy by remember { mutableStateOf(false) }
    val manager = remember { context.getSystemService(SensorManager::class.java) }
    val sensor = remember {
        manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    }
    DisposableEffect(sensor) {
        if (sensor == null || manager == null) return@DisposableEffect onDispose { }
        val rotation = FloatArray(9)
        val remapped = FloatArray(9)
        val orientation = FloatArray(3)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rotation, event.values)
                // Turned to landscape, the top of the screen is a different edge of the phone.
                val (x, y) = when (displayRotation(context)) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rotation, x, y, remapped)
                SensorManager.getOrientation(remapped, orientation)
                heading = Compass.smooth(heading, Math.toDegrees(orientation[0].toDouble()))
            }

            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
                lowAccuracy = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE || accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
            }
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { manager.unregisterListener(listener) }
    }
    return CompassReading(heading, lowAccuracy, sensor != null)
}

@Suppress("DEPRECATION")
internal fun displayRotation(context: Context): Int =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) context.display.rotation
    else context.getSystemService(WindowManager::class.java).defaultDisplay.rotation

/** The current position (last known at first, then GPS every few seconds), if location is allowed. */
@SuppressLint("MissingPermission")
@Composable
private fun rememberPosition(context: Context): GeoPoint? {
    val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val manager = remember { context.getSystemService(LocationManager::class.java) }
    var position by remember {
        mutableStateOf(
            if (!allowed || manager == null) null
            else manager.getProviders(true).mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.toPoint(),
        )
    }
    DisposableEffect(allowed) {
        if (!allowed || manager == null) return@DisposableEffect onDispose { }
        val listener = LocationListener { location -> position = location.toPoint() }
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { manager.isProviderEnabled(it) }
        provider?.let { runCatching { manager.requestLocationUpdates(it, 5_000L, 10f, listener, Looper.getMainLooper()) } }
        onDispose { manager.removeUpdates(listener) }
    }
    return position
}

private fun Location.toPoint() = GeoPoint(latitude, longitude, if (hasAltitude()) altitude else null)

/** Declination at [point] today, degrees east, from the World Magnetic Model. */
internal fun declinationAt(point: GeoPoint): Double =
    GeomagneticField(point.latitude.toFloat(), point.longitude.toFloat(), (point.elevationMeters ?: 0.0).toFloat(), System.currentTimeMillis()).declination.toDouble()
