/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.feature.firstaid.SURVIVAL_BOOKMARKS_TAG
import com.jamesellette.trailmaster.feature.firstaid.SURVIVAL_SEARCH_TAG
import com.jamesellette.trailmaster.feature.profile.SETTINGS_BUTTON_TAG
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurvivalGuideUiTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

    @Test
    fun guideSearchImageCreditsBookmarkAndFirstAidLink() {
        compose.onNode(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        compose.onNodeWithTag("settings:help").performClick()
        compose.onNodeWithText("Wilderness survival guide").performClick()
        compose.onNodeWithTag(SURVIVAL_SEARCH_TAG).performTextReplacement("water")
        compose.onNodeWithText("Water planning and uncertainty").performClick()
        compose.onNode(hasContentDescription("A water bottle and drop with a question mark show that a mapped source is uncertain.")).performScrollTo().assertIsDisplayed()
        bookmark()
        compose.onNodeWithText("Written by Kyle Corry", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Heat illness").performScrollTo().performClick()
        compose.onNodeWithText("Heat illness").assertIsDisplayed()
    }

    @Test
    fun bookmarksRemainAvailableWhenReturningToContents() {
        compose.onNode(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        compose.onNodeWithTag("settings:help").performClick()
        compose.onNodeWithText("Wilderness survival guide").performClick()
        compose.onNodeWithText("Shelter and clothing").performClick()
        bookmark()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithTag(SURVIVAL_BOOKMARKS_TAG).performClick()
        compose.onNodeWithText("Shelter and clothing").assertIsDisplayed()
    }

    private fun bookmark() {
        if (compose.onAllNodes(hasText("Remove bookmark")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("Remove bookmark").performScrollTo().performClick()
        }
        compose.onNodeWithText("Bookmark topic").performScrollTo().performClick()
    }
}
