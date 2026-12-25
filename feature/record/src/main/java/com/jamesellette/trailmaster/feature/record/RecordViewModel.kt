/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.record

import android.content.Context
import com.jamesellette.trailmaster.core.data.library.LibraryRepository
import com.jamesellette.trailmaster.core.data.navigation.FollowLine
import com.jamesellette.trailmaster.core.data.navigation.LastPosition
import com.jamesellette.trailmaster.core.data.navigation.NavigationAlerts
import com.jamesellette.trailmaster.core.data.navigation.RouteFollower
import com.jamesellette.trailmaster.core.model.HikeStat
import com.jamesellette.trailmaster.core.model.SheetHeight
import com.jamesellette.trailmaster.core.model.Announcement
import com.jamesellette.trailmaster.core.model.Announcer
import com.jamesellette.trailmaster.core.model.ElevationProfile
import com.jamesellette.trailmaster.core.model.RouteWarnings
import com.jamesellette.trailmaster.core.model.NavigationSettings
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.data.navigation.TimedPosition
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.Guidance
import com.jamesellette.trailmaster.core.model.NamedPoint
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.feature.map.terrain.TrailElevation
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.recording.Recorder
import com.jamesellette.trailmaster.core.data.recording.RecorderState
import com.jamesellette.trailmaster.core.data.weather.WeatherRepository
import com.jamesellette.trailmaster.core.model.PressureReading
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.data.sensors.HeartRateStrap
import com.jamesellette.trailmaster.core.data.sensors.EnvironmentalSensor
import com.jamesellette.trailmaster.core.model.FieldMarker
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MarkerKind
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.Recording
import com.jamesellette.trailmaster.core.model.RecordingMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Record tab (Session 18A): start, pause, resume and stop, the live numbers and track, and recovery. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RecordViewModel @Inject constructor(
    private val recorder: Recorder,
    private val recordings: RecordingRepository,
    private val preferences: UserPreferencesRepository,
    entitlements: EntitlementRepository,
    strap: HeartRateStrap,
    private val environmental: EnvironmentalSensor,
    watchHeart: com.jamesellette.trailmaster.core.data.sensors.WatchHeart,
    private val follower: RouteFollower,
    private val alerts: NavigationAlerts,
    private val lastPosition: LastPosition,
    routes: RouteRepository,
    trails: TrailRepository,
    library: LibraryRepository,
    private val pois: PoiRepository,
    @param:ApplicationContext private val context: Context,
    /** Weather where the hiker is, for the Environment panel (Session 21A). */
    val weather: WeatherRepository,
    /** The photo journal (Session 23G). */
    private val photos: com.jamesellette.trailmaster.core.data.story.HikePhotos,
) : ViewModel() {
    /** Sea-level pressure and its 3-hour trend from the barometer (Session 21A). */
    val pressure: StateFlow<PressureReading?> = recorder.pressure
    val environmentalPaired = preferences.preferences.map { it.environmentalSensor }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val environmentalState = environmental.state

    fun showEnvironmental(on: Boolean) {
        if (!on) { environmental.release("record-screen"); return }
        viewModelScope.launch { preferences.preferences.first().environmentalSensor?.let { environmental.hold("record-screen", it) } }
    }

    override fun onCleared() = environmental.release("record-screen")

    // --- Follow mode (Session 20A) ---

    /** What's being followed, if anything (also before the recording starts: "Start hike"). */
    val following: StateFlow<FollowTarget?> = follower.target

    /** The followed line, for the map. */
    val followLine: StateFlow<FollowLine?> = follower.line

    val guidance: StateFlow<Guidance?> = follower.guidance

    /** The followed line's elevation, for the profile ahead (Session 20B). */
    val profileAhead: StateFlow<ElevationProfile?> = follower.profileFlow

    /** Turn cues, spoken cues and the battery-saving screen (Session 20B). */
    val navigation: StateFlow<NavigationSettings> = preferences.preferences.map { it.navigation }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NavigationSettings())

    /** "Fork in 200 ft, keep left." for the next cue, as the notification words it. */
    fun cueWords(g: Guidance, units: UnitFormatter): String? {
        val cue = g.cue ?: return null
        val meters = g.cueMeters ?: return null
        // At the junction itself it's "Bear right.", not "Fork in 0 ft, bear right."
        return alerts.words(Announcement.Junction(cue, meters, soon = meters > Announcer.NOW_METERS), units, spoken = false)
    }

    /** "Ford ahead in 0.3 mi." for the next difficult section. */
    fun sectionWords(g: Guidance, units: UnitFormatter): String? {
        val w = g.section ?: return null
        return alerts.words(Announcement.Section(w, g.sectionMeters ?: 0.0), units, spoken = false)
    }

    /** "Ford", "Scramble, grade T3": the section being walked. */
    fun sectionName(g: Guidance): String? = g.section?.let(alerts::hazardName)

    /** Saved routes and trails, to pick one to follow. */
    val followChoices: StateFlow<List<FollowTarget>> = combine(
        routes.observeRoutes(),
        trails.observeSavedTrails(SavedList.WISHLIST),
        trails.observeSavedTrails(SavedList.DONE),
    ) { r, wish, done ->
        r.sortedByDescending { it.updatedAt }.map { FollowTarget(FollowKind.ROUTE, it.id.toString(), it.name) } +
            (wish + done).distinctBy { it.id }.map { FollowTarget(FollowKind.TRAIL, it.id, it.name) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Places to head for: this hike's markers, saved places, the followed line's waypoints. */
    val pointChoices: StateFlow<List<NamedPoint>> = combine(
        recorder.state.map { (it as? RecorderState.Active)?.recordingId }.distinctUntilChanged()
            .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else recordings.observeMarkers(id) },
        library.observePlaces(),
        follower.line,
    ) { markers, places, line ->
        markers.map { NamedPoint(it.label, it.point) } +
            line?.waypoints.orEmpty() +
            places.sortedByDescending { it.createdAt }.map { NamedPoint(it.name, it.point) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _nearby = MutableStateFlow<List<Pair<NamedPoint, Double>>>(emptyList())

    /** Water, camps, shelters and trailheads near where you are, nearest first, for "Go to a point". */
    val nearbyPoints: StateFlow<List<Pair<NamedPoint, Double>>> = _nearby.asStateFlow()

    fun loadNearby() {
        viewModelScope.launch {
            val here = lastPosition.latest()?.point ?: return@launch
            val d = NEARBY_DEGREES
            val area = BoundingBox((here.latitude - d).coerceAtLeast(-90.0), (here.longitude - d).coerceAtLeast(-180.0), (here.latitude + d).coerceAtMost(90.0), (here.longitude + d).coerceAtMost(180.0))
            _nearby.value = runCatching { pois.poisInArea(area, NEARBY_CATEGORIES, limit = 300).first() }.getOrDefault(emptyList())
                .map { poi -> NamedPoint(poi.name.ifBlank { context.getString(categoryName(poi.category)) }, poi.point) to distanceMeters(here, poi.point) }
                .sortedBy { it.second }
                .take(NEARBY_LIMIT)
        }
    }

    fun follow(target: FollowTarget) {
        viewModelScope.launch { follower.follow(target) }
    }

    fun stopFollowing() {
        viewModelScope.launch { follower.stop() }
    }

    fun returnToStart(name: String) {
        val active = recorder.state.value as? RecorderState.Active ?: return
        viewModelScope.launch { follower.returnToStart(active.recordingId, name) }
    }

    fun goTo(point: NamedPoint) = follow(FollowTarget(FollowKind.POINT, "", point.name, point = point.point))

    /** The best position the phone has, for "Share my position". */
    suspend fun lastPosition(): TimedPosition? = lastPosition.latest()

    init {
        // The line's elevation, measured on the phone, makes the time to finish allow for the climbs.
        viewModelScope.launch {
            follower.line.collectLatest { line ->
                if (line == null || line.points.size < 2) return@collectLatest
                val profile = runCatching { TrailElevation.profile(context, line.points, slopes = RouteWarnings.avalancheSeasonNow()) }.getOrNull()
                follower.setProfile(line, profile)
            }
        }
    }

    val state: StateFlow<RecorderState> = recorder.state

    /** The recording just stopped, to open its page. */
    val finished: StateFlow<Long?> = recorder.finished

    val mode: StateFlow<RecordingMode> = preferences.preferences.map { it.recordingMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingMode.HIGH_ACCURACY)

    /** The stats sheet's height and its Peek stats (Session 23C2), kept between hikes. */
    val sheet: StateFlow<SheetHeight?> = preferences.preferences.map<_, SheetHeight?> { it.hikeSheet }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val peekStats: StateFlow<List<HikeStat>> = preferences.preferences.map { it.peekStats }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HikeStat.DEFAULT_PEEK)

    fun setSheet(height: SheetHeight) {
        viewModelScope.launch { preferences.setHikeSheet(height) }
    }

    fun togglePeekStat(stat: HikeStat) {
        viewModelScope.launch { preferences.setPeekStats(HikeStat.toggle(peekStats.value, stat)) }
    }

    val batteryPromptShown: StateFlow<Boolean> = preferences.preferences.map { it.batteryPromptShown }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val layers: StateFlow<LayerSelection?> = combine(preferences.preferences, entitlements.tier) { prefs, tier ->
        prefs.mapLayers.allowedFor(tier)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The track so far, one list per segment, for the map. */
    val segments: StateFlow<List<List<GeoPoint>>> = state
        .map { (it as? RecorderState.Active)?.recordingId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else recordings.observeTrackPoints(id).map { points -> points.groupBy { it.segment }.toSortedMap().values.map { seg -> seg.map { it.point } } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Field markers on the recording (Session 18B). */
    val markers: StateFlow<List<FieldMarker>> = state
        .map { (it as? RecorderState.Active)?.recordingId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else recordings.observeMarkers(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The strap and the settings behind the Physical panel (Session 19B). */
    val physicalSetup: StateFlow<PhysicalSetup> = combine(strap.state, preferences.preferences, watchHeart.live) { strapState, prefs, watchBpm ->
        PhysicalSetup(watchBpm = watchBpm, strap = strapState, strapPaired = prefs.heartRateStrap != null, maxHeartRate = prefs.maxHeartRate, weightSet = prefs.bodyWeightKg != null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhysicalSetup())

    /** Physical activity was allowed mid-hike: start counting steps. */
    fun stepsAllowed() = recorder.refreshSensors()

    /** True or magnetic north, for the heading. */
    val north: StateFlow<NorthReference> = preferences.preferences.map { it.northReference }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NorthReference.TRUE)

    /** Photos taken on this hike so far (Session 23G). */
    val photoCount: StateFlow<Int> = state
        .map { (it as? RecorderState.Active)?.recordingId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else photos.observe(id) }
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Where the camera app should save a photo for this hike, or null when nothing is being recorded. */
    fun newPhotoFile(): java.io.File? = (state.value as? RecorderState.Active)?.recordingId?.let(photos::newCameraFile)

    /** The camera app came back: keep the photo, placed where the hiker is now, or drop an empty file. */
    fun photoTaken(file: java.io.File, saved: Boolean) {
        val active = state.value as? RecorderState.Active
        val id = active?.recordingId
        viewModelScope.launch {
            if (!saved || id == null) file.delete() else photos.addTaken(id, file, active.stats.position)
        }
    }

    /** Drops a marker where you are; [onDone] gets whether there was a position to drop it at. */
    fun dropMarker(kind: MarkerKind, label: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch { onDone(recorder.dropMarker(kind, label)) }
    }

    private val _unfinished = MutableStateFlow<Recording?>(null)

    /** A recording interrupted by a kill or a restart, to resume or finish. */
    val unfinished: StateFlow<Recording?> = _unfinished.asStateFlow()

    init {
        refreshUnfinished()
    }

    fun refreshUnfinished() {
        viewModelScope.launch { _unfinished.value = recorder.unfinished() }
    }

    fun setMode(mode: RecordingMode) {
        viewModelScope.launch { preferences.setRecordingMode(mode) }
    }

    fun start() {
        _unfinished.value = null
        recorder.start(mode.value)
    }

    fun pause() = recorder.pause()

    fun resume() = recorder.resume()

    fun stop() = recorder.stop()

    /** Carries on the interrupted recording, with a gap where it stopped. */
    fun resumeUnfinished(recording: Recording) {
        _unfinished.value = null
        recorder.start(mode.value, resumeId = recording.id)
    }

    /** Keeps the interrupted recording as it is and finishes it. */
    fun finishUnfinished(recording: Recording) {
        viewModelScope.launch {
            recorder.finishUnfinished(recording.id)
            _unfinished.value = null
        }
    }

    fun consumeFinished() = recorder.consumeFinished()

    fun batteryPromptDone() {
        viewModelScope.launch { preferences.setBatteryPromptShown() }
    }

    private companion object {
        /** About 3 km around. */
        const val NEARBY_DEGREES = 0.03
        const val NEARBY_LIMIT = 12
        val NEARBY_CATEGORIES = setOf(
            PoiCategory.DRINKING_WATER, PoiCategory.SPRING, PoiCategory.BACKCOUNTRY_CAMPSITE, PoiCategory.SHELTER,
            PoiCategory.TRAILHEAD_PARKING, PoiCategory.RANGER_STATION, PoiCategory.FIRE_LOOKOUT, PoiCategory.PEAK,
        )

        fun categoryName(c: PoiCategory): Int = when (c) {
            PoiCategory.DRINKING_WATER -> R.string.follow_poi_water
            PoiCategory.SPRING -> R.string.follow_poi_spring
            PoiCategory.BACKCOUNTRY_CAMPSITE -> R.string.follow_poi_campsite
            PoiCategory.SHELTER -> R.string.follow_poi_shelter
            PoiCategory.TRAILHEAD_PARKING -> R.string.follow_poi_trailhead
            PoiCategory.RANGER_STATION -> R.string.follow_poi_ranger
            PoiCategory.FIRE_LOOKOUT -> R.string.follow_poi_lookout
            PoiCategory.PEAK -> R.string.follow_poi_peak
            else -> R.string.follow_poi_place
        }
    }
}
