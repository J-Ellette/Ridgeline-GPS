/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jamesellette.trailmaster.core.model.DiagnosticSensor
import com.jamesellette.trailmaster.feature.record.RECORD_SENSORS_TAG
import com.jamesellette.trailmaster.feature.record.SENSOR_DIAGNOSTICS_TAG
import com.jamesellette.trailmaster.feature.record.SENSOR_LEVEL_TAG
import com.jamesellette.trailmaster.feature.record.sensorTag
import com.jamesellette.trailmaster.navigation.BOTTOM_BAR_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensorDiagnosticsUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before fun pastTheWelcome() = compose.skipWelcome()

    @Test fun recordOpensAllSensorRowsAndLevelReference() {
        compose.onNode(hasText("Record") and hasAnyAncestor(hasTestTag(BOTTOM_BAR_TAG)), useUnmergedTree = true).performClick()
        compose.onNodeWithTag(RECORD_SENSORS_TAG).performClick()
        compose.onNodeWithTag(SENSOR_DIAGNOSTICS_TAG).assertIsDisplayed()
        DiagnosticSensor.entries.forEach { kind ->
            compose.onNodeWithTag(sensorTag(kind)).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag(SENSOR_LEVEL_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Guided compass check").performScrollTo().assertIsDisplayed()
    }
}
