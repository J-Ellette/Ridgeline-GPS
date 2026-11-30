/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG contrast for every text/background pair: 4.5:1 in standard themes, 7:1 in high contrast. */
class ContrastTest {
    private fun channel(c: Float): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun pairs(s: ColorScheme, t: TrailColors) = listOf(
        "onPrimary/primary" to (s.onPrimary to s.primary),
        "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
        "onSecondary/secondary" to (s.onSecondary to s.secondary),
        "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
        "onTertiary/tertiary" to (s.onTertiary to s.tertiary),
        "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
        "onError/error" to (s.onError to s.error),
        "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
        "onBackground/background" to (s.onBackground to s.background),
        "onSurface/surface" to (s.onSurface to s.surface),
        "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
        "onSurfaceVariant/surfaceVariant" to (s.onSurfaceVariant to s.surfaceVariant),
        "onSurface/surfaceContainerLow" to (s.onSurface to s.surfaceContainerLow),
        "onSurface/surfaceContainer" to (s.onSurface to s.surfaceContainer),
        "onSurface/surfaceContainerHighest" to (s.onSurface to s.surfaceContainerHighest),
        "onSurfaceVariant/surfaceContainerHigh" to (s.onSurfaceVariant to s.surfaceContainerHigh),
        "primary/surface" to (s.primary to s.surface),
        "inverseOnSurface/inverseSurface" to (s.inverseOnSurface to s.inverseSurface),
        "onDifficulty/easy" to (t.onDifficulty to t.difficultyEasy),
        "onDifficulty/moderate" to (t.onDifficulty to t.difficultyModerate),
        "onDifficulty/hard" to (t.onDifficulty to t.difficultyHard),
        "onDifficulty/strenuous" to (t.onDifficulty to t.difficultyStrenuous),
        "onRecording/recording" to (t.onRecording to t.recording),
        "elevationGain/surface" to (t.elevationGain to s.surface),
        "elevationLoss/surface" to (t.elevationLoss to s.surface),
        "elevationGain/surfaceContainerHighest" to (t.elevationGain to s.surfaceContainerHighest),
        "elevationLoss/surfaceContainerHighest" to (t.elevationLoss to s.surfaceContainerHighest),
    )

    private fun check(name: String, scheme: ColorScheme, trail: TrailColors, minimum: Double) {
        val failures = pairs(scheme, trail)
            .map { (pair, colors) -> pair to contrast(colors.first, colors.second) }
            .filter { it.second < minimum }
        assertTrue(
            "$name below $minimum:1 -> " + failures.joinToString { "${it.first}=${"%.2f".format(it.second)}" },
            failures.isEmpty(),
        )
    }

    @Test fun light() = check("light", LightColors, LightTrailColors, 4.5)

    @Test fun dark() = check("dark", DarkColors, DarkTrailColors, 4.5)

    @Test fun highContrastLight() = check("highContrastLight", HighContrastLightColors, HighContrastLightTrailColors, 7.0)

    @Test fun highContrastDark() = check("highContrastDark", HighContrastDarkColors, HighContrastDarkTrailColors, 7.0)
}
