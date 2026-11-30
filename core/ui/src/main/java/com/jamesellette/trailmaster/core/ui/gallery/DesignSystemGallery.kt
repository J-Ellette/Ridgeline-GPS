/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.gallery

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Difficulty
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.Trail
import com.jamesellette.trailmaster.core.model.TrailShape
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.VerificationStatus
import com.jamesellette.trailmaster.core.ui.R
import com.jamesellette.trailmaster.core.ui.component.BottomSheetBody
import com.jamesellette.trailmaster.core.ui.component.DifficultyBadge
import com.jamesellette.trailmaster.core.ui.component.ElevationChip
import com.jamesellette.trailmaster.core.ui.component.RecordControls
import com.jamesellette.trailmaster.core.ui.component.StatTile
import com.jamesellette.trailmaster.core.ui.component.StatTileSize
import com.jamesellette.trailmaster.core.ui.component.TrailCard
import com.jamesellette.trailmaster.core.ui.theme.Spacing
import com.jamesellette.trailmaster.core.ui.theme.TrailMasterTheme
import com.jamesellette.trailmaster.core.ui.theme.TrailTheme
import java.time.Instant

/** One gallery section. Also used by GalleryScreenshotTest to render each section on a device. */
class GallerySection(val key: String, @StringRes val title: Int, val content: @Composable () -> Unit)

private val sampleTrails = listOf(
    Trail(
        id = "sample-1",
        name = "Alum Cave Trail to Mount LeConte",
        lengthMeters = 17_700.0,
        ascentMeters = 853.0,
        descentMeters = 853.0,
        shape = TrailShape.OUT_AND_BACK,
        difficulty = Difficulty.STRENUOUS,
        landManager = LandManager.NATIONAL_PARK,
        verificationStatus = VerificationStatus.VERIFIED,
        start = GeoPoint(35.629, -83.451),
        bounds = BoundingBox(35.629, -83.451, 35.654, -83.437),
        updatedAt = Instant.EPOCH,
    ),
    Trail(
        id = "sample-2",
        name = "Laurel Falls",
        lengthMeters = 4_000.0,
        ascentMeters = 152.0,
        descentMeters = 152.0,
        shape = TrailShape.LOOP,
        difficulty = Difficulty.EASY,
        landManager = LandManager.NATIONAL_FOREST,
        start = GeoPoint(35.678, -83.581),
        bounds = BoundingBox(35.670, -83.590, 35.680, -83.580),
        updatedAt = Instant.EPOCH,
    ),
)

@OptIn(ExperimentalLayoutApi::class)
val gallerySections: List<GallerySection> = listOf(
    GallerySection("colors", R.string.gallery_colors) {
        val scheme = MaterialTheme.colorScheme
        val trail = TrailTheme.colors
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            listOf(
                "Pri" to (scheme.primary to scheme.onPrimary),
                "Sec" to (scheme.secondary to scheme.onSecondary),
                "Ter" to (scheme.tertiary to scheme.onTertiary),
                "Err" to (scheme.error to scheme.onError),
                "Surf" to (scheme.surfaceContainerHigh to scheme.onSurface),
                "Rec" to (trail.recording to trail.onRecording),
                "Easy" to (trail.difficultyEasy to trail.onDifficulty),
                "Mod" to (trail.difficultyModerate to trail.onDifficulty),
                "Hard" to (trail.difficultyHard to trail.onDifficulty),
                "Stren" to (trail.difficultyStrenuous to trail.onDifficulty),
            ).forEach { (name, colors) -> Swatch(name, colors.first, colors.second) }
        }
    },
    GallerySection("type", R.string.gallery_type) {
        Column {
            Text("Headline", style = MaterialTheme.typography.headlineMedium)
            Text("Title large", style = MaterialTheme.typography.titleLarge)
            Text("Body large: trail descriptions and details.", style = MaterialTheme.typography.bodyLarge)
            Text("LABEL LARGE", style = MaterialTheme.typography.labelLarge)
            Text("10:08:11", style = TrailTheme.stats.valueLarge)
        }
    },
    GallerySection("stats", R.string.gallery_stats) {
        val units = TrailTheme.units
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            StatTile(stringResource(R.string.stat_distance), units.distance(6_920.0), size = StatTileSize.LARGE)
            StatTile(stringResource(R.string.stat_moving_time), com.jamesellette.trailmaster.core.model.Measurement(units.clock(8_051), ""), size = StatTileSize.LARGE)
            StatTile(stringResource(R.string.stat_pace), units.pace(1.3))
            StatTile(stringResource(R.string.stat_ascent), units.elevation(612.0))
            StatTile(stringResource(R.string.stat_elevation), units.elevation(1_874.0))
        }
    },
    GallerySection("trail_cards", R.string.gallery_trail_cards) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            sampleTrails.forEach { TrailCard(it, onClick = {}) }
        }
    },
    GallerySection("badges", R.string.gallery_badges) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Difficulty.entries.forEach { DifficultyBadge(it) }
            ElevationChip(gainMeters = 853.0, lossMeters = 410.0)
        }
    },
    GallerySection("record_controls", R.string.gallery_record_controls) {
        Column {
            RecordControls(status = null, onStart = {}, onPause = {}, onResume = {}, onStop = {})
            RecordControls(status = RecordingStatus.RECORDING, onStart = {}, onPause = {}, onResume = {}, onStop = {})
            RecordControls(status = RecordingStatus.PAUSED, onStart = {}, onPause = {}, onResume = {}, onStop = {})
        }
    },
    GallerySection("bottom_sheet", R.string.gallery_bottom_sheet) {
        // Rendered inline: a modal sheet can't be shown in a static preview.
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(top = Spacing.l)) {
                BottomSheetBody(title = stringResource(R.string.gallery_bottom_sheet)) {
                    Text(stringResource(R.string.gallery_sheet_body), style = MaterialTheme.typography.bodyLarge)
                    DifficultyBadge(Difficulty.MODERATE)
                }
            }
        }
    },
)

@Composable
private fun Swatch(name: String, fill: Color, onFill: Color) {
    Box(
        Modifier
            .size(64.dp)
            .background(fill, MaterialTheme.shapes.small)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center,
    ) {
        Text(name, color = onFill, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun GallerySectionContent(section: GallerySection, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(section.title), style = MaterialTheme.typography.titleMedium)
            section.content()
        }
    }
}

/** Every component on one scrollable page. */
@Composable
fun DesignSystemGallery(modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            gallerySections.forEach { GallerySectionContent(it) }
        }
    }
}

private const val PREVIEW_HEIGHT = 2400

@Preview(name = "Light", heightDp = PREVIEW_HEIGHT)
@Composable
private fun GalleryLightPreview() = TrailMasterTheme(darkTheme = false) { DesignSystemGallery() }

@Preview(name = "Dark", heightDp = PREVIEW_HEIGHT, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun GalleryDarkPreview() = TrailMasterTheme(darkTheme = true) { DesignSystemGallery() }

@Preview(name = "High contrast light", heightDp = PREVIEW_HEIGHT)
@Composable
private fun GalleryHighContrastLightPreview() =
    TrailMasterTheme(darkTheme = false, highContrast = true) { DesignSystemGallery() }

@Preview(name = "High contrast dark", heightDp = PREVIEW_HEIGHT, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun GalleryHighContrastDarkPreview() =
    TrailMasterTheme(darkTheme = true, highContrast = true) { DesignSystemGallery() }

@Preview(name = "Metric", heightDp = PREVIEW_HEIGHT)
@Composable
private fun GalleryMetricPreview() =
    TrailMasterTheme(darkTheme = false, unitSystem = UnitSystem.METRIC) { DesignSystemGallery() }

@Preview(name = "Font 1.5x", heightDp = PREVIEW_HEIGHT, fontScale = 1.5f)
@Composable
private fun GalleryLargeFontPreview() = TrailMasterTheme(darkTheme = false) { DesignSystemGallery() }
