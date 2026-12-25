/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.planner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.library.Exports
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.story.HikePhotos
import com.jamesellette.trailmaster.core.data.story.HikeStoryRecorder
import com.jamesellette.trailmaster.core.integration.locator.SharedReport
import com.jamesellette.trailmaster.core.integration.locator.TripReportRepository
import com.jamesellette.trailmaster.core.interop.FileWaypoint
import com.jamesellette.trailmaster.core.interop.GeoFile
import com.jamesellette.trailmaster.core.interop.Track
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikePhoto
import com.jamesellette.trailmaster.core.model.HikeTimeline
import com.jamesellette.trailmaster.core.model.Moment
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.ReportMoment
import com.jamesellette.trailmaster.core.model.ReportPhoto
import com.jamesellette.trailmaster.core.model.TripReportDoc
import com.jamesellette.trailmaster.core.model.TripReports
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.shareFile
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val STORY_SECTION_TAG = "story:section"
const val STORY_ADD_PHOTOS_TAG = "story:add-photos"
const val STORY_REPORT_TAG = "story:report"
const val STORY_EXPORT_TAG = "story:export"
const val STORY_TIMELINE_TAG = "story:timeline"

/** A hike's photos and timeline, as the hike page shows them. */
data class HikeStoryState(val photos: List<HikePhoto> = emptyList(), val moments: List<Moment> = emptyList(), val environment: List<com.jamesellette.trailmaster.core.model.TrackPoint> = emptyList())

/**
 * A finished hike's story (Session 23G): its photos on the track, a timeline built from what the phone has,
 * a trip report to share as a picture, and an export with the photos. All on the phone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HikeStoryViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @param:ApplicationContext private val context: Context,
    private val photos: HikePhotos,
    private val recordings: RecordingRepository,
    private val pois: PoiRepository,
    story: HikeStoryRecorder,
    private val exports: Exports,
    private val preferences: UserPreferencesRepository,
    private val tripReports: TripReportRepository,
    entitlements: EntitlementRepository,
) : ViewModel() {
    private val id: Long = checkNotNull(savedState.get<Long>(LibraryItemViewModel.ID_KEY))
    private val isHike = savedState.get<String>(LibraryItemViewModel.KIND_KEY) == LibraryKind.RECORDING.name

    private val track = recordings.observeTrackPoints(id)

    /** Named places near the track, read once the track is there. */
    private val places = track.map { it.firstOrNull() != null }.distinctUntilChanged().flatMapLatest { any ->
        if (!any) return@flatMapLatest flowOf(emptyList())
        val box = BoundingBox.of(recordings.observeTrackPoints(id).first().map { it.point })
        if (box == null) flowOf(emptyList()) else pois.poisInArea(pad(box), HikeTimeline.PLACES, limit = 2_000)
    }

    val state: StateFlow<HikeStoryState> = if (!isHike) {
        flowOf(HikeStoryState()).stateIn(viewModelScope, SharingStarted.Eagerly, HikeStoryState())
    } else {
        combine(
            track,
            recordings.observeMarkers(id),
            photos.observe(id),
            story.observe(id),
            combine(places, recordings.observeRecording(id)) { p, r -> p to r },
        ) { points, markers, shots, weather, (near, hike) ->
            HikeStoryState(shots, HikeTimeline.build(points, markers, shots, near, weather, hike?.ascentMeters ?: 0.0), points.filter { it.temperatureC != null || it.humidityPercent != null || it.pressureHpa != null }.sortedBy { it.timestamp })
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikeStoryState())
    }

    /** Photos picked from the phone; [onDone] gets how many were added and how many are on the track. */
    fun addPicked(uris: List<Uri>, onDone: (Int, Int) -> Unit) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val (added, placed) = photos.addPicked(id, uris)
            onDone(added, placed)
        }
    }

    fun delete(photo: HikePhoto) {
        viewModelScope.launch { photos.delete(photo) }
    }

    fun file(photo: HikePhoto): File = photos.file(photo)

    /** A copy of [photo] to share, without its location unless [keepLocation]. */
    suspend fun sharePhoto(photo: HikePhoto, keepLocation: Boolean): File? {
        val dir = exports.fresh("photo", "tmp").parentFile ?: return null
        return photos.shareableCopy(photo, dir, "Photo ${photo.id}.jpg", keepLocation)
    }

    /** The hike as GPX with its photos beside it in a zip; photo locations only if [keepLocations]. */
    suspend fun exportWithPhotos(keepLocations: Boolean): File? {
        val hike = recordings.observeRecording(id).first() ?: return null
        val points = recordings.observeTrackPoints(id).first()
        val shots = photos.photos(id)
        val staging = exports.staging()
        val prepared = shots.mapIndexedNotNull { i, p ->
            val name = "photo-${i + 1}.jpg"
            photos.shareableCopy(p, staging, name, keepLocations)?.let { Triple(name, it, p) }
        }
        val waypoints = if (!keepLocations) emptyList() else prepared.mapNotNull { (name, _, p) ->
            p.point?.let { FileWaypoint(name.removeSuffix(".jpg"), it, time = p.takenAt, link = "photos/$name") }
        }
        val segments = points.sortedBy { it.timestamp }.groupBy { it.segment }.values.map { seg ->
            seg.map { com.jamesellette.trailmaster.core.interop.TrackPoint(it.point, it.timestamp, it.heartRate, it.cadence, it.temperatureC, it.humidityPercent, it.pressureHpa) }
        }
        val file = GeoFile(hike.name, tracks = listOf(Track(hike.name, segments)), waypoints = waypoints)
        return exports.writeHikeZip(file, prepared.map { (name, f, _) -> name to f }, hike.name)
    }

    suspend fun exportEnvironmentalCsv(): File? {
        val hike = recordings.observeRecording(id).first() ?: return null
        val points = recordings.observeTrackPoints(id).first().sortedBy { it.timestamp }.map {
            com.jamesellette.trailmaster.core.interop.TrackPoint(it.point, it.timestamp, it.heartRate, it.cadence, it.temperatureC, it.humidityPercent, it.pressureHpa)
        }
        return exports.writeEnvironmentalCsv(points, "${hike.name} sensors")
    }

    /** The trip report as a picture: map outline, numbers, timeline and up to three photos. */
    suspend fun tripReport(): File? {
        val hike = recordings.observeRecording(id).first() ?: return null
        val points = recordings.observeTrackPoints(id).first()
        val units = UnitFormatter(preferences.preferences.first().unitSystem)
        val s = state.value
        val bitmap = withContext(Dispatchers.Default) {
            TripReport.draw(context, hike, points.sortedBy { it.timestamp }.groupBy { it.segment }.values.map { seg -> seg.map { it.point } }, s, units) { p ->
                loadThumbnail(photos.file(p), 320)
            }
        }
        val out = exports.fresh(hike.name, "png")
        withContext(Dispatchers.IO) { out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return out
    }

    // --- Trip report links and pages (Session W2) -----------------------------------------------------------

    val pro: StateFlow<Boolean> = entitlements.tier.map { it == AccessTier.PRO }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), entitlements.tier.value == AccessTier.PRO)

    val signedIn: Boolean get() = tripReports.signedIn

    private val _shared = MutableStateFlow<List<SharedReport>?>(null)

    /** The Pro pages shared from this hike (null until read; empty offline or signed out). */
    val shared: StateFlow<List<SharedReport>?> = _shared.asStateFlow()

    private var title = ""

    fun title(): String = title

    fun refreshShared() {
        if (!isHike || !tripReports.signedIn) return
        viewModelScope.launch {
            val hike = recordings.observeRecording(id).first() ?: return@launch
            title = hike.name
            _shared.value = runCatching { tripReports.sharedFrom(hike.startedAt) }.getOrDefault(_shared.value.orEmpty())
        }
    }

    fun deleteShared(reportId: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = runCatching { tripReports.delete(reportId) }.isSuccess
            if (ok) _shared.value = _shared.value.orEmpty().filter { it.id != reportId }
            onDone(ok)
        }
    }

    /** A free trip report link: the line, numbers and timeline in the link itself, no photos. */
    suspend fun freeLink(): String? {
        val doc = doc(emptyList(), keepLocations = false) ?: return null
        return withContext(Dispatchers.Default) { TripReports.freeLink(doc) }
    }

    /** Stores a Pro page with [selected] photos (locations only if [keepLocations]) and returns its link. */
    suspend fun publish(selected: List<HikePhoto>, keepLocations: Boolean): String {
        val chosen = selected.take(TripReports.MAX_PHOTOS)
        val doc = doc(chosen, keepLocations) ?: throw IllegalStateException("No track")
        val json = withContext(Dispatchers.Default) { TripReports.json(doc) }
        val jpegs = withContext(Dispatchers.IO) {
            chosen.mapNotNull { p ->
                // Re-encoded at most 1600 pixels across: smaller, the right way up, and without EXIF.
                loadThumbnail(photos.file(p), 1600)?.let { b ->
                    java.io.ByteArrayOutputStream().use { out -> b.compress(Bitmap.CompressFormat.JPEG, 82, out); out.toByteArray() }
                }
            }
        }
        if (jpegs.size != chosen.size) throw IllegalStateException("A photo couldn't be read")
        val link = tripReports.publish(json, jpegs)
        refreshShared()
        return link
    }

    /** The hike as a trip report: the timeline in this phone's words and units, photos numbered in order. */
    private suspend fun doc(selected: List<HikePhoto>, keepLocations: Boolean): TripReportDoc? {
        val hike = recordings.observeRecording(id).first() ?: return null
        title = hike.name
        val points = recordings.observeTrackPoints(id).first().sortedBy { it.timestamp }
        val segments = points.groupBy { it.segment }.values.map { seg -> seg.map { it.point } }.filter { it.size >= 2 }
        if (segments.isEmpty()) return null
        val system = preferences.preferences.first().unitSystem
        val units = UnitFormatter(system)
        val number = selected.mapIndexed { i, p -> p.id to i + 1 }.toMap()
        val moments = state.value.moments.mapNotNull { m ->
            val photo = (m as? Moment.Photo)?.photo
            if (photo != null && photo.id !in number) return@mapNotNull null
            ReportMoment(
                time = m.time,
                kind = TripReports.kindOf(m),
                text = momentText(context, m, units),
                at = if (photo != null && !keepLocations) null else m.point,
                photo = photo?.let { number[it.id] },
            )
        }
        return TripReportDoc(
            title = hike.name,
            start = hike.startedAt,
            end = hike.endedAt,
            zone = ZoneId.systemDefault().id,
            metric = system == UnitSystem.METRIC,
            distanceMeters = hike.distanceMeters,
            ascentMeters = hike.ascentMeters,
            descentMeters = hike.descentMeters,
            movingSeconds = hike.movingTimeMillis / 1000,
            segments = segments,
            moments = moments,
            photos = selected.mapIndexed { i, p -> ReportPhoto(i + 1, p.takenAt, if (keepLocations) p.point else null) },
        )
    }

    private fun pad(b: BoundingBox) = BoundingBox(b.south - 0.002, b.west - 0.002, b.north + 0.002, b.east + 0.002)
}

/** A photo scaled down to about [maxPx] on its long side, the right way up. */
internal fun loadThumbnail(file: File, maxPx: Int): Bitmap? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val degrees = when (runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    return if (degrees == 0f) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
}

private val timeFormat: DateTimeFormatter get() = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

/** What a moment says: "Summit: Mount Elbert", "Track gap: 0.3 mi". */
internal fun momentText(context: Context, m: Moment, units: UnitFormatter): String = when (m) {
    is Moment.Start -> context.getString(R.string.story_start)
    is Moment.Finish -> context.getString(R.string.story_finish)
    is Moment.Place -> when {
        m.summit -> context.getString(R.string.story_summit, m.name)
        else -> context.getString(
            when (m.category) {
                PoiCategory.PEAK -> R.string.story_peak
                PoiCategory.SPRING, PoiCategory.DRINKING_WATER -> R.string.story_water
                PoiCategory.VIEWPOINT, PoiCategory.FIRE_LOOKOUT -> R.string.story_view
                PoiCategory.SHELTER, PoiCategory.WARMING_HUT, PoiCategory.YURT -> R.string.story_shelter
                PoiCategory.BACKCOUNTRY_CAMPSITE -> R.string.story_camp
                PoiCategory.STREAM_CROSSING -> R.string.story_crossing
                else -> R.string.story_place
            },
            m.name,
        )
    }
    is Moment.HighPoint -> context.getString(R.string.story_high_point, units.elevation(m.elevationMeters).toString())
    is Moment.Marker -> m.label
    is Moment.Photo -> context.getString(if (m.point == null) R.string.story_photo_unplaced else R.string.story_photo)
    is Moment.Gap -> context.getString(R.string.story_gap, units.distance(m.meters).toString(), units.duration(m.duration.seconds))
    is Moment.Weather -> context.getString(R.string.story_weather, units.temperature(m.weather.temperatureC), m.weather.summary)
}

/** Photos, the timeline, the trip report and the export with photos, on a hike's page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HikeStorySection(onShow: (GeoPoint?) -> Unit, viewModel: HikeStoryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val units = TrailTheme.units
    var open by remember { mutableStateOf<HikePhoto?>(null) }
    var exporting by rememberSaveable { mutableStateOf(false) }
    var reporting by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val addedText = stringResource(R.string.story_photos_added)
    val failed = stringResource(R.string.story_failed)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { uris ->
        viewModel.addPicked(uris) { added, placed -> Toast.makeText(context, String.format(addedText, added, placed), Toast.LENGTH_LONG).show() }
    }

    Column(Modifier.testTag(STORY_SECTION_TAG), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        EnvironmentalHikeChart(state.environment)
        if (state.environment.isNotEmpty()) {
            OutlinedButton(onClick = {
                scope.launch {
                    val file = runCatching { viewModel.exportEnvironmentalCsv() }.getOrNull()
                    if (file == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() else shareFile(context, file, "text/csv")
                }
            }, modifier = Modifier.testTag("hike:environment:export")) { Text(stringResource(R.string.hike_environment_export)) }
        }
        Text(stringResource(R.string.story_photos_title), style = MaterialTheme.typography.titleMedium)
        if (state.photos.isEmpty()) {
            Text(stringResource(R.string.story_photos_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                state.photos.forEachIndexed { i, p ->
                    val label = stringResource(R.string.story_photo_n, i + 1)
                    Thumbnail(viewModel.file(p), Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = label) { open = p; onShow(p.point) }.semantics { contentDescription = label })
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(
                onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.testTag(STORY_ADD_PHOTOS_TAG),
            ) { Text(stringResource(R.string.story_add_photos)) }
            FilledTonalButton(
                enabled = !busy && state.moments.isNotEmpty(),
                onClick = { reporting = true },
                modifier = Modifier.testTag(STORY_REPORT_TAG),
            ) { Text(stringResource(R.string.story_share_report)) }
            if (state.photos.isNotEmpty()) {
                OutlinedButton(onClick = { exporting = true }, enabled = !busy, modifier = Modifier.testTag(STORY_EXPORT_TAG)) { Text(stringResource(R.string.story_export_photos)) }
            }
        }
        Text(stringResource(R.string.story_photos_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SharedReports(viewModel)

        if (state.moments.isNotEmpty()) {
            Text(stringResource(R.string.story_timeline_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
            Column(Modifier.testTag(STORY_TIMELINE_TAG)) {
                state.moments.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(enabled = m.point != null) { onShow(m.point) }.padding(vertical = Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                    ) {
                        Text(timeFormat.format(m.time), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(72.dp))
                        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(momentColor(m)))
                        Text(momentText(context, m, units), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (m is Moment.Photo) Thumbnail(viewModel.file(m.photo), Modifier.size(40.dp).clip(RoundedCornerShape(4.dp)))
                    }
                }
            }
            Text(stringResource(R.string.story_timeline_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    open?.let { p -> PhotoDialog(p, viewModel, onDismiss = { open = null }) }
    if (reporting) TripReportDialog(viewModel, onDismiss = { reporting = false })
    if (exporting) {
        var keep by rememberSaveable { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { exporting = false },
            title = { Text(stringResource(R.string.story_export_photos)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.story_export_body))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { keep = !keep }) {
                        Checkbox(checked = keep, onCheckedChange = { keep = it })
                        Text(stringResource(R.string.story_keep_locations))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exporting = false
                    busy = true
                    scope.launch {
                        val file = runCatching { viewModel.exportWithPhotos(keep) }.getOrNull()
                        busy = false
                        if (file == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() else shareFile(context, file, "application/zip")
                    }
                }) { Text(stringResource(R.string.story_export_go)) }
            },
            dismissButton = { TextButton(onClick = { exporting = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

private const val MAX_PICK = 50

private fun momentColor(m: Moment): androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color(
    when (m) {
        is Moment.Start -> 0xFF2E7D32
        is Moment.Finish -> 0xFFC62828
        is Moment.Place -> if (m.summit) 0xFF5D4037 else 0xFF1565C0
        is Moment.HighPoint -> 0xFF5D4037
        is Moment.Marker -> 0xFF6A1B9A
        is Moment.Photo -> 0xFF00838F
        is Moment.Gap -> 0xFF9E9E9E
        is Moment.Weather -> 0xFFF9A825
    },
)

@Composable
internal fun Thumbnail(file: File, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, file) { value = withContext(Dispatchers.IO) { loadThumbnail(file, 256)?.asImageBitmap() } }
    val shown = image
    if (shown == null) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    }
}

/** One photo large, with Share (without its location unless the hiker keeps it) and Delete. */
@Composable
private fun PhotoDialog(photo: HikePhoto, viewModel: HikeStoryViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keep by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.story_failed)
    val image by produceState<ImageBitmap?>(null, photo) { value = withContext(Dispatchers.IO) { loadThumbnail(viewModel.file(photo), 1600)?.asImageBitmap() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(timeFormat.format(photo.takenAt)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) }
                Text(
                    stringResource(
                        when (photo.placedBy) {
                            com.jamesellette.trailmaster.core.model.PhotoPlacement.CAMERA -> R.string.story_placed_camera
                            com.jamesellette.trailmaster.core.model.PhotoPlacement.PHOTO_GPS -> R.string.story_placed_gps
                            com.jamesellette.trailmaster.core.model.PhotoPlacement.TRACK_TIME -> R.string.story_placed_time
                            com.jamesellette.trailmaster.core.model.PhotoPlacement.NOT_PLACED -> R.string.story_placed_none
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { keep = !keep }) {
                    Checkbox(checked = keep, onCheckedChange = { keep = it })
                    Text(stringResource(R.string.story_keep_location), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val file = runCatching { viewModel.sharePhoto(photo, keep) }.getOrNull()
                    if (file == null) Toast.makeText(context, failed, Toast.LENGTH_SHORT).show() else shareFile(context, file, "image/jpeg")
                }
            }) { Text(stringResource(R.string.story_share_photo)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.library_delete)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.story_close)) }
            }
        },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.story_delete_photo)) },
            text = { Text(stringResource(R.string.story_delete_photo_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete(photo); onDismiss() }) { Text(stringResource(R.string.library_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_cancel)) } },
        )
    }
}

/** Draws the trip report picture (Session 23G): no map tiles, just the track's shape, so it works offline. */
internal object TripReport {
    private const val WIDTH = 1080
    private const val PAD = 56f
    private const val MAX_LINES = 14

    fun draw(
        context: Context,
        hike: Recording,
        segments: List<List<GeoPoint>>,
        story: HikeStoryState,
        units: UnitFormatter,
        thumbnail: (HikePhoto) -> Bitmap?,
    ): Bitmap {
        val moments = story.moments.filter { it !is Moment.Photo }.let { list ->
            if (list.size <= MAX_LINES) list else list.take(MAX_LINES - 1) + list.last()
        }
        val shots = story.photos.take(3).mapNotNull(thumbnail)
        val mapHeight = 560f
        val lineHeight = 52f
        val photosHeight = if (shots.isEmpty()) 0f else 300f
        val height = (PAD + 150 + 120 + mapHeight + 40 + moments.size * lineHeight + photosHeight + 120).toInt()
        val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bitmap)
        c.drawColor(0xFFFAF7F2.toInt())
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        // Title and date.
        var y = PAD + 64
        paint.color = 0xFF1B3A2F.toInt()
        paint.textSize = 60f
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        c.drawText(ellipsize(hike.name, paint, WIDTH - 2 * PAD), PAD, y, paint)
        y += 60
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.textSize = 36f
        paint.color = 0xFF55615B.toInt()
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withZone(ZoneId.systemDefault()).format(hike.startedAt)
        c.drawText(date, PAD, y, paint)

        // Numbers.
        y += 90
        val stats = listOf(
            context.getString(R.string.library_stat_distance) to units.distance(hike.distanceMeters).toString(),
            context.getString(R.string.library_stat_ascent) to units.elevation(hike.ascentMeters).toString(),
            context.getString(R.string.library_stat_moving) to units.duration(hike.movingTimeMillis / 1000),
        )
        val col = (WIDTH - 2 * PAD) / stats.size
        stats.forEachIndexed { i, (label, value) ->
            paint.textSize = 28f
            paint.color = 0xFF55615B.toInt()
            c.drawText(label, PAD + i * col, y - 44, paint)
            paint.textSize = 46f
            paint.color = 0xFF1B3A2F.toInt()
            paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
            c.drawText(value, PAD + i * col, y + 8, paint)
            paint.typeface = android.graphics.Typeface.DEFAULT
        }

        // The track's shape.
        y += 40
        val box = android.graphics.RectF(PAD, y, WIDTH - PAD, y + mapHeight)
        paint.color = 0xFFEDE6DA.toInt()
        c.drawRoundRect(box, 24f, 24f, paint)
        val all = segments.flatten()
        BoundingBox.of(all)?.let { b ->
            val kx = cos(Math.toRadians((b.north + b.south) / 2))
            val w = ((b.east - b.west) * kx).coerceAtLeast(1e-6)
            val h = (b.north - b.south).coerceAtLeast(1e-6)
            val inner = 40f
            val scale = minOf((box.width() - 2 * inner) / w, (box.height() - 2 * inner) / h)
            val ox = box.left + (box.width() - w * scale).toFloat() / 2
            val oy = box.top + (box.height() - h * scale).toFloat() / 2
            fun at(p: GeoPoint) = android.graphics.PointF((ox + (p.longitude - b.west) * kx * scale).toFloat(), (oy + (b.north - p.latitude) * scale).toFloat())
            paint.style = android.graphics.Paint.Style.STROKE
            paint.strokeCap = android.graphics.Paint.Cap.ROUND
            paint.strokeJoin = android.graphics.Paint.Join.ROUND
            paint.strokeWidth = 9f
            paint.color = 0xFFE65100.toInt()
            for (seg in segments) {
                if (seg.size < 2) continue
                val path = android.graphics.Path()
                seg.forEachIndexed { i, p -> val q = at(p); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
                c.drawPath(path, paint)
            }
            paint.style = android.graphics.Paint.Style.FILL
            story.photos.mapNotNull { it.point }.forEach { p -> val q = at(p); paint.color = 0xFF00838F.toInt(); c.drawCircle(q.x, q.y, 11f, paint) }
            story.moments.filterIsInstance<Moment.Place>().filter { it.summit }.forEach { m ->
                val q = at(m.point)
                paint.color = 0xFF5D4037.toInt()
                val t = android.graphics.Path().apply { moveTo(q.x, q.y - 20); lineTo(q.x - 17, q.y + 12); lineTo(q.x + 17, q.y + 12); close() }
                c.drawPath(t, paint)
            }
            all.firstOrNull()?.let { val q = at(it); paint.color = 0xFF2E7D32.toInt(); c.drawCircle(q.x, q.y, 15f, paint) }
            all.lastOrNull()?.let { val q = at(it); paint.color = 0xFFC62828.toInt(); c.drawCircle(q.x, q.y, 11f, paint) }
        }

        // The timeline.
        y = box.bottom + 70
        val time = timeFormat
        moments.forEach { m ->
            paint.textSize = 32f
            paint.color = 0xFF55615B.toInt()
            c.drawText(time.format(m.time), PAD, y, paint)
            paint.color = 0xFF1B3A2F.toInt()
            c.drawText(ellipsize(momentText(context, m, units), paint, WIDTH - PAD - 260f), PAD + 200, y, paint)
            y += lineHeight
        }

        // Up to three photos (no location goes with a picture of a picture).
        if (shots.isNotEmpty()) {
            val size = (WIDTH - 2 * PAD - 2 * 24f) / 3
            shots.forEachIndexed { i, bmp ->
                val left = PAD + i * (size + 24f)
                val dst = android.graphics.RectF(left, y, left + size, y + size)
                val s = minOf(bmp.width, bmp.height)
                val src = android.graphics.Rect((bmp.width - s) / 2, (bmp.height - s) / 2, (bmp.width + s) / 2, (bmp.height + s) / 2)
                c.drawBitmap(bmp, src, dst, paint)
            }
            y += photosHeight
        }

        paint.textSize = 28f
        paint.color = 0xFF55615B.toInt()
        c.drawText(context.getString(R.string.story_report_footer), PAD, height - PAD, paint)
        return bitmap
    }

    private fun ellipsize(text: String, paint: android.graphics.Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        var t = text
        while (t.isNotEmpty() && paint.measureText("$t…") > width) t = t.dropLast(1)
        return "$t…"
    }
}

