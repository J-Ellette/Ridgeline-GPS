package com.jamesellette.trailmaster.navigation

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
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
import com.jamesellette.trailmaster.feature.map.ExploreScreen
import com.jamesellette.trailmaster.feature.offline.OfflineScreen
import com.jamesellette.trailmaster.feature.planner.PlanScreen
import com.jamesellette.trailmaster.feature.profile.ProfileScreen
import com.jamesellette.trailmaster.feature.record.RecordScreen

const val BOTTOM_BAR_TAG = "bottomBar"

@Composable
fun TrailMasterApp(navController: NavHostController = rememberNavController()) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar(modifier = Modifier.testTag(BOTTOM_BAR_TAG)) {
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
        NavHost(
            navController = navController,
            startDestination = ExploreRoute,
            modifier = Modifier
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
            composable<ExploreRoute> { ExploreScreen() }
            composable<PlanRoute> { PlanScreen() }
            composable<RecordRoute> { RecordScreen() }
            composable<OfflineRoute> { OfflineScreen() }
            composable<ProfileRoute> { ProfileScreen() }
        }
    }
}

/** Standard bottom-bar behaviour: one copy of each tab, tab state saved and restored. */
private fun NavHostController.navigateToTab(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
