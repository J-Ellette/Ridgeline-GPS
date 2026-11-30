/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.ui.gallery.GallerySectionContent
import com.jamesellette.trailmaster.core.ui.gallery.gallerySections
import com.jamesellette.trailmaster.core.ui.theme.TrailMasterTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Renders every gallery section in every theme on a real device and saves PNGs to
 * `Android/data/<test package>/files/gallery/` for review. Fails if any section renders empty.
 */
@RunWith(AndroidJUnit4::class)
class GalleryScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private class Variant(val name: String, val wrap: @Composable (@Composable () -> Unit) -> Unit)

    private val variants = listOf(
        Variant("light") { TrailMasterTheme(darkTheme = false, content = it) },
        Variant("dark") { TrailMasterTheme(darkTheme = true, content = it) },
        Variant("hc_light") { TrailMasterTheme(darkTheme = false, highContrast = true, content = it) },
        Variant("hc_dark") { TrailMasterTheme(darkTheme = true, highContrast = true, content = it) },
        Variant("metric") { TrailMasterTheme(darkTheme = false, unitSystem = UnitSystem.METRIC, content = it) },
        Variant("font150") { content ->
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                TrailMasterTheme(darkTheme = false, content = content)
            }
        },
    )

    @Test
    fun everySectionRendersInEveryTheme() {
        var variantIndex by mutableIntStateOf(0)
        var sectionIndex by mutableIntStateOf(0)
        compose.setContent {
            variants[variantIndex].wrap {
                GallerySectionContent(
                    gallerySections[sectionIndex],
                    Modifier.width(411.dp).testTag(TAG),
                )
            }
        }

        val outDir = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "gallery",
        ).apply { mkdirs() }

        variants.forEachIndexed { v, variant ->
            gallerySections.forEachIndexed { s, section ->
                variantIndex = v
                sectionIndex = s
                compose.waitForIdle()
                val bitmap = compose.onNodeWithTag(TAG).captureToImage().asAndroidBitmap()
                assertTrue("${variant.name}/${section.key} rendered empty", bitmap.width > 0 && bitmap.height > 0)
                File(outDir, "${variant.name}_${section.key}.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }

    private companion object {
        const val TAG = "gallerySection"
    }
}
