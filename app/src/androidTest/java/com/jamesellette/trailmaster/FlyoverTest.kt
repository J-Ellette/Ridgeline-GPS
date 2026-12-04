/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.feature.map.OPEN_3D_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_PLAY_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_SAMPLE_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_SPEED_TAG
import com.jamesellette.trailmaster.feature.map.terrain.flyoverSpeedTag
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_STATUS_TAG
import com.jamesellette.trailmaster.feature.map.terrain.TERRAIN3D_SCREEN_TAG
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Session 7's "done when": the sample GPX route's flyover plays from start to finish in 3D. */
@RunWith(AndroidJUnit4::class)
class FlyoverTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

    @Test
    fun sampleRouteFlyoverPlaysToTheEnd() {
        compose.onNodeWithTag(OPEN_3D_BUTTON_TAG).performClick()
        compose.onNodeWithTag(TERRAIN3D_SCREEN_TAG).assertIsDisplayed()
        // The 3D view is full screen.
        compose.onNodeWithTag(BOTTOM_BAR_TAG).assertDoesNotExist()

        compose.onNodeWithTag(FLYOVER_SAMPLE_TAG).performClick()
        // The play button turns on once the 3D map has loaded.
        compose.waitUntil(60_000) {
            compose.onAllNodes(hasTestTag(FLYOVER_PLAY_TAG) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        // 4× speed keeps the test short.
        compose.onNodeWithTag(FLYOVER_SPEED_TAG).performClick()
        compose.onNodeWithTag(flyoverSpeedTag(4f)).performClick()
        compose.onNodeWithTag(FLYOVER_PLAY_TAG).performClick()

        compose.waitUntil(90_000) {
            compose.onAllNodes(hasTestTag(FLYOVER_STATUS_TAG) and hasText("Finished")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(FLYOVER_STATUS_TAG).assertTextEquals("Finished")
    }
}
