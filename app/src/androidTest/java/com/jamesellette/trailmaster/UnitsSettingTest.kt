package com.jamesellette.trailmaster

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Switching units on the Profile tab changes what's shown, through the real DataStore. */
@RunWith(AndroidJUnit4::class)
class UnitsSettingTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun totalDistanceIn(vararg units: String) = SemanticsMatcher("Total distance in ${units.toList()}") { node ->
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        description.startsWith("Total distance:") && units.any { description.endsWith(" $it") }
    }

    private fun openProfile() {
        compose.onNode(hasText("Profile") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true)
            .performClick()
    }

    @Test
    fun switchingToMetricChangesDisplayedDistance() {
        openProfile()
        compose.onNodeWithText("Imperial (mi, ft)").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(totalDistanceIn("mi", "ft")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(totalDistanceIn("mi", "ft")).assertIsDisplayed()

        compose.onNodeWithText("Metric (km, m)").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(totalDistanceIn("km", "m")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(totalDistanceIn("km", "m")).assertIsDisplayed()
        compose.onNodeWithText("Metric (km, m)").assertIsSelected()
    }

    @After
    fun restoreImperial() {
        compose.onNodeWithText("Imperial (mi, ft)").performClick()
        compose.waitForIdle()
    }
}
