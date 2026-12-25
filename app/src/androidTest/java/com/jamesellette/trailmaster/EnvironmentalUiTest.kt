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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertTrue
import com.jamesellette.trailmaster.feature.profile.CONNECTED_APPS_ROW_TAG
import com.jamesellette.trailmaster.feature.profile.SETTINGS_BUTTON_TAG
import com.jamesellette.trailmaster.feature.account.FIRST_SIGN_IN_SKIP_TAG
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import com.jamesellette.trailmaster.navigation.WELCOME_START_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EnvironmentalUiTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before fun pastTheWelcome() {
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(WELCOME_START_TAG)).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasTestTag(BOTTOM_BAR_TAG)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.skipWelcome()
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(FIRST_SIGN_IN_SKIP_TAG)).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasTestTag(BOTTOM_BAR_TAG)).fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodes(hasTestTag(FIRST_SIGN_IN_SKIP_TAG)).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag(FIRST_SIGN_IN_SKIP_TAG).performClick()
        }
    }

    @Test fun pretendSensorIsLiveInConnectedAppsAndRecord() {
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag(SETTINGS_BUTTON_TAG).performClick()
        compose.onNodeWithTag("settings:account").performScrollTo().performClick()
        compose.onNodeWithTag(CONNECTED_APPS_ROW_TAG).performScrollTo().performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag("environment:forget")).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasTestTag("environment:debug")).fetchSemanticsNodes().isNotEmpty()
        }
        if (compose.onAllNodes(hasTestTag("environment:forget")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("environment:forget").performScrollTo().performClick()
        }
        compose.onNodeWithTag("environment:debug").performScrollTo().performClick()
        compose.onNodeWithTag("environment:status").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("environment:sample").performScrollTo().performClick()
        runCatching {
            compose.waitUntil(15_000) {
                compose.onNodeWithTag("environment:status").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty().contains("humidity")
            }
        }
        val status = compose.onNodeWithTag("environment:status").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
        assertTrue(status, status.contains("humidity"))
        compose.onNode(hasText("65.3", substring = true) or hasText("18.5", substring = true)).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText("Record") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag("record:environmental").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Temperature", substring = true).performScrollTo().assertIsDisplayed()
    }
}
