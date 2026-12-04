/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.jamesellette.trailmaster.navigation.WELCOME_START_TAG

/** A fresh install opens on the first-run welcome (Session 18A): tap past it so a test starts on the tabs. */
fun AndroidComposeTestRule<*, *>.skipWelcome() {
    waitForIdle()
    if (onAllNodes(hasTestTag(WELCOME_START_TAG)).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag(WELCOME_START_TAG).performClick()
        waitForIdle()
    }
}
