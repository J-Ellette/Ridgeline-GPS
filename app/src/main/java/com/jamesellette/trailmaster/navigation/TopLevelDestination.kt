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
