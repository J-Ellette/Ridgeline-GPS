package com.jamesellette.trailmaster

import android.Manifest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.feature.map.ATTRIBUTION_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.EXPLORE_SCREEN_TAG
import com.jamesellette.trailmaster.feature.map.RECENTER_BUTTON_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Explore map with location granted: controls, scale bar and attribution. */
@RunWith(AndroidJUnit4::class)
class ExploreMapTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun mapShowsLocationControlsAndScale() {
        compose.onNodeWithTag(EXPLORE_SCREEN_TAG).assertIsDisplayed()
        compose.onNodeWithTag(RECENTER_BUTTON_TAG).assertIsDisplayed()
        // The scale bar appears once the map has a projection.
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasContentDescription("Map scale:", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun attributionCreditsEverySource() {
        compose.onNodeWithTag(ATTRIBUTION_BUTTON_TAG).performClick()
        compose.onNodeWithText("Topographic map: USGS The National Map").assertIsDisplayed()
        compose.onNodeWithText("Trail data: © OpenStreetMap contributors").assertIsDisplayed()
        compose.onNodeWithText("Map display: MapLibre Native").assertIsDisplayed()
    }
}
