package com.jamesellette.trailmaster.core.model

enum class UnitSystem { IMPERIAL, METRIC }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class UserPreferences(
    val unitSystem: UnitSystem = UnitSystem.IMPERIAL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** "Sunlight mode": the high-contrast colour schemes. */
    val highContrast: Boolean = false,
    /** The map's base layer and overlays, kept between launches. */
    val mapLayers: LayerSelection = MapLayers.DEFAULT_SELECTION,
)
