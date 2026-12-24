/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.trails

import kotlinx.coroutines.launch
import com.jamesellette.trailmaster.feature.map.ElevationProfileCard
import com.jamesellette.trailmaster.feature.map.LoadedProfile
import com.jamesellette.trailmaster.feature.map.ProfileState
import com.jamesellette.trailmaster.feature.map.PROFILE_CHART_TAG
import com.jamesellette.trailmaster.feature.map.ExportSheet
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeTime
import com.jamesellette.trailmaster.core.model.OfflineRegion
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailForm
import com.jamesellette.trailmaster.core.model.VerificationStatus
import com.jamesellette.trailmaster.core.model.form
import com.jamesellette.trailmaster.core.model.hikeAscentMeters
import com.jamesellette.trailmaster.core.model.hikeLengthMeters
import com.jamesellette.trailmaster.core.model.openStreetMapUrl
import com.jamesellette.trailmaster.core.ui.component.DifficultyBadge
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import com.jamesellette.trailmaster.feature.map.PoiIcon
import com.jamesellette.trailmaster.feature.map.TrailPreviewMap
import com.jamesellette.trailmaster.feature.map.label
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.jamesellette.trailmaster.feature.map.R as MapR

const val TRAIL_SCREEN_TAG = "screen:trail"
const val TRAIL_GROUP_HIKE_TAG = "trail:groupHike"
const val TRAIL_WISHLIST_TAG = "trail:wishlist"
const val TRAIL_COLLECT_TAG = "trail:collect"
const val TRAIL_SHARE_TAG = "trail:share"
const val TRAIL_PERMITS_TAG = "trail:permits"
const val TRAIL_STATE_PARKS_TAG = "trail:state-parks"
const val TRAIL_PARK_PLACES_TAG = "trail:park-places"
const val TRAIL_DONE_TAG = "trail:done"
const val TRAIL_DOWNLOAD_TAG = "trail:download"
const val TRAIL_DIRECTIONS_TAG = "trail:directions"
const val TRAIL_FLYOVER_TAG = "trail:flyover"
const val TRAIL_PROFILE_TAG = PROFILE_CHART_TAG
const val TRAIL_EXPORT_TAG = "trail:export"
const val TRAIL_LOOP_TAG = "trail:loop"
const val TRAIL_PART_OF_TAG = "trail:partOf"

/**
 * Everything needed to decide on a trail: where it goes, how long and steep it is, its rules,
 * what lives near it, and buttons to save it, download it, drive to it or fly over it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrailScreen(
    onBack: () -> Unit,
    /** The trail's corridor is in the offline draft: open the download screen. */
    onDownload: () -> Unit,
    /** Open the Offline tab, where an existing download is listed. */
    onOpenOffline: () -> Unit,
    onFlyover: (Trail) -> Unit,
    onOpenRoute: (String) -> Unit = {},
    /** Generate a Hike from the trail's start (Session 17B). */
    onGenerateHike: (com.jamesellette.trailmaster.core.model.GeoPoint) -> Unit = {},
    /** Start hike (Session 20A): the trail is being followed; open the Record tab to start recording. */
    onStartHike: () -> Unit = {},
    /** Start a group hike (Session X4) with this trail (by id) filled in. Pro is checked on that screen. */
    onGroupHike: (String) -> Unit = {},
    /** Opens the hike that finished this trail (Session 23G). */
    onOpenRecording: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: TrailViewModel = hiltViewModel(),
    nameViewModel: TrailNameViewModel = hiltViewModel(),
) {
    val state by viewModel.trail.collectAsStateWithLifecycle()
    val title = (state as? TrailState.Loaded)?.trail?.name.orEmpty()
    Scaffold(
        modifier = modifier.testTag(TRAIL_SCREEN_TAG),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(MapR.drawable.ic_arrow_back), contentDescription = stringResource(R.string.trail_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                TrailState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                TrailState.Missing -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(Spacing.xl),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    Text(stringResource(R.string.trail_missing), style = MaterialTheme.typography.bodyLarge)
                    FilledTonalButton(onClick = onOpenOffline) { Text(stringResource(R.string.trail_open_offline)) }
                }
                is TrailState.Loaded -> TrailPage(s.trail, viewModel, nameViewModel, onDownload, onOpenOffline, onFlyover, onOpenRoute, onGenerateHike, onStartHike, onGroupHike, onOpenRecording)
            }
        }
    }
}

@Composable
private fun TrailPage(
    trail: Trail,
    viewModel: TrailViewModel,
    nameViewModel: TrailNameViewModel,
    onDownload: () -> Unit,
    onOpenOffline: () -> Unit,
    onFlyover: (Trail) -> Unit,
    onOpenRoute: (String) -> Unit,
    onGenerateHike: (com.jamesellette.trailmaster.core.model.GeoPoint) -> Unit,
    onStartHike: () -> Unit,
    onGroupHike: (String) -> Unit,
    onOpenRecording: (Long) -> Unit,
) {
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val saved by viewModel.savedLists.collectAsStateWithLifecycle()
    val download by viewModel.download.collectAsStateWithLifecycle()
    val species by viewModel.species.collectAsStateWithLifecycle()
    val partOf by viewModel.partOf.collectAsStateWithLifecycle()
    val along by viewModel.alongTrail.collectAsStateWithLifecycle()
    val hazardsAlong by viewModel.hazardsAlong.collectAsStateWithLifecycle()
    val waterAlong by viewModel.waterAlong.collectAsStateWithLifecycle()
    val facilities by viewModel.facilities.collectAsStateWithLifecycle()
    val statePark by viewModel.statePark.collectAsStateWithLifecycle()
    val parkPlaces by viewModel.parkPlaces.collectAsStateWithLifecycle()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var openHazard by remember { mutableStateOf<String?>(null) }
    openHazard?.let { id -> com.jamesellette.trailmaster.feature.map.HazardSheet(id, onDismiss = { openHazard = null }) }
    var cursor by remember(trail.id) { mutableStateOf<GeoPoint?>(null) }
    var gaps by remember(trail.id) { mutableStateOf<List<List<GeoPoint>>>(emptyList()) }
    var exporting by remember { mutableStateOf(false) }
    // Session 23D: which collections the trail is in.
    var collecting by remember { mutableStateOf(false) }
    if (collecting) {
        com.jamesellette.trailmaster.feature.map.CollectionPickerSheet(listOf(com.jamesellette.trailmaster.core.model.ItemRef.trail(trail.id)), onDismiss = { collecting = false })
    }
    if (exporting) {
        ExportSheet(title = trail.name, onDismiss = { exporting = false }) { format -> viewModel.export(trail, format) }
    }
    // Session 22C: "Suggest a name" / "Suggest a name change".
    val naming by nameViewModel.state.collectAsStateWithLifecycle()
    var nameSheet by remember { mutableStateOf(false) }
    if (nameSheet) TrailNameSheet(trail, naming, nameViewModel, onDismiss = { nameSheet = false })
    val context = LocalContext.current
    LaunchedEffect(trail) { viewModel.loadProfile(trail) }

    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item {
            TrailPreviewMap(
                trail = trail,
                layers = layers,
                cursor = cursor,
                gaps = gaps,
                modifier = Modifier.fillMaxWidth().height(240.dp),
            )
        }
        item {
            Column {
                Header(trail, naming, onSuggestName = { nameSheet = true })
                // Session 23G: how much of it your hikes have walked, or the hike that finished it.
                progress?.let { p -> TrailProgressLine(p, viewModel, onOpenRecording) }
            }
        }
        item {
            com.jamesellette.trailmaster.feature.map.StartHikeButton(
                target = com.jamesellette.trailmaster.core.model.FollowTarget(com.jamesellette.trailmaster.core.model.FollowKind.TRAIL, trail.id, trail.name),
                line = trail.geometry,
                startHike = viewModel.startHike,
                onStarted = onStartHike,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
            // In the same item, so the weather and conditions cards keep their places for the summary's links.
            OutlinedButton(
                onClick = { onGroupHike(trail.id) },
                enabled = trail.geometry.size >= 2,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs).fillMaxWidth().testTag(TRAIL_GROUP_HIKE_TAG),
            ) { Text(stringResource(R.string.trail_group_hike)) }
        }
        item {
            // Session 23F: everything the app knows about conditions, in one card; lines open their details.
            com.jamesellette.trailmaster.feature.map.ConditionsSummaryCard(
                line = trail.geometry,
                inNationalPark = trail.landManager == com.jamesellette.trailmaster.core.model.LandManager.NATIONAL_PARK,
                hazardsAlong = hazardsAlong,
                waterAlong = waterAlong,
                onDetail = { d ->
                    when (d) {
                        is com.jamesellette.trailmaster.feature.map.SummaryDetail.Hazard -> openHazard = d.id
                        com.jamesellette.trailmaster.feature.map.SummaryDetail.Weather -> scope.launch { listState.animateScrollToItem(WEATHER_ITEM) }
                        com.jamesellette.trailmaster.feature.map.SummaryDetail.Conditions -> scope.launch { listState.animateScrollToItem(CONDITIONS_ITEM) }
                        is com.jamesellette.trailmaster.feature.map.SummaryDetail.Link -> Unit
                    }
                },
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
            // Session 23H (Pro): "Looks good today" or "Check first", with its reasons. In the same item, so the
            // weather and conditions cards keep their places for the summary's links.
            val high = (profile as? com.jamesellette.trailmaster.feature.map.ProfileState.Loaded)?.profile?.maxElevation
            com.jamesellette.trailmaster.feature.map.GoodTodayCard(
                line = trail.geometry,
                difficulty = trail.difficulty,
                highestMeters = high,
                inNationalPark = trail.landManager == com.jamesellette.trailmaster.core.model.LandManager.NATIONAL_PARK,
                branches = trail.branches,
                overnight = com.jamesellette.trailmaster.core.model.GoodToday.overnight(trail),
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        item {
            // Session 20B: whether it all works with no signal.
            com.jamesellette.trailmaster.feature.map.ReadinessCard(
                name = trail.name,
                line = trail.geometry,
                readiness = viewModel.startHike.readiness,
                onGaps = { g -> gaps = g },
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        item {
            // Session 21A: the forecast, alerts, sun and UV, and what to watch for this time of year.
            val watchFor = remember(species) { com.jamesellette.trailmaster.core.model.WatchFor.of(species, java.time.LocalDate.now().month) }
            com.jamesellette.trailmaster.feature.map.WeatherCard(
                line = trail.geometry,
                weather = viewModel.startHike.weather,
                watchFor = watchFor,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        item {
            // Session D01: tide-limited sections on it and the day's tides, offline.
            com.jamesellette.trailmaster.feature.map.TideCard(
                line = trail.geometry,
                branches = trail.branches,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        item {
            // Session 21B: fires, avalanche forecast, snow and streams along it.
            // Session X6: the fire restrictions line names who to ask where no source publishes them.
            val manager = trail.landManager.takeIf {
                it != com.jamesellette.trailmaster.core.model.LandManager.UNKNOWN && it != com.jamesellette.trailmaster.core.model.LandManager.OTHER
            }?.let { stringResource(it.labelRes) }
            com.jamesellette.trailmaster.feature.map.ConditionsCard(
                line = trail.geometry,
                hazards = viewModel.startHike.hazards,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                landManager = manager,
            )
        }
        if (hazardsAlong.isNotEmpty()) {
            // Session 23: what hikers reported along it, near the top, where it decides the day.
            item {
                Section(stringResource(R.string.trail_hazards)) {
                    com.jamesellette.trailmaster.feature.map.HazardsAlong(hazardsAlong, onOpen = { openHazard = it })
                    Text(
                        stringResource(R.string.trail_hazards_how),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (partOf.isNotEmpty()) {
            item {
                Column(Modifier.padding(horizontal = Spacing.l)) {
                    partOf.forEach { route ->
                        FilledTonalButton(onClick = { onOpenRoute(route.id) }, modifier = Modifier.testTag(TRAIL_PART_OF_TAG)) {
                            Text(stringResource(R.string.trail_part_of, route.name))
                        }
                    }
                }
            }
        }
        item {
            Actions(
                saved = saved,
                download = download,
                onSave = viewModel::setSaved,
                onDownload = {
                    if (download == null || download?.status == DownloadStatus.FAILED) {
                        if (viewModel.prepareDownload(trail)) onDownload()
                    } else {
                        onOpenOffline()
                    }
                },
                onDirections = { openDirections(context, trail) },
                onFlyover = { onFlyover(trail) },
                onExport = { exporting = true },
                onLoop = { onGenerateHike(trail.start) },
                onCollect = { collecting = true },
                onShare = { shareTrail(context, trail) },
            )
        }
        item { HikeStats(trail, (profile as? ProfileState.Loaded)?.profile?.maxElevation) }
        item {
            Section(stringResource(R.string.trail_profile)) {
                ElevationProfileCard(
                    state = profile,
                    onCursor = { cursor = it?.point },
                    onRetry = { viewModel.loadProfile(trail, force = true) },
                )
            }
        }
        item {
            val waterRoute = remember(trail.geometry, trail.lengthMeters) {
                com.jamesellette.trailmaster.core.model.WaterRoute.of(trail.geometry, trail.lengthMeters)
            }
            com.jamesellette.trailmaster.feature.map.WaterIntelligenceCard(
                route = waterRoute,
                profile = (profile as? ProfileState.Loaded)?.profile,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
            )
        }
        if (along.isNotEmpty()) {
            item { Section(stringResource(R.string.trail_along)) { AlongTrail(along, waterAlong.associate { it.poi.id to it.report }) } }
        }
        item { Section(stringResource(R.string.trail_about)) { About(trail, facilities, statePark, parkPlaces) } }
        item { Section(stringResource(R.string.trail_wildlife)) { WildlifeSection(species) } }
        item { Spacer(Spacing.xxl) }
    }
}

@Composable
private fun Header(trail: Trail, naming: TrailNameUiState, onSuggestName: () -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(trail.name, style = MaterialTheme.typography.headlineSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            DifficultyBadge(trail.difficulty)
            Text(
                stringResource(trail.landManager.labelRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SuggestNameRow(trail, naming, onOpen = onSuggestName)
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun Actions(
    saved: Set<SavedList>,
    download: OfflineRegion?,
    onSave: (SavedList, Boolean) -> Unit,
    onDownload: () -> Unit,
    onDirections: () -> Unit,
    onFlyover: () -> Unit,
    onExport: () -> Unit,
    onLoop: () -> Unit,
    onCollect: () -> Unit = {},
    onShare: () -> Unit = {},
) {
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        val wished = SavedList.WISHLIST in saved
        ActionButton(
            icon = if (wished) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border,
            label = stringResource(if (wished) R.string.trail_saved_wishlist else R.string.trail_save_wishlist),
            selected = wished,
            onClick = { onSave(SavedList.WISHLIST, !wished) },
            tag = TRAIL_WISHLIST_TAG,
        )
        val done = SavedList.DONE in saved
        ActionButton(
            icon = if (done) R.drawable.ic_check_circle else R.drawable.ic_check_circle_outline,
            label = stringResource(if (done) R.string.trail_saved_done else R.string.trail_save_done),
            selected = done,
            onClick = { onSave(SavedList.DONE, !done) },
            tag = TRAIL_DONE_TAG,
        )
        val (downloadIcon, downloadLabel) = when (download?.status) {
            null -> R.drawable.ic_download to stringResource(R.string.trail_download)
            DownloadStatus.COMPLETE -> R.drawable.ic_download_done to stringResource(R.string.trail_downloaded)
            DownloadStatus.DOWNLOADING -> R.drawable.ic_download to stringResource(R.string.trail_downloading, (download.progress * 100).toInt())
            DownloadStatus.QUEUED -> R.drawable.ic_download to stringResource(R.string.trail_download_queued)
            DownloadStatus.PAUSED -> R.drawable.ic_download to stringResource(R.string.trail_download_paused)
            DownloadStatus.FAILED -> R.drawable.ic_download to stringResource(R.string.trail_download_failed)
        }
        ActionButton(downloadIcon, downloadLabel, selected = download?.status == DownloadStatus.COMPLETE, onClick = onDownload, tag = TRAIL_DOWNLOAD_TAG)
        ActionButton(R.drawable.ic_directions, stringResource(R.string.trail_directions), selected = false, onClick = onDirections, tag = TRAIL_DIRECTIONS_TAG)
        ActionButton(MapR.drawable.ic_terrain, stringResource(R.string.trail_flyover), selected = false, onClick = onFlyover, tag = TRAIL_FLYOVER_TAG)
        ActionButton(R.drawable.ic_open_in_new, stringResource(R.string.trail_export), selected = false, onClick = onExport, tag = TRAIL_EXPORT_TAG)
        ActionButton(MapR.drawable.ic_replay, stringResource(R.string.trail_loop), selected = false, onClick = onLoop, tag = TRAIL_LOOP_TAG)
        ActionButton(MapR.drawable.ic_add, stringResource(MapR.string.collections_add_one), selected = false, onClick = onCollect, tag = TRAIL_COLLECT_TAG)
        ActionButton(R.drawable.ic_open_in_new, stringResource(R.string.trail_share), selected = false, onClick = onShare, tag = TRAIL_SHARE_TAG)
    }
}

@Composable
private fun ActionButton(@DrawableRes icon: Int, label: String, selected: Boolean, onClick: () -> Unit, tag: String) {
    val content: @Composable () -> Unit = {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Spacer(Spacing.s)
        Text(label)
    }
    if (selected) {
        FilledTonalButton(onClick = onClick, modifier = Modifier.testTag(tag)) { content() }
    } else {
        OutlinedButton(onClick = onClick, modifier = Modifier.testTag(tag)) { content() }
    }
}

/** The hike most people do (a loop once, anything else out and back), plus the trail one way. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun HikeStats(trail: Trail, highPoint: Double?) {
    val units = TrailTheme.units
    val loop = trail.form == TrailForm.LOOP
    val minutes = HikeTime.minutes(trail.hikeLengthMeters, trail.hikeAscentMeters)
    Column(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(
            stringResource(if (loop) R.string.trail_hike_loop else R.string.trail_hike_out_and_back),
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            StatTile(stringResource(R.string.trail_stat_length), units.distance(trail.hikeLengthMeters))
            StatTile(stringResource(R.string.trail_stat_gain), units.elevation(trail.hikeAscentMeters))
            StatTile(stringResource(R.string.trail_stat_time), durationMeasurement(units.duration(minutes * 60L)))
            if (highPoint != null) StatTile(stringResource(R.string.trail_stat_high), units.elevation(highPoint))
        }
        if (!loop) {
            Text(
                stringResource(
                    R.string.trail_one_way,
                    units.distance(trail.lengthMeters).toString(),
                    units.elevation(trail.ascentMeters).toString(),
                    units.elevation(trail.descentMeters).toString(),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            stringResource(R.string.trail_time_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "2 h 05 min" as a stat tile value with no separate unit. */
private fun durationMeasurement(text: String) = com.jamesellette.trailmaster.core.model.Measurement(text, "")

@Composable
private fun About(
    trail: Trail,
    facilities: List<com.jamesellette.trailmaster.core.model.RecFacility>,
    statePark: com.jamesellette.trailmaster.core.model.StateParkAgency? = null,
    parkPlaces: List<com.jamesellette.trailmaster.core.model.NearbyParkPlace> = emptyList(),
) {
    val uriHandler = LocalUriHandler.current
    val unknown = stringResource(R.string.trail_unknown)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val meters = trail.transitMeters
        if (meters != null && trail.transitRoutes != null) {
            Text(stringResource(R.string.trail_transit, trail.transitRoutes.orEmpty(), TrailTheme.units.distance(meters.toDouble()).toString()))
            Text(stringResource(R.string.trail_transit_note), style = MaterialTheme.typography.bodySmall)
        }
        if (trail.description.isNotBlank() && trail.wikipedia?.repeats(trail.description) != true) {
            Text(trail.description, style = MaterialTheme.typography.bodyLarge)
        }
        // Session D06: the opening of the trail's Wikipedia article, with the article and licence.
        trail.wikipedia?.let { com.jamesellette.trailmaster.core.ui.component.WikiSummaryBlock(it) }
        Fact(stringResource(R.string.trail_fact_land), stringResource(trail.landManager.labelRes))
        // Session SP1: the state's park agency on state park land. The name ships in the app; the links need signal.
        statePark?.let { agency -> StateParkLinks(agency) }
        Fact(
            stringResource(R.string.trail_fact_verified),
            stringResource(if (trail.verificationStatus == VerificationStatus.VERIFIED) R.string.trail_verified_yes else R.string.trail_verified_no),
        )
        Fact(
            stringResource(R.string.trail_fact_dogs),
            when (trail.dogsAllowed) {
                true -> stringResource(R.string.trail_dogs_yes)
                false -> stringResource(R.string.trail_dogs_no)
                null -> unknown
            },
        )
        Fact(
            stringResource(R.string.trail_fact_permit),
            when (trail.permitRequired) {
                true -> stringResource(R.string.trail_permit_yes)
                false -> stringResource(R.string.trail_permit_no)
                null -> unknown
            },
        )
        // Session SP2: a campground the park lists and Recreation.gov sells is shown once, with the park's details.
        val matched = parkPlaces.mapNotNull { p -> com.jamesellette.trailmaster.core.model.ParkPlaces.recreationGovId(p.poi)?.let { "ridb:c$it" } }.toSet()
        val federal = facilities.filterNot { it.id in matched }
        val entrance = federal.firstOrNull { it.isPermit }
        val permitUrl = entrance?.url ?: com.jamesellette.trailmaster.core.model.Permits.recreationGovUrl(trail)
        permitUrl?.let { url ->
            TextButton(onClick = { uriHandler.openUri(url) }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding, modifier = Modifier.testTag(TRAIL_PERMITS_TAG)) {
                Text(if (entrance == null) stringResource(R.string.trail_permits_check)
                    else stringResource(R.string.trail_ridb_nearest, entrance.name, entrance.distanceKm))
                Spacer(Spacing.s)
                Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            }
        }
        if (federal.isNotEmpty()) {
            Text(stringResource(R.string.trail_rec_nearby), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.trail_ridb_credit), style = MaterialTheme.typography.bodySmall)
            federal.filterNot { it == entrance }.take(5).forEach { f ->
                val kind = stringResource(if (f.isPermit) R.string.trail_rec_permit else R.string.trail_rec_campground)
                TextButton(onClick = { uriHandler.openUri(f.url) }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                    Text(stringResource(R.string.trail_rec_line, f.name, kind, f.distanceKm), modifier = Modifier.weight(1f, fill = false))
                    Spacer(Spacing.s)
                    Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                }
            }
        }
        if (parkPlaces.isNotEmpty()) ParkPlacesNearby(parkPlaces)
        val updated = remember(trail.updatedAt) {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(trail.updatedAt.atZone(ZoneId.systemDefault()))
        }
        Fact(stringResource(R.string.trail_fact_updated), updated)
        trail.openStreetMapUrl?.let { url ->
            TextButton(onClick = { uriHandler.openUri(url) }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                Text(stringResource(R.string.trail_open_osm))
                Spacer(Spacing.s)
                Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            }
        }
        Text(
            stringResource(R.string.trail_credit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The state's park agency and its own pages: site, campsite booking, fees or passes (Session SP1). No prices. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StateParkLinks(agency: com.jamesellette.trailmaster.core.model.StateParkAgency) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.testTag(TRAIL_STATE_PARKS_TAG)) {
        Fact(stringResource(R.string.trail_fact_state_parks), agency.name)
        androidx.compose.foundation.layout.FlowRow {
            listOfNotNull(
                R.string.trail_state_park_site to agency.site,
                agency.booking?.let { R.string.trail_state_park_booking to it },
                agency.fees?.let { R.string.trail_state_park_fees to it },
            ).forEach { (label, url) ->
                TextButton(onClick = { uriHandler.openUri(url) }, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                    Text(stringResource(label))
                    Spacer(Spacing.s)
                    Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                }
            }
        }
    }
}

/**
 * Session SP2: national park visitor centers and campgrounds near the start, from the copy on the phone:
 * today's hours, or first-come sites and water. A tap opens the park's page (needs signal).
 */
@Composable
private fun ParkPlacesNearby(places: List<com.jamesellette.trailmaster.core.model.NearbyParkPlace>) {
    val uriHandler = LocalUriHandler.current
    val today = remember { java.time.LocalDate.now() }
    Column(Modifier.testTag(TRAIL_PARK_PLACES_TAG)) {
        Text(stringResource(R.string.trail_park_nearby), style = MaterialTheme.typography.titleSmall)
        places.take(5).forEach { (poi, km) ->
            val visitorCenter = poi.category == com.jamesellette.trailmaster.core.model.PoiCategory.NPS_VISITOR_CENTER
            val kind = stringResource(if (visitorCenter) R.string.trail_park_visitor_center else R.string.trail_park_campground)
            val summary = if (visitorCenter) {
                com.jamesellette.trailmaster.core.model.ParkPlaces.hoursOn(poi, today)?.let { stringResource(R.string.trail_park_today, it) }
            } else {
                listOfNotNull(
                    poi.details["first_come"]?.let { stringResource(R.string.trail_park_first_come, it) },
                    poi.details["water"]?.let { stringResource(R.string.trail_park_water, it) },
                ).joinToString(" · ").ifBlank { null }
            }
            val url = com.jamesellette.trailmaster.core.model.ParkPlaces.pageUrl(poi)
            TextButton(onClick = { url?.let(uriHandler::openUri) }, enabled = url != null, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(stringResource(R.string.trail_rec_line, poi.name, kind, km))
                    summary?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                Spacer(Spacing.s)
                Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            }
        }
        val collected = places.firstNotNullOfOrNull { it.poi.details["collected"] }?.let {
            runCatching { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(java.time.LocalDate.parse(it)) }.getOrNull()
        }
        collected?.let { Text(stringResource(R.string.trail_park_credit, it), style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(0.28f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.l)) {
        HorizontalDivider(Modifier.padding(vertical = Spacing.m))
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = Spacing.s))
        content()
    }
}

@Composable
internal fun Spacer(size: androidx.compose.ui.unit.Dp) = androidx.compose.foundation.layout.Spacer(Modifier.size(size))

/**
 * Directions to the trail's start in the user's maps app. The Google Maps directions link opens
 * the Google Maps app where it's installed, and a browser otherwise.
 */
private fun openDirections(context: Context, trail: Trail) {
    val destination = "${trail.start.latitude},${trail.start.longitude}"
    val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$destination&travelmode=driving")
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.trail_directions_none, Toast.LENGTH_SHORT).show()
    }
}

/** Water, campsites, shelters and crossings near the trail, with how far along it each one is. */
@Composable
private fun AlongTrail(
    items: List<Pair<com.jamesellette.trailmaster.core.model.Poi, com.jamesellette.trailmaster.core.model.AlongLine>>,
    water: Map<String, com.jamesellette.trailmaster.core.model.WaterReport> = emptyMap(),
) {
    val units = TrailTheme.units
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        items.take(ALONG_SHOWN).forEach { (poi, at) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                PoiIcon(poi.category, size = 24.dp)
                Column(Modifier.weight(1f)) {
                    Text(poi.name.ifBlank { stringResource(poi.category.label) }, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.trail_along_at, units.distance(at.alongMeters).toString(), stringResource(poi.category.label)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Session 23F: what the last hiker saw there.
                    water[poi.id]?.let { com.jamesellette.trailmaster.feature.map.WaterBadge(it) }
                }
            }
        }
        if (items.size > ALONG_SHOWN) {
            Text(stringResource(R.string.trail_along_more, items.size - ALONG_SHOWN), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val ALONG_SHOWN = 12

/** The trail as a link (Session 23F): opens it in the app, or a web page with its map and stats. */
private fun shareTrail(context: Context, trail: Trail) {
    val link = com.jamesellette.trailmaster.core.model.ShareLinks.link(com.jamesellette.trailmaster.core.model.ShareLinks.trail(trail))
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, trail.name).putExtra(Intent.EXTRA_TEXT, "${trail.name}\n$link")
    context.startActivity(Intent.createChooser(send, context.getString(R.string.trail_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Where the weather and conditions cards sit in the page's list, for the summary's lines. */
private const val WEATHER_ITEM = 5
private const val CONDITIONS_ITEM = 6

const val TRAIL_PROGRESS_TAG = "trail:progress"

/** "You've hiked 64% of this trail", or "Done · Oct 3, 2026 · Open the hike" (Session 23G). */
@Composable
private fun TrailProgressLine(p: com.jamesellette.trailmaster.core.model.TrailProgress, viewModel: TrailViewModel, onOpenRecording: (Long) -> Unit) {
    val percent = (p.share * 100).toInt().coerceIn(1, 100)
    Row(
        Modifier.padding(horizontal = Spacing.l).testTag(TRAIL_PROGRESS_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        val doneAt = p.doneAt
        if (doneAt != null) {
            val date = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withZone(java.time.ZoneId.systemDefault()).format(doneAt)
            Text(stringResource(R.string.trail_progress_done, date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            val hike = p.doneRecordingId
            val exists by viewModel.recordingExists(hike).collectAsStateWithLifecycle(false)
            if (hike != null && exists) TextButton(onClick = { onOpenRecording(hike) }) { Text(stringResource(R.string.trail_progress_open_hike)) }
        } else {
            Text(stringResource(R.string.trail_progress_share, percent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}