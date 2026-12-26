/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.jamesellette.trailmaster.R
import kotlinx.serialization.Serializable

// Type-safe navigation routes. Detail screens (trail page, route editor, ...) get their own
// @Serializable routes with arguments as features land.
@Serializable data object ExploreRoute
@Serializable data object PlanRoute
@Serializable data object RecordRoute
@Serializable data object OfflineRoute
@Serializable data object ProfileRoute

/** The 3D terrain view, opened from Explore at the map's current camera, from a trail page to fly over [trailId], or
 * from a long-distance route to fly one stage ([routeId] from [fromMeters] to [toMeters], walked backwards if [reversed]). */
@Serializable data class Terrain3DRoute(
    val lat: Double,
    val lon: Double,
    val zoom: Double,
    val bearing: Double,
    val trailId: String? = null,
    val routeId: String? = null,
    val fromMeters: Double = 0.0,
    val toMeters: Double = 0.0,
    val reversed: Boolean = false,
)

/** A long-distance route's page. */
@Serializable data class RoutePageRoute(val routeId: String, val mile: Double = -1.0)

/** A trail's page. */
@Serializable data class TrailRoute(val trailId: String)

/** Importing a GPS file from another app ([uri] from "Open with", the share sheet or the file picker). */
@Serializable data class ImportRoute(val uri: String)

/** Generate a Hike (Session 17B) from a point; without one (the defaults, out of range) from the user's location. */
/** [path]: a tapped path's line, polyline-encoded, for the loop to follow (Session 22B); empty for none. */
@Serializable data class GenerateHikeRoute(val lat: Double = 999.0, val lon: Double = 999.0, val path: String = "")

/** A saved route or recording in the Plan tab's library ([kind] is ROUTE or RECORDING). */
@Serializable data class LibraryItemRoute(val kind: String, val id: Long)

/** A multi-day expedition (Session E02): Prepare, On trail and Journal. */
@Serializable data class ExpeditionRoute(val id: Long)

/** A trail or route share link opened in the app (Session 23F): the whole link, details in its "#" part. */
@Serializable data class SharedLinkRoute(val url: String)

/** How to export from other hiking apps. */
@Serializable data object SwitchingGuideRoute

/** Settings (Session 23C4): the list of groups, or one group's page. */
@Serializable data class SettingsRoute(val group: String = "")

/** The route editor (Session 15): a new route when [routeId] is 0. Route here (Session 23D) starts a new one
 * from ([fromLat], [fromLon]) to ([toLat], [toLon]); out-of-range values (the defaults) mean none. */
@Serializable data class RouteEditorRoute(
    val routeId: Long = 0,
    val aiName: String? = null,
    val aiLine: String? = null,
    val fromLat: Double = 999.0,
    val fromLon: Double = 999.0,
    val toLat: Double = 999.0,
    val toLon: Double = 999.0,
)

/** A collection (Session 23D). */
@Serializable data class CollectionRoute(val id: Long)

/** The compass tool (Session 18B), from the Record tab. */
@Serializable data object CompassRoute
@Serializable data object SensorDiagnosticsRoute

/** Horizons (Session 24B): peak names over the camera's view. */
@Serializable data object HorizonsRoute

/** First aid (Session 23B), from the Explore map and the Record tab. */
@Serializable data object FirstAidRoute
@Serializable data class FirstAidGuideRoute(val guide: String)
@Serializable data object SurvivalGuideRoute

/** Historical Hikes and Treks (Session 23C), from the Explore map. */
@Serializable data object HistoricRoute

/** Session 23G: Your map (every hike as a heatmap, and trails not hiked yet). */
@Serializable data object YourMapRoute

/** Session E03: the Personal Trail Passport. */
@Serializable data object PassportRoute

/** One historic journey's page. */
@Serializable data class JourneyRoute(val id: String)

/** Profile → Connected apps (Session 14B). */
@Serializable data object ConnectedAppsRoute

/** Trip plan, check-in and live track (Session 22). */
@Serializable data object TripPlanRoute

/** Group hiking (Session X4); [code] from an invite link fills in the code to join; [trailId] from a trail's page fills in its trail. */
@Serializable data class GroupHikeRoute(val code: String? = null, val trailId: String? = null)

/** Account and profile (Session 22B). */
@Serializable data object AccountRoute

/** Choosing layers and zooms for an offline download; the area comes from the offline repository's draft. */
@Serializable data object OfflineNewRoute

/** Session 23H: compare routes and trails ([refs] as CompareRefs writes them). */
@Serializable data class CompareRoute(val refs: String)

/** Session 23H: Good today for saved and nearby trails. */
@Serializable data object GoodTodayRoute

enum class TopLevelDestination(
    val route: Any,
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    EXPLORE(ExploreRoute, R.string.tab_explore, R.drawable.ic_tab_explore),
    PLAN(PlanRoute, R.string.tab_plan, R.drawable.ic_tab_plan),
    RECORD(RecordRoute, R.string.tab_record, R.drawable.ic_tab_record),
    OFFLINE(OfflineRoute, R.string.tab_offline, R.drawable.ic_tab_offline),
    PROFILE(ProfileRoute, R.string.tab_profile, R.drawable.ic_tab_profile),
}
