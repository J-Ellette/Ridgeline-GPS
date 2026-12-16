/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.map

import com.jamesellette.trailmaster.core.model.CoordinateParser
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.Poi
import com.jamesellette.trailmaster.core.ui.theme.LocalCoordinateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.LongDistanceSummary
import com.jamesellette.trailmaster.core.model.TrailFilter
import com.jamesellette.trailmaster.core.model.TrailForm
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.distanceMeters
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.TrailCard
import com.jamesellette.trailmaster.core.ui.component.TrailMasterBottomSheet
import com.jamesellette.trailmaster.core.ui.component.labelRes
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TouchTarget
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme

const val SEARCH_BAR_TAG = "explore:search"
const val SEARCH_FIELD_TAG = "explore:search:field"
const val SEARCH_COORDINATES_TAG = "explore:search:coordinates"
const val FILTER_BUTTON_TAG = "explore:filters"
const val FILTER_APPLY_TAG = "explore:filters:apply"
const val AREA_LIST_BUTTON_TAG = "explore:list"
const val SELECTED_CARD_TAG = "explore:selected"

/** The most trails Explore draws and lists for one view (the ones mostly in view come first). */
internal const val EXPLORE_AREA_LIMIT = 300

/** The pill at the top of Explore: opens search; the button beside it opens the filters. */
@Composable
internal fun ExploreSearchBar(filterCount: Int, onOpenSearch: () -> Unit, onOpenFilters: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Surface(
            onClick = onOpenSearch,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 3.dp,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(SEARCH_BAR_TAG),
        ) {
            Row(Modifier.padding(horizontal = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                Spacer(Modifier.width(Spacing.m))
                Text(
                    stringResource(R.string.explore_search_hint),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FilterButton(filterCount, onOpenFilters)
    }
}

@Composable
private fun FilterButton(count: Int, onClick: () -> Unit) {
    val label = if (count == 0) {
        stringResource(R.string.explore_filters)
    } else {
        pluralStringResource(R.plurals.explore_filters_on, count, count)
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (count > 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = Modifier.size(48.dp).testTag(FILTER_BUTTON_TAG),
    ) {
        Box(contentAlignment = Alignment.Center) {
            BadgedBox(badge = { if (count > 0) Badge { Text("$count") } }) {
                Icon(painterResource(R.drawable.ic_tune), contentDescription = label)
            }
        }
    }
}

/** "37 trails here": opens the list of trails in view. */
@Composable
internal fun AreaListButton(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier, fetching: List<String> = emptyList()) {
    val text = when {
        count == 0 && fetching.isNotEmpty() -> stringResource(R.string.explore_area_fetching, fetching.joinToString(" & "))
        count == 0 -> stringResource(R.string.explore_area_none)
        count >= EXPLORE_AREA_LIMIT -> stringResource(R.string.explore_area_many, EXPLORE_AREA_LIMIT)
        else -> pluralStringResource(R.plurals.explore_area_count, count, count)
    }
    Surface(
        onClick = onClick,
        enabled = count > 0,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = modifier.heightIn(min = 40.dp).testTag(AREA_LIST_BUTTON_TAG),
    ) {
        Row(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_list), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.s))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "2.4 mi away" from [origin], or null when there's no origin. */
@Composable
internal fun awayNote(trail: Trail, origin: GeoPoint?): String? {
    origin ?: return null
    val distance = TrailTheme.units.distance(distanceMeters(origin, trail.start)).toString()
    return stringResource(R.string.explore_away, distance)
}

/** The trails in view, as cards. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrailListSheet(trails: List<Trail>, origin: GeoPoint?, onTrail: (Trail) -> Unit, onDismiss: () -> Unit) {
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
        Text(
            stringResource(R.string.explore_area_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = Spacing.xl).semantics { heading() },
        )
        LazyColumn(
            contentPadding = PaddingValues(Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
            modifier = Modifier.navigationBarsPadding(),
        ) {
            items(trails, key = { it.id }) { trail ->
                TrailCard(trail, onClick = { onTrail(trail) }, note = awayNote(trail, origin))
            }
        }
    }
}

/** The picked trail, over the bottom of the map; tapping it opens the trail's page. */
@Composable
internal fun SelectedTrailCard(trail: Trail, origin: GeoPoint?, onShow: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.testTag(SELECTED_CARD_TAG)) {
        TrailCard(trail, onClick = onShow, note = awayNote(trail, origin))
        IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd)) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.explore_selected_close))
        }
    }
}

/**
 * Full-screen search: trails on the phone (offline) and, with a signal, places. Recent searches
 * show until something is typed.
 */
@Composable
internal fun ExploreSearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    trails: List<Trail>,
    places: List<Place>,
    routes: List<LongDistanceSummary>,
    onRoute: (LongDistanceSummary) -> Unit,
    pois: List<Poi>,
    onPoi: (Poi) -> Unit,
    recent: List<String>,
    origin: GeoPoint?,
    filterCount: Int,
    hasTrails: Boolean,
    onTrail: (Trail) -> Unit,
    onPlace: (Place) -> Unit,
    onOpenFilters: () -> Unit,
    onClearRecent: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.explore_search_close))
                }
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(stringResource(R.string.explore_search_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { (trails.firstOrNull())?.let(onTrail) }),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.explore_search_clear))
                            }
                        }
                    },
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).focusRequester(focus).testTag(SEARCH_FIELD_TAG),
                )
                Spacer(Modifier.width(Spacing.s))
                FilterButton(filterCount, onOpenFilters)
            }
            LazyColumn(
                contentPadding = PaddingValues(horizontal = Spacing.l, vertical = Spacing.m),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (query.isBlank()) {
                    if (recent.isNotEmpty()) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SectionTitle(stringResource(R.string.explore_recent), Modifier.weight(1f))
                                TextButton(onClick = onClearRecent) { Text(stringResource(R.string.explore_recent_clear)) }
                            }
                        }
                        items(recent, key = { "recent:$it" }) { text ->
                            SearchRow(R.drawable.ic_history, text, null) { onQueryChange(text) }
                        }
                    }
                    if (!hasTrails) item { Hint(stringResource(R.string.explore_no_trails_installed)) }
                    return@LazyColumn
                }
                // Typed coordinates in any format (Session 20B: UTM and MGRS/USNG too): go straight there.
                CoordinateParser.parse(query)?.let { point ->
                    item(key = "coordinates") {
                        SectionTitle(stringResource(R.string.explore_results_coordinates))
                        val format = LocalCoordinateFormat.current
                        val name = Coordinates.format(point, format)
                        Box(Modifier.testTag(SEARCH_COORDINATES_TAG)) {
                            SearchRow(R.drawable.ic_place, name, Coordinates.decimal(point).takeIf { it != name }) {
                                onPlace(Place(name, Coordinates.decimal(point), point))
                            }
                        }
                    }
                }
                if (routes.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.explore_results_routes)) }
                    items(routes, key = { "route:${it.id}" }) { route ->
                        val detail = route.atMile?.let { stringResource(R.string.explore_route_at_mile, mileText(it)) }
                            ?: TrailTheme.units.distance(route.lengthMeters).toString()
                        SearchRow(R.drawable.ic_hiking, route.name, detail) { onRoute(route) }
                    }
                }
                if (trails.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.explore_results_trails)) }
                    items(trails, key = { "trail:${it.id}" }) { trail ->
                        TrailCard(trail, onClick = { onTrail(trail) }, note = awayNote(trail, origin))
                    }
                }
                if (places.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.explore_results_places)) }
                    items(places, key = { "place:${it.name}:${it.point}" }) { place ->
                        SearchRow(R.drawable.ic_place, place.name, place.detail.ifBlank { null }) { onPlace(place) }
                    }
                }
                if (pois.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.explore_results_pois)) }
                    items(pois, key = { "poi:${it.id}" }) { poi ->
                        PoiSearchRow(poi, origin) { onPoi(poi) }
                    }
                }
                if (trails.isEmpty() && places.isEmpty() && routes.isEmpty() && pois.isEmpty() && CoordinateParser.parse(query) == null) {
                    item {
                        Hint(
                            when {
                                !hasTrails -> stringResource(R.string.explore_no_trails_installed)
                                filterCount > 0 -> stringResource(R.string.explore_no_results_filtered)
                                else -> stringResource(R.string.explore_no_results)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = Spacing.s).semantics { heading() },
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Spacing.s))
}

@Composable
private fun SearchRow(icon: Int, title: String, detail: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Spacing.l))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/** A preset filter limit: the value in SI units (metres or minutes) and its label number and unit. */
internal data class FilterStep<T>(val value: T, val label: String)

/** Preset limits for the filters, in round numbers of the user's units. */
internal object FilterSteps {
    private val format = java.text.NumberFormat.getIntegerInstance()

    fun lengths(system: UnitSystem): List<FilterStep<Double>> = when (system) {
        UnitSystem.IMPERIAL -> listOf(3, 6, 10, 15).map { FilterStep(it * UnitFormatter.METERS_PER_MILE, "${format.format(it)} mi") }
        else -> listOf(5, 10, 15, 25).map { FilterStep(it * 1000.0, "${format.format(it)} km") }
    }

    fun ascents(system: UnitSystem): List<FilterStep<Double>> = when (system) {
        UnitSystem.IMPERIAL -> listOf(500, 1000, 1500, 3000).map { FilterStep(it / UnitFormatter.FEET_PER_METER, "${format.format(it)} ft") }
        else -> listOf(150, 300, 500, 1000).map { FilterStep(it.toDouble(), "${format.format(it)} m") }
    }

    val minutes: List<FilterStep<Int>> = listOf(1, 2, 4, 8).map { FilterStep(it * 60, "$it h") }
}

/**
 * The filters. Changes apply as they're made (the map and list update behind the sheet);
 * [resultCount] is how many trails in view pass them.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FilterSheet(
    filter: TrailFilter,
    hasPermitData: Boolean,
    resultCount: Int,
    onChange: (TrailFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val system = TrailTheme.units.unitSystem
    TrailMasterBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            BottomSheetBody(stringResource(R.string.explore_filters)) {
                FilterGroup(stringResource(R.string.filter_length)) {
                    FilterSteps.lengths(system).forEach { step ->
                        Chip(stringResource(R.string.filter_under, step.label), filter.maxLengthMeters == step.value) {
                            onChange(filter.copy(maxLengthMeters = step.value.takeUnless { filter.maxLengthMeters == it }))
                        }
                    }
                }
                FilterGroup(stringResource(R.string.filter_time)) {
                    FilterSteps.minutes.forEach { step ->
                        Chip(stringResource(R.string.filter_under, step.label), filter.maxMinutes == step.value) {
                            onChange(filter.copy(maxMinutes = step.value.takeUnless { filter.maxMinutes == it }))
                        }
                    }
                }
                Text(
                    stringResource(R.string.filter_time_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterGroup(stringResource(R.string.filter_gain)) {
                    FilterSteps.ascents(system).forEach { step ->
                        Chip(stringResource(R.string.filter_under, step.label), filter.maxAscentMeters == step.value) {
                            onChange(filter.copy(maxAscentMeters = step.value.takeUnless { filter.maxAscentMeters == it }))
                        }
                    }
                }
                FilterGroup(stringResource(R.string.filter_shape)) {
                    TrailForm.entries.forEach { form ->
                        Chip(stringResource(form.labelRes), form in filter.forms) { onChange(filter.copy(forms = filter.forms.toggle(form))) }
                    }
                }
                FilterGroup(stringResource(R.string.filter_difficulty)) {
                    Difficulty.entries.forEach { d ->
                        Chip(stringResource(d.labelRes), d in filter.difficulties) {
                            onChange(filter.copy(difficulties = filter.difficulties.toggle(d)))
                        }
                    }
                }
                FilterGroup(stringResource(R.string.filter_land)) {
                    TrailFilter.OFFERED_LAND_MANAGERS.forEach { m ->
                        Chip(stringResource(m.labelRes), m in filter.landManagers) {
                            onChange(filter.copy(landManagers = filter.landManagers.toggle(m)))
                        }
                    }
                }
                HorizontalDivider()
                SwitchRow(stringResource(R.string.filter_dogs), stringResource(R.string.filter_dogs_note), filter.dogsAllowed) {
                    onChange(filter.copy(dogsAllowed = it))
                }
                SwitchRow(stringResource(R.string.filter_car_free), stringResource(R.string.filter_transit_note), filter.carFree) {
                    onChange(filter.copy(carFree = it))
                }
                if (hasPermitData || filter.noPermit) {
                    SwitchRow(stringResource(R.string.filter_no_permit), stringResource(R.string.filter_permit_note), filter.noPermit) {
                        onChange(filter.copy(noPermit = it))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onChange(TrailFilter()) }, enabled = !filter.isEmpty) {
                        Text(stringResource(R.string.filter_clear))
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onDismiss, modifier = Modifier.testTag(FILTER_APPLY_TAG)) {
                        Text(
                            if (resultCount >= EXPLORE_AREA_LIMIT) {
                                stringResource(R.string.filter_show_many, EXPLORE_AREA_LIMIT)
                            } else {
                                pluralStringResource(R.plurals.filter_show, resultCount, resultCount)
                            },
                        )
                    }
                }
            }
        }
    }
}

private val TrailForm.labelRes: Int
    get() = when (this) {
        TrailForm.LOOP -> R.string.filter_form_loop
        TrailForm.LINE -> R.string.filter_form_line
    }

private fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterGroup(title: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) { chips() }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
    )
}

@Composable
private fun SwitchRow(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) }
            .semantics { toggleableState = ToggleableState(checked) }
            .padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A POI in search results: its symbol, name, kind, elevation and how far away. */
@Composable
private fun PoiSearchRow(poi: Poi, origin: GeoPoint?, onClick: () -> Unit) {
    val units = TrailTheme.units
    val detail = listOfNotNull(
        stringResource(poi.category.label),
        poi.point.elevationMeters?.let { units.elevation(it).toString() },
        origin?.let { stringResource(R.string.explore_away, units.distance(distanceMeters(it, poi.point)).toString()) },
    ).joinToString(" · ")
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TouchTarget.min)
            .clickable(onClick = onClick)
            .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        PoiIcon(poi.category, size = 28.dp)
        Column {
            Text(poi.name, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A trail mile as hikers write it: "702" or "702.5". */
fun mileText(mile: Double): String = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(mile)
