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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.feature.profile.SETTINGS_BUTTON_TAG
import com.jamesellette.trailmaster.feature.profile.THIRD_PARTY_NOTICES_ROW_TAG
import com.jamesellette.trailmaster.feature.profile.THIRD_PARTY_SEARCH_TAG
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AttributionTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

    @Test
    fun profileTracesDependencyVendoredFileAndBundledContent() {
        compose.onNode(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        compose.onNodeWithTag("settings:about").performClick()
        compose.onNodeWithTag(THIRD_PARTY_NOTICES_ROW_TAG).performClick()
        compose.onNodeWithTag(THIRD_PARTY_SEARCH_TAG).performTextReplacement("BRouter")
        compose.onNodeWithText("BRouter").performClick()
        compose.onNodeWithText("https://github.com/abrensch/brouter").assertIsDisplayed()
        compose.onNodeWithText("third_party/brouter/src/main/java/btools/router/RoutingContext.java", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Show required notice").performScrollTo().performClick()
        compose.onNodeWithText("Permission is hereby granted", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Back to all notices").performScrollTo().performClick()
        compose.onNodeWithTag(THIRD_PARTY_SEARCH_TAG).performTextReplacement("Muir's Thousand-Mile Walk")
        compose.onNodeWithText("Muir's Thousand-Mile Walk (bundled content)").performClick()
        compose.onNodeWithText("https://www.gutenberg.org/ebooks/60749").assertIsDisplayed()
        compose.onNodeWithText("Back to all notices").performScrollTo().performClick()
        compose.onNodeWithTag(THIRD_PARTY_SEARCH_TAG).performTextReplacement("org.maplibre.gl:android-sdk")
        compose.onNodeWithText("android-sdk").performClick()
        compose.onNodeWithText("https://github.com/maplibre/maplibre-native").assertIsDisplayed()
    }
}
