/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.Manifest
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.feature.map.ATTRIBUTION_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.EXPLORE_SCREEN_TAG
import com.jamesellette.trailmaster.feature.map.HISTORIC_DIVIDER_TAG
import com.jamesellette.trailmaster.feature.map.HISTORIC_SHEET_TAG
import com.jamesellette.trailmaster.feature.map.LAYERS_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.RECENTER_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.layerTag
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

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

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
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(ATTRIBUTION_BUTTON_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(ATTRIBUTION_BUTTON_TAG).performClick()
        listOf(
            "Topographic map: USGS The National Map",
            "Aerial imagery: USDA NAIP and USGS",
            "Hillshade: USGS 3D Elevation Program",
            "Slope and 3D terrain: Terrain Tiles",
            "Public lands: USGS PAD-US",
            "Trail data: © OpenStreetMap contributors",
            "Map display: MapLibre Native",
        ).forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
    }

    @Test
    fun layerSwitcherChangesBaseAndOverlaysAndCredits() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(ATTRIBUTION_BUTTON_TAG)).fetchSemanticsNodes().isNotEmpty() }
        try {
            compose.onNodeWithTag(LAYERS_BUTTON_TAG).performClick()
            compose.onNodeWithTag(layerTag(MapLayers.TOPO.id)).assertIsSelected()
            compose.onNodeWithTag(layerTag(MapLayers.TRAILS.id)).assertIsOn()
            compose.onNodeWithTag(layerTag(MapLayers.PUBLIC_LANDS.id)).assertIsOff()

            compose.onNodeWithTag(layerTag(MapLayers.AERIAL.id)).performClick()
            compose.onNodeWithTag(layerTag(MapLayers.PUBLIC_LANDS.id)).performClick()
            compose.onNodeWithTag(layerTag(MapLayers.HILLSHADE.id)).performClick()
            compose.waitUntil(5_000) { isOn(MapLayers.HILLSHADE.id) }
            compose.onNodeWithTag(layerTag(MapLayers.AERIAL.id)).assertIsSelected()
            compose.onNodeWithTag(layerTag(MapLayers.PUBLIC_LANDS.id)).assertIsOn()

            // The credit line on the map follows the layers that are on.
            compose.onNodeWithText("USDA NAIP, USGS", substring = true).assertTextContains("USGS PAD-US", substring = true)
        } finally {
            restoreDefaultLayers()
        }
    }

    private fun isOn(id: String) = compose.onAllNodes(hasTestTag(layerTag(id)) and isToggleableOn()).fetchSemanticsNodes().isNotEmpty()

    /** Layer choices persist, so put the defaults back for the other tests. */
    private fun restoreDefaultLayers() {
        if (compose.onAllNodes(hasTestTag(layerTag(MapLayers.TOPO.id))).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag(LAYERS_BUTTON_TAG).performClick()
        }
        compose.onNodeWithTag(layerTag(MapLayers.TOPO.id)).performClick()
        listOf(MapLayers.PUBLIC_LANDS.id, MapLayers.HILLSHADE.id).forEach { id ->
            if (isOn(id)) compose.onNodeWithTag(layerTag(id)).performClick()
        }
        if (!isOn(MapLayers.TRAILS.id)) compose.onNodeWithTag(layerTag(MapLayers.TRAILS.id)).performClick()
        compose.waitUntil(5_000) { !isOn(MapLayers.PUBLIC_LANDS.id) && !isOn(MapLayers.HILLSHADE.id) }
    }

    private fun isToggleableOn() = SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On)

    @Test
    fun historicOverlayOpensTheSwipeCompare() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(ATTRIBUTION_BUTTON_TAG)).fetchSemanticsNodes().isNotEmpty() }
        try {
            compose.onNodeWithTag(LAYERS_BUTTON_TAG).performClick()
            compose.onNodeWithTag(layerTag(MapLayers.HISTORIC.id)).performClick()
            compose.waitUntil(5_000) { isOn(MapLayers.HISTORIC.id) }
            closeSheet()
            // The divider and the "which map is this" label appear over the map.
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(HISTORIC_DIVIDER_TAG)).fetchSemanticsNodes().isNotEmpty() }
            // The label waits for the sheet list (read from the archive, or the copy saved on the phone).
            compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag(HISTORIC_SHEET_TAG)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(HISTORIC_SHEET_TAG).assertIsDisplayed()
        } finally {
            // Historic off again, for the other tests.
            if (compose.onAllNodes(hasTestTag(layerTag(MapLayers.HISTORIC.id))).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithTag(LAYERS_BUTTON_TAG).performClick()
            }
            if (isOn(MapLayers.HISTORIC.id)) compose.onNodeWithTag(layerTag(MapLayers.HISTORIC.id)).performClick()
            compose.waitUntil(5_000) { !isOn(MapLayers.HISTORIC.id) }
            closeSheet()
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(HISTORIC_DIVIDER_TAG)).fetchSemanticsNodes().isEmpty() }
    }

    /** Back goes to the focused window: the layer sheet (a dialog), not the activity. */
    private fun closeSheet() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
    }
}
