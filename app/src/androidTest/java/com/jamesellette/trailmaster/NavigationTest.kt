/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.feature.map.EXPLORE_SCREEN_TAG
import com.jamesellette.trailmaster.feature.offline.OFFLINE_SCREEN_TAG
import com.jamesellette.trailmaster.feature.planner.PLAN_AI_TAG
import com.jamesellette.trailmaster.feature.planner.PLAN_GENERATE_TAG
import com.jamesellette.trailmaster.feature.planner.PLAN_SCREEN_TAG
import com.jamesellette.trailmaster.feature.profile.PROFILE_SCREEN_TAG
import com.jamesellette.trailmaster.feature.record.RECORD_SCREEN_TAG
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    /** Pre-granted so the location dialog on the Explore map doesn't cover the screen. */
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

    private fun tab(label: String) =
        compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true)

    private fun tabItem(label: String) =
        compose.onNode(hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)) and hasText(label))

    @Test
    fun startsOnExplore() {
        compose.onNode(hasTestTag(EXPLORE_SCREEN_TAG)).assertIsDisplayed()
        tabItem("Explore").assertIsSelected()
    }

    @Test
    fun everyTabOpens() {
        val tabs = listOf(
            "Plan" to PLAN_SCREEN_TAG,
            "Record" to RECORD_SCREEN_TAG,
            "Offline" to OFFLINE_SCREEN_TAG,
            "Profile" to PROFILE_SCREEN_TAG,
            "Explore" to EXPLORE_SCREEN_TAG,
        )
        for ((label, screenTag) in tabs) {
            tab(label).performClick()
            compose.onNode(hasTestTag(screenTag)).assertIsDisplayed()
            tabItem(label).assertIsSelected()
            if (label == "Plan") {
                compose.onNode(hasTestTag(PLAN_AI_TAG)).assertDoesNotExist()
                compose.onNode(hasTestTag(PLAN_GENERATE_TAG)).assertIsDisplayed().assertIsEnabled()
            }
        }
    }
}
