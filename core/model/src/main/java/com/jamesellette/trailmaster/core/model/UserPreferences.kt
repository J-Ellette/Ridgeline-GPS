/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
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
    /** The POI chips switched on on the map. */
    val poiGroups: Set<PoiGroup> = PoiGroup.DEFAULT,
    /** How fast the user hikes, for time estimates (Session 16). */
    val hikingPace: HikingPace = HikingPace.AVERAGE,
    /** GPS recording: every second, or less often to save battery (Session 18A). */
    val recordingMode: RecordingMode = RecordingMode.HIGH_ACCURACY,
    /** The first-run welcome has been seen. */
    val onboardingDone: Boolean = false,
    /** The battery-optimisation explanation has been shown once (Session 18A). */
    val batteryPromptShown: Boolean = false,
    /** How coordinates are shown and copied (Session 18B). */
    val coordinateFormat: CoordinateFormat = CoordinateFormat.DECIMAL,
    /** True or magnetic north for the compass (Session 18B). */
    val northReference: NorthReference = NorthReference.TRUE,
    /** For calorie estimates (Session 19A); null until the user enters it. Kept on the phone. */
    val bodyWeightKg: Double? = null,
    /** Send hikes' GPS routes to Health Connect too: a separate opt-in (Session 19A). */
    val healthConnectRoutes: Boolean = false,
    /** The Bluetooth heart-rate strap paired in Connected apps (Session 19B); null when none. */
    val heartRateStrap: PairedSensor? = null,
    /** For heart-rate zones (Session 19B); null until the user enters it. Kept on the phone. */
    val maxHeartRate: Int? = null,
    /** What's being followed (Session 20A); null when nothing is. Kept so it survives a restart. */
    val following: FollowTarget? = null,
    /** Off-route alerts (Session 20A). */
    val offRoute: OffRouteSettings = OffRouteSettings(),
    /** Junction cues, spoken cues and the battery-saving screen (Session 20B). */
    val navigation: NavigationSettings = NavigationSettings(),
)

/** A Bluetooth sensor the user paired: its address and the name it advertised. */
data class PairedSensor(val address: String, val name: String)
