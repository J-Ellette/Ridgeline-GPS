/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.navigation

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.jamesellette.trailmaster.feature.planner.GenerateHikeScreen
import com.jamesellette.trailmaster.feature.planner.RouteEditorScreen
import com.jamesellette.trailmaster.feature.profile.ConnectedAppsScreen
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.navigation.NavBackStackEntry
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jamesellette.trailmaster.feature.map.CameraSnapshot
import com.jamesellette.trailmaster.feature.map.ExploreScreen
import com.jamesellette.trailmaster.feature.map.LocalExploreMap
import com.jamesellette.trailmaster.feature.map.RetainedTrailMapHost
import com.jamesellette.trailmaster.feature.map.rememberRetainedTrailMap
import com.jamesellette.trailmaster.feature.map.terrain.Terrain3DScreen
import com.jamesellette.trailmaster.feature.offline.NewDownloadScreen
import com.jamesellette.trailmaster.feature.offline.OfflineScreen
import com.jamesellette.trailmaster.feature.planner.ImportScreen
import com.jamesellette.trailmaster.feature.planner.LibraryItemScreen
import com.jamesellette.trailmaster.feature.planner.PlanScreen
import com.jamesellette.trailmaster.feature.planner.SwitchingGuideScreen
import com.jamesellette.trailmaster.feature.profile.ProfileScreen
import com.jamesellette.trailmaster.feature.record.CompassScreen
import com.jamesellette.trailmaster.feature.record.RecordScreen
import com.jamesellette.trailmaster.feature.trails.LongDistanceScreen
import com.jamesellette.trailmaster.feature.trails.TrailScreen

const val BOTTOM_BAR_TAG = "bottomBar"

/** How close the 3D view starts for a trail's flyover. */
private const val TRAIL_FLYOVER_ZOOM = 12.5

@Composable
fun TrailMasterApp(
    navController: NavHostController = rememberNavController(),
    /** A GPS file another app opened or shared with us; consumed once it's been shown. */
    incomingFile: String? = null,
    onIncomingFileHandled: () -> Unit = {},
    /** The recording notification was tapped (Session 18A). */
    openRecord: Boolean = false,
    onOpenRecordHandled: () -> Unit = {},
    /** Start was tapped on the widget or the tile (Session 18B): the Record tab starts recording. */
    startRecord: Boolean = false,
    onStartRecordHandled: () -> Unit = {},
    /** A trail or route share link opened with the app (Session 23F). */
    sharedLink: String? = null,
    onSharedLinkHandled: () -> Unit = {},
    /** A hazard notice for a Wishlist trail was tapped (Session 23F): open the trail. */
    openTrail: String? = null,
    onOpenTrailHandled: () -> Unit = {},
    /** A Guardian notification was tapped (Session D03): open Settings → Guardian. */
    openGuardian: Boolean = false,
    onOpenGuardianHandled: () -> Unit = {},
    /** A group hike notification was tapped (Session X4). */
    openGroup: Boolean = false,
    onOpenGroupHandled: () -> Unit = {},
) {
    LaunchedEffect(openGroup) {
        if (!openGroup) return@LaunchedEffect
        navController.navigate(GroupHikeRoute())
        onOpenGroupHandled()
    }
    LaunchedEffect(openGuardian) {
        if (!openGuardian) return@LaunchedEffect
        navController.navigate(SettingsRoute(com.jamesellette.trailmaster.feature.profile.SettingsGroup.GUARDIAN.name))
        onOpenGuardianHandled()
    }
    LaunchedEffect(sharedLink) {
        val link = sharedLink ?: return@LaunchedEffect
        // Session X4: share.ridgelinegps.com/g/ABCD-EFGH is an invite to a group hike.
        val invite = if (android.net.Uri.parse(link).path.orEmpty().startsWith("/g/")) com.jamesellette.trailmaster.core.model.GroupHikes.code(link) else null
        if (invite != null) navController.navigate(GroupHikeRoute(invite)) else navController.navigate(SharedLinkRoute(link))
        onSharedLinkHandled()
    }
    LaunchedEffect(openTrail) {
        val id = openTrail ?: return@LaunchedEffect
        navController.navigate(TrailRoute(id))
        onOpenTrailHandled()
    }
    LaunchedEffect(openRecord) {
        if (!openRecord) return@LaunchedEffect
        navController.navigateToTab(TopLevelDestination.entries.first { it.route == RecordRoute })
        onOpenRecordHandled()
    }
    LaunchedEffect(incomingFile) {
        val uri = incomingFile ?: return@LaunchedEffect
        navController.navigate(ImportRoute(uri))
        onIncomingFileHandled()
    }
    // Start hike on a trail or route page (Session 20A): the Record tab starts the recording, as from the widget.
    var startHike by rememberSaveable { mutableStateOf(false) }
    val onStartHike = {
        startHike = true
        navController.navigateToTab(TopLevelDestination.entries.first { it.route == RecordRoute })
        // The Record tab may come back with a page on top (Session 23C1: Stop and save opens the saved
        // hike there, and Start hike on that page then seemed to do nothing): always show the Record screen.
        navController.popBackStack(RecordRoute, inclusive = false)
        Unit
    }
    // Profile's shortcuts (Session 23D): the Plan tab, on one of its lists.
    var planTab by rememberSaveable { mutableStateOf<Int?>(null) }
    val openPlan = { tab: Int ->
        planTab = tab
        navController.navigateToTab(TopLevelDestination.entries.first { it.route == PlanRoute })
        navController.popBackStack(PlanRoute, inclusive = false)
        Unit
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // Full-screen destinations (the 3D view) hide the tab bar.
    val showBottomBar = currentDestination?.hasRoute(Terrain3DRoute::class) != true &&
        currentDestination?.hasRoute(OfflineNewRoute::class) != true &&
        currentDestination?.hasRoute(HorizonsRoute::class) != true

    Scaffold(
        bottomBar = {
            if (showBottomBar) NavigationBar(modifier = Modifier.testTag(BOTTOM_BAR_TAG)) {
                TopLevelDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.hasRoute(destination.route::class) } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navController.navigateToTab(destination) },
                        icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                        label = { Text(stringResource(destination.label)) },
                    )
                }
            }
        },
    ) { padding ->
        // The Explore tab's map, kept for the whole activity so switching tabs doesn't rebuild it. It sits
        // under the screens, running while Explore is the current screen and stopped and washed over otherwise.
        val exploreMap = rememberRetainedTrailMap()
        CompositionLocalProvider(LocalExploreMap provides exploreMap) {
        Box(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
        // Shown from the moment Explore is chosen (and covered from the moment it isn't), not when its
        // screen comes and goes, which lags the tap by a frame or more.
        RetainedTrailMapHost(exploreMap, shown = currentDestination?.hasRoute(ExploreRoute::class) == true, Modifier.fillMaxSize())
        NavHost(
            navController = navController,
            startDestination = ExploreRoute,
            modifier = Modifier.fillMaxSize(),
            // Navigation's default is a 700 ms cross-fade on every change, which made each tab tap feel
            // slow: tabs switch at once, and pages opened from a tab fade quickly.
            enterTransition = { if (isTabSwitch()) EnterTransition.None else fadeIn(tween(PAGE_FADE_MS)) },
            exitTransition = { if (isTabSwitch()) ExitTransition.None else fadeOut(tween(PAGE_FADE_MS)) },
            popEnterTransition = { if (isTabSwitch()) EnterTransition.None else fadeIn(tween(PAGE_FADE_MS)) },
            popExitTransition = { if (isTabSwitch()) ExitTransition.None else fadeOut(tween(PAGE_FADE_MS)) },
        ) {
            composable<ExploreRoute> { entry ->
                TabScreen(entry, current = { backStackEntry }) {
                    ExploreScreen(
                        onGenerateHike = { navController.navigate(GenerateHikeRoute(it.latitude, it.longitude)) },
                        onHikePath = { at, line ->
                            navController.navigate(GenerateHikeRoute(at.latitude, at.longitude, com.jamesellette.trailmaster.core.model.PolylineCodec.encode(line)))
                        },
                        onOpen3D = { navController.navigate(Terrain3DRoute(it.lat, it.lon, it.zoom, it.bearing)) },
                        onDownloadArea = { navController.navigate(OfflineNewRoute) },
                        onOpenTrail = { navController.navigate(TrailRoute(it)) },
                        onOpenRoute = { navController.navigate(RoutePageRoute(it)) },
                        onOpenRouteAtMile = { id, mile -> navController.navigate(RoutePageRoute(id, mile)) },
                        onOpenFirstAid = { navController.navigate(FirstAidRoute) },
                        onOpenHistoric = { navController.navigate(HistoricRoute) },
                        onOpenHorizons = { navController.navigate(HorizonsRoute) },
                        // A GeoPDF picked under Your maps (Session X2) is read on the import page.
                        onImportMapFile = { navController.navigate(ImportRoute(it.toString())) },
                        // Session 23D: Route here, from your position when the map has one.
                        onRouteHere = { from, to ->
                            navController.navigate(RouteEditorRoute(fromLat = from?.latitude ?: 999.0, fromLon = from?.longitude ?: 999.0, toLat = to.latitude, toLon = to.longitude))
                        },
                    )
                }
            }
            composable<HistoricRoute> {
                com.jamesellette.trailmaster.feature.historic.HistoricScreen(
                    onBack = { navController.popBackStack() },
                    onOpenJourney = { navController.navigate(JourneyRoute(it)) },
                )
            }
            composable<JourneyRoute> {
                com.jamesellette.trailmaster.feature.historic.JourneyScreen(
                    onBack = { navController.popBackStack() },
                    onOpenRoute = { navController.navigate(LibraryItemRoute("ROUTE", it)) },
                )
            }
            composable<GenerateHikeRoute> {
                GenerateHikeScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = { id ->
                        navController.popBackStack()
                        navController.navigate(LibraryItemRoute("ROUTE", id)) { launchSingleTop = true }
                    },
                )
            }
            composable<TrailRoute> {
                TrailScreen(
                onOpenRecording = { navController.navigate(LibraryItemRoute("RECORDING", it)) },
                    onGenerateHike = { navController.navigate(GenerateHikeRoute(it.latitude, it.longitude)) },
                    onBack = { navController.popBackStack() },
                    onDownload = { navController.navigate(OfflineNewRoute) },
                    onOpenOffline = { navController.navigateToTab(TopLevelDestination.entries.first { it.route == OfflineRoute }) },
                    onFlyover = { trail ->
                        val center = trail.bounds.center
                        navController.navigate(Terrain3DRoute(center.latitude, center.longitude, TRAIL_FLYOVER_ZOOM, 0.0, trail.id))
                    },
                    onOpenRoute = { navController.navigate(RoutePageRoute(it)) },
                    onStartHike = onStartHike,
                    onGroupHike = { navController.navigate(GroupHikeRoute(trailId = it)) },
                )
            }
            composable<RoutePageRoute> {
                LongDistanceScreen(
                    onBack = { navController.popBackStack() },
                    onOpenTrail = { navController.navigate(TrailRoute(it)) },
                    onFlyover = { stage ->
                        navController.navigate(
                            Terrain3DRoute(
                                stage.focus.latitude, stage.focus.longitude, TRAIL_FLYOVER_ZOOM, 0.0,
                                routeId = stage.routeId, fromMeters = stage.fromMeters, toMeters = stage.toMeters, reversed = stage.reversed,
                            ),
                        )
                    },
                    onDownload = { navController.navigate(OfflineNewRoute) },
                )
            }
            composable<Terrain3DRoute> { entry ->
                val route = entry.toRoute<Terrain3DRoute>()
                Terrain3DScreen(
                    initialCamera = CameraSnapshot(route.lat, route.lon, route.zoom, route.bearing),
                    onBack = { navController.popBackStack() },
                    onDownloadRoute = { navController.navigate(OfflineNewRoute) },
                )
            }
            composable<OfflineNewRoute> {
                NewDownloadScreen(
                    onDone = {
                        navController.popBackStack()
                        navController.navigateToTab(TopLevelDestination.entries.first { it.route == OfflineRoute })
                    },
                    onCancel = { navController.popBackStack() },
                )
            }
            composable<PlanRoute> { entry ->
                TabScreen(entry, current = { backStackEntry }) {
                    PlanScreen(
                        onImport = { navController.navigate(ImportRoute(it.toString())) },
                        onOpenRoute = { navController.navigate(LibraryItemRoute("ROUTE", it)) },
                        onOpenRecording = { navController.navigate(LibraryItemRoute("RECORDING", it)) },
                        onSwitchingGuide = { navController.navigate(SwitchingGuideRoute) },
                        onNewRoute = { navController.navigate(RouteEditorRoute()) },
                        onAiAccount = { navController.navigate(AccountRoute) },
                        onAiDraft = { name, line -> navController.navigate(RouteEditorRoute(aiName = name, aiLine = line)) },
                        onGenerateHike = { navController.navigate(GenerateHikeRoute()) },
                        onOpenTrail = { navController.navigate(TrailRoute(it)) },
                        onOpenCollection = { navController.navigate(CollectionRoute(it)) },
                        onCompare = { navController.navigate(CompareRoute(com.jamesellette.trailmaster.feature.planner.CompareRefs.encode(it))) },
                        onGoodToday = { navController.navigate(GoodTodayRoute) },
                        requestedTab = planTab,
                        onTabShown = { planTab = null },
                    )
                }
            }
            // Session 23H (Pro): routes and trails side by side, and Good today for saved and nearby trails.
            composable<CompareRoute> {
                com.jamesellette.trailmaster.feature.planner.CompareScreen(
                    onBack = { navController.popBackStack() },
                    onOpen = { ref ->
                        when (ref.kind) {
                            com.jamesellette.trailmaster.core.model.ItemKind.ROUTE -> ref.id.toLongOrNull()?.let { navController.navigate(LibraryItemRoute("ROUTE", it)) }
                            com.jamesellette.trailmaster.core.model.ItemKind.TRAIL -> navController.navigate(TrailRoute(ref.id))
                            else -> Unit
                        }
                    },
                )
            }
            composable<GoodTodayRoute> {
                com.jamesellette.trailmaster.feature.trails.GoodTodayScreen(
                    onBack = { navController.popBackStack() },
                    onOpenTrail = { navController.navigate(TrailRoute(it)) },
                )
            }
            // Session 23D: a collection's page.
            composable<CollectionRoute> {
                com.jamesellette.trailmaster.feature.planner.CollectionScreen(
                    onBack = { navController.popBackStack() },
                    onDownload = { navController.navigate(OfflineNewRoute) },
                    onOpenRoute = { navController.navigate(LibraryItemRoute("ROUTE", it)) },
                    onOpenRecording = { navController.navigate(LibraryItemRoute("RECORDING", it)) },
                    onOpenTrail = { navController.navigate(TrailRoute(it)) },
                )
            }
            // Session 23G: every hike as a heatmap, trails done, and nearby trails not hiked yet.
            composable<YourMapRoute> {
                com.jamesellette.trailmaster.feature.map.YourMapScreen(
                    onBack = { navController.popBackStack() },
                    onOpenTrail = { navController.navigate(TrailRoute(it)) },
                )
            }
            // Session E03: the Personal Trail Passport, worked out on the phone.
            composable<PassportRoute> {
                com.jamesellette.trailmaster.feature.map.PassportScreen(
                    onBack = { navController.popBackStack() },
                    onOpenTrail = { navController.navigate(TrailRoute(it)) },
                    onYourMap = { navController.navigate(YourMapRoute) },
                )
            }
            composable<SharedLinkRoute> {
                com.jamesellette.trailmaster.feature.planner.SharedLineScreen(
                    onBack = { navController.popBackStack() },
                    onOpenTrail = { id ->
                        navController.popBackStack()
                        navController.navigate(TrailRoute(id))
                    },
                    onOpenRoute = { id ->
                        navController.popBackStack()
                        navController.navigate(LibraryItemRoute("ROUTE", id))
                    },
                )
            }
            composable<ImportRoute> {
                ImportScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = {
                        navController.popBackStack()
                        navController.navigateToTab(TopLevelDestination.entries.first { it.route == PlanRoute })
                    },
                    // A GeoPDF (Session X2): the map, which moves to it.
                    onShowMap = {
                        navController.popBackStack()
                        navController.navigateToTab(TopLevelDestination.entries.first { it.route == ExploreRoute })
                    },
                )
            }
            composable<LibraryItemRoute> {
                LibraryItemScreen(
                    onBack = { navController.popBackStack() },
                    onDownload = { navController.navigate(OfflineNewRoute) },
                    onEdit = { navController.navigate(RouteEditorRoute(it)) },
                    onOpenRoute = { navController.navigate(LibraryItemRoute("ROUTE", it)) },
                    onStartHike = onStartHike,
                    onOpenExpedition = { navController.navigate(ExpeditionRoute(it)) },
                )
            }
            composable<ExpeditionRoute> {
                com.jamesellette.trailmaster.feature.planner.ExpeditionScreen(
                    onBack = { navController.popBackStack() },
                    onStartHike = onStartHike,
                    onOpenRecording = { id -> navController.navigate(LibraryItemRoute("RECORDING", id)) },
                    onTripPlan = { navController.navigate(TripPlanRoute) },
                )
            }
            composable<RouteEditorRoute> {
                RouteEditorScreen(
                    onBack = { navController.popBackStack() },
                    onSaved = { id ->
                        // Show the saved route's page in place of the editor.
                        navController.popBackStack()
                        navController.navigate(LibraryItemRoute("ROUTE", id)) { launchSingleTop = true }
                    },
                )
            }
            composable<SwitchingGuideRoute> { SwitchingGuideScreen(onBack = { navController.popBackStack() }) }
            composable<RecordRoute> { entry ->
                TabScreen(entry, current = { backStackEntry }) {
                    RecordScreen(
                        onOpenRecording = { id -> navController.navigate(LibraryItemRoute("RECORDING", id)) },
                        onOpenCompass = { navController.navigate(CompassRoute) },
                        onOpenDiagnostics = { navController.navigate(SensorDiagnosticsRoute) },
                        onOpenFirstAid = { navController.navigate(FirstAidRoute) },
                        onOpenExpedition = { id -> navController.navigate(ExpeditionRoute(id)) },
                        startRequested = startRecord || startHike,
                        onStartHandled = {
                            startHike = false
                            onStartRecordHandled()
                        },
                    )
                }
            }
            composable<CompassRoute> { CompassScreen(onBack = { navController.popBackStack() }, onOpenHorizons = { navController.navigate(HorizonsRoute) }, onOpenDiagnostics = { navController.navigate(SensorDiagnosticsRoute) }) }
            composable<SensorDiagnosticsRoute> { com.jamesellette.trailmaster.feature.record.SensorDiagnosticsScreen(onBack = { navController.popBackStack() }) }
            composable<HorizonsRoute> { com.jamesellette.trailmaster.feature.map.horizons.HorizonsScreen(onBack = { navController.popBackStack() }) }
            composable<FirstAidRoute> {
                com.jamesellette.trailmaster.feature.firstaid.FirstAidScreen(onBack = { navController.popBackStack() }, onSurvivalGuide = { navController.navigate(SurvivalGuideRoute) })
            }
            composable<FirstAidGuideRoute> { entry ->
                val route = entry.toRoute<FirstAidGuideRoute>()
                com.jamesellette.trailmaster.feature.firstaid.FirstAidScreen(onBack = { navController.popBackStack() }, initialGuide = route.guide, onSurvivalGuide = { navController.navigate(SurvivalGuideRoute) })
            }
            composable<SurvivalGuideRoute> {
                com.jamesellette.trailmaster.feature.firstaid.SurvivalGuideScreen(onBack = { navController.popBackStack() }, onFirstAid = { navController.navigate(FirstAidGuideRoute(it)) })
            }
            composable<OfflineRoute> { entry ->
                TabScreen(entry, current = { backStackEntry }) {
                    OfflineScreen(
                        onPickArea = { navController.navigateToTab(TopLevelDestination.entries.first { it.route == ExploreRoute }) },
                        onNewFromDraft = { navController.navigate(OfflineNewRoute) },
                        onShowOnMap = { navController.navigateToTab(TopLevelDestination.entries.first { it.route == ExploreRoute }) },
                    )
                }
            }
            composable<ProfileRoute> { entry ->
                TabScreen(entry, current = { backStackEntry }) {
                    ProfileScreen(
                        onSettings = { navController.navigate(SettingsRoute()) },
                        onAccount = { navController.navigate(AccountRoute) },
                        onYourHikes = { openPlan(com.jamesellette.trailmaster.feature.planner.PLAN_TAB_ROUTES) },
                        onSavedTrails = { openPlan(com.jamesellette.trailmaster.feature.planner.PLAN_TAB_TRAILS) },
                        onCollections = { openPlan(com.jamesellette.trailmaster.feature.planner.PLAN_TAB_COLLECTIONS) },
                        onHistoric = { navController.navigate(HistoricRoute) },
                        onTripPlan = { navController.navigate(TripPlanRoute) },
                        onGroupHike = { navController.navigate(GroupHikeRoute()) },
                        onYourMap = { navController.navigate(YourMapRoute) },
                        onPassport = { navController.navigate(PassportRoute) },
                    )
                }
            }
            // Session 23C4: every setting, in groups, behind the Profile's gear icon.
            composable<SettingsRoute> { entry ->
                val route = entry.toRoute<SettingsRoute>()
                com.jamesellette.trailmaster.feature.profile.SettingsScreen(
                    group = com.jamesellette.trailmaster.feature.profile.SettingsGroup.of(route.group),
                    onBack = { navController.popBackStack() },
                    onOpenGroup = { g -> navController.navigate(SettingsRoute(g.name)) },
                    onAccount = { navController.navigate(AccountRoute) },
                    onConnectedApps = { navController.navigate(ConnectedAppsRoute) },
                    onTripPlan = { navController.navigate(TripPlanRoute) },
                    onGroupHike = { navController.navigate(GroupHikeRoute()) },
                    onDownloads = { navController.navigateToTab(TopLevelDestination.entries.first { it.route == OfflineRoute }) },
                    onSwitchingGuide = { navController.navigate(SwitchingGuideRoute) },
                    onFirstAid = { navController.navigate(FirstAidRoute) },
                    onSurvivalGuide = { navController.navigate(SurvivalGuideRoute) },
                )
            }
            composable<ConnectedAppsRoute> { ConnectedAppsScreen(onBack = { navController.popBackStack() }) }
            composable<TripPlanRoute> {
                com.jamesellette.trailmaster.feature.safety.TripPlanScreen(onBack = { navController.popBackStack() }, onSurvivalGuide = { navController.navigate(SurvivalGuideRoute) })
            }
            composable<GroupHikeRoute> { com.jamesellette.trailmaster.feature.safety.GroupHikeScreen(onBack = { navController.popBackStack() }) }
            composable<AccountRoute> { com.jamesellette.trailmaster.feature.account.AccountScreen(onBack = { navController.popBackStack() }) }
        }
        }
        }
    }
}

private const val PAGE_FADE_MS = 150

/**
 * A tab's own screen, drawn only while it's the current one or a page opened from a tab is: so on a tab
 * switch the tab being left is gone in the first frame. Navigation keeps it drawn for a frame or two
 * after the tap, even with no exit transition, and it showed through Explore's see-through screen
 * (the Explore map lives under the screens, in RetainedTrailMapHost). Pages keep their fade.
 */
@Composable
private fun TabScreen(entry: NavBackStackEntry, current: () -> NavBackStackEntry?, content: @Composable () -> Unit) {
    Box(
        Modifier.graphicsLayer {
            val now = current()
            alpha = if (now == null || now.id == entry.id || !now.isTab()) 1f else 0f
        },
    ) { content() }
}

private fun NavBackStackEntry.isTab() = TopLevelDestination.entries.any { destination.hasRoute(it.route::class) }

/** Moving between two tabs' own screens (not a page opened from one). */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch(): Boolean {
    return initialState.isTab() && targetState.isTab()
}

/** Standard bottom-bar behaviour: one copy of each tab, tab state saved and restored. */
private fun NavHostController.navigateToTab(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
