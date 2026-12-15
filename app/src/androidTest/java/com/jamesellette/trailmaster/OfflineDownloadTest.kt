/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.jamesellette.trailmaster.core.data.offline.OFFLINE_HEADER
import com.jamesellette.trailmaster.core.data.offline.TileNetworkEntryPoint
import com.jamesellette.trailmaster.core.model.DownloadStatus
import com.jamesellette.trailmaster.core.model.OfflinePlanner
import com.jamesellette.trailmaster.feature.map.OPEN_3D_BUTTON_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_DOWNLOAD_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_PLAY_TAG
import com.jamesellette.trailmaster.feature.map.terrain.FLYOVER_SAMPLE_TAG
import com.jamesellette.trailmaster.feature.offline.NEW_DOWNLOAD_SCREEN_TAG
import com.jamesellette.trailmaster.feature.offline.NEW_DOWNLOAD_START_TAG
import com.jamesellette.trailmaster.feature.offline.OFFLINE_SCREEN_TAG
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Session 8's "done when": a downloaded area works in flight mode. Downloads the sample route's
 * corridor through the app, turns on airplane mode, and checks that every tile the region needs
 * (map and elevation, at every downloaded zoom) is served from the device.
 */
@RunWith(AndroidJUnit4::class)
class OfflineDownloadTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        *buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray(),
    )

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @org.junit.Before
    fun pastTheWelcome() = compose.skipWelcome()

    private val entryPoint by lazy {
        EntryPointAccessors.fromApplication(compose.activity.applicationContext, TileNetworkEntryPoint::class.java)
    }

    @After
    fun tearDown() {
        shell("cmd connectivity airplane-mode disable")
        runBlocking { entryPoint.offlineRegions().observeRegions().first().forEach { entryPoint.offlineRegions().delete(it.id) } }
    }

    @Test
    fun downloadedCorridorIsServedInFlightMode() {
        // Pick the route: the 3D view's sample, then "Download for offline".
        compose.onNodeWithTag(OPEN_3D_BUTTON_TAG).performClick()
        compose.onNodeWithTag(FLYOVER_SAMPLE_TAG).performClick()
        compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag(FLYOVER_PLAY_TAG) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(FLYOVER_DOWNLOAD_TAG).performClick()

        // Defaults: the map's layers (Topo), elevation, zoom 10-16.
        compose.onNodeWithTag(NEW_DOWNLOAD_SCREEN_TAG).assertExists()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(NEW_DOWNLOAD_START_TAG) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(NEW_DOWNLOAD_START_TAG).performClick()
        compose.onNodeWithTag(OFFLINE_SCREEN_TAG).assertExists()

        // Wait for the download, and check the card says so.
        val region = runBlocking {
            val repo = entryPoint.offlineRegions()
            var current = repo.observeRegions().first().single()
            val deadline = System.currentTimeMillis() + 240_000
            while (current.status != DownloadStatus.COMPLETE && System.currentTimeMillis() < deadline) {
                assertTrue("download failed: ${current.lastError}", current.status != DownloadStatus.FAILED)
                Thread.sleep(1_000)
                current = repo.observeRegions().first().single()
            }
            current
        }
        assertEquals(DownloadStatus.COMPLETE, region.status)
        assertEquals(region.tileCount, region.tilesDone)
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Ready offline", substring = true)).fetchSemanticsNodes().isNotEmpty() }

        // Flight mode: every tile of the region comes from the device.
        shell("cmd connectivity airplane-mode enable")
        Thread.sleep(3_000)
        val client = entryPoint.tileNetwork().mapClient
        val urls = OfflinePlanner.urls(region.spec).toList()
        assertEquals(region.tileCount, urls.size.toLong())
        assertTrue(urls.any { "mapterhorn.com/15/" in it } && urls.any { "USGSTopo/MapServer/tile/16/" in it })
        urls.forEach { url ->
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertEquals(url, "1", response.header(OFFLINE_HEADER))
                assertTrue(url, response.code == 200 || response.code == 404)
                if (response.code == 200) assertTrue(url, (response.body?.bytes()?.size ?: 0) > 0)
            }
        }
    }

    private fun shell(command: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
    }
}
