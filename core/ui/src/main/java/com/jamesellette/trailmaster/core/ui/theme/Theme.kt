/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.Coordinates
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UnitFormatter
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UserPreferences

val LocalTrailColors = staticCompositionLocalOf { LightTrailColors }
val LocalStatTypography = staticCompositionLocalOf { TrailStatTypography }
val LocalUnitFormatter = staticCompositionLocalOf { UnitFormatter() }

/** The coordinate format chosen on Profile (Session 18B). */
val LocalCoordinateFormat = staticCompositionLocalOf { CoordinateFormat.DECIMAL }

/** Which theme is showing, for things that draw their own colours (the map style). */
data class ThemeAppearance(val dark: Boolean, val highContrast: Boolean)

val LocalThemeAppearance = staticCompositionLocalOf { ThemeAppearance(dark = false, highContrast = false) }

/**
 * App theme. Wallpaper-based (dynamic) colour is deliberately not used, so map overlays and
 * difficulty colours look the same on every phone.
 */
@Composable
fun TrailMasterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    highContrast: Boolean = false,
    unitSystem: UnitSystem = UnitSystem.IMPERIAL,
    coordinateFormat: CoordinateFormat = CoordinateFormat.DECIMAL,
    content: @Composable () -> Unit,
) {
    val colorScheme: ColorScheme
    val trailColors: TrailColors
    when {
        highContrast && darkTheme -> { colorScheme = HighContrastDarkColors; trailColors = HighContrastDarkTrailColors }
        highContrast -> { colorScheme = HighContrastLightColors; trailColors = HighContrastLightTrailColors }
        darkTheme -> { colorScheme = DarkColors; trailColors = DarkTrailColors }
        else -> { colorScheme = LightColors; trailColors = LightTrailColors }
    }
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(unitSystem, locale) { UnitFormatter(unitSystem, locale) }

    CompositionLocalProvider(
        LocalTrailColors provides trailColors,
        LocalStatTypography provides TrailStatTypography,
        LocalUnitFormatter provides formatter,
        LocalCoordinateFormat provides coordinateFormat,
        LocalThemeAppearance provides ThemeAppearance(darkTheme, highContrast),
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = TrailTypography, content = content)
    }
}

/** Applies saved [UserPreferences]: theme mode, high contrast and units. */
@Composable
fun TrailMasterTheme(preferences: UserPreferences, content: @Composable () -> Unit) {
    val dark = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    TrailMasterTheme(dark, preferences.highContrast, preferences.unitSystem, preferences.coordinateFormat, content)
}

/** Shortcuts: `TrailTheme.colors.recording`, `TrailTheme.stats.valueLarge`, `TrailTheme.units`. */
object TrailTheme {
    val colors: TrailColors
        @Composable @ReadOnlyComposable get() = LocalTrailColors.current
    val stats: StatTypography
        @Composable @ReadOnlyComposable get() = LocalStatTypography.current
    val units: UnitFormatter
        @Composable @ReadOnlyComposable get() = LocalUnitFormatter.current
    val appearance: ThemeAppearance
        @Composable @ReadOnlyComposable get() = LocalThemeAppearance.current

    /** A point in the chosen coordinate format: `TrailTheme.coordinates(point)`. */
    @Composable @ReadOnlyComposable
    fun coordinates(point: GeoPoint): String = Coordinates.format(point, LocalCoordinateFormat.current)
}
