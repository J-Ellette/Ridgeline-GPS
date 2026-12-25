/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.model

enum class UnitSystem { IMPERIAL, METRIC }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** The Explore map's panels that slide away to a tab (Session 23C3). */
enum class ExplorePanel { TOOLS, PLACES, TRAILS, ZOOM }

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
    val environmentalSensor: EnvironmentalSensorPair? = null,
    /** For heart-rate zones (Session 19B); null until the user enters it. Kept on the phone. */
    val maxHeartRate: Int? = null,
    /** What's being followed (Session 20A); null when nothing is. Kept so it survives a restart. */
    val following: FollowTarget? = null,
    /** Off-route alerts (Session 20A). */
    val offRoute: OffRouteSettings = OffRouteSettings(),
    /** Junction cues, spoken cues and the battery-saving screen (Session 20B). */
    val navigation: NavigationSettings = NavigationSettings(),
    /** Body stats (Session 22B), each null until entered. Kept on the phone. */
    val birthYear: Int? = null,
    val sex: Sex? = null,
    val heightCm: Double? = null,
    /** "Back up to my account": the body stats are copied to the account while this is on (Session 22B). */
    val bodyStatsSync: Boolean = false,
    /** When a body stat last changed on this phone (epoch ms), to tell which copy is newer; null if never. */
    val bodyStatsChangedAt: Long? = null,
    /** The hiking screen's stats sheet height, as last left (Session 23C2). */
    val hikeSheet: SheetHeight = SheetHeight.PEEK,
    /** The stats the sheet shows at Peek height, in order (Session 23C2). */
    val peekStats: List<HikeStat> = HikeStat.DEFAULT_PEEK,
    /** The Explore map's side panels slid away to a tab (Session 23C3). */
    val hiddenPanels: Set<ExplorePanel> = emptySet(),
    /** The hardest trails the hiker wants "Good today" to call good (Session 23H); null for any. */
    val hardestDifficulty: Difficulty? = null,
    /** The Outdoors map under the watch's map during a hike (Session 24F); off saves battery on both. */
    val watchMapPicture: Boolean = true,
) {
    val bodyStats: BodyStats get() = BodyStats(birthYear, sex, heightCm, bodyWeightKg, maxHeartRate)
}

enum class Sex { FEMALE, MALE, OTHER }

/** The hiker's body stats (Session 22B): health data, on the phone unless they choose to sync them. */
data class BodyStats(
    val birthYear: Int? = null,
    val sex: Sex? = null,
    val heightCm: Double? = null,
    val weightKg: Double? = null,
    val maxHeartRate: Int? = null,
) {
    val isEmpty: Boolean get() = this == BodyStats()

    /** Age this year, for "220 minus your age" (a rough guide to max heart rate). */
    fun age(year: Int): Int? = birthYear?.let { year - it }?.takeIf { it in 5..120 }

    companion object {
        val YEARS = 1900..2100
        val HEIGHTS_CM = 50.0..260.0
        val WEIGHTS_KG = 20.0..350.0
        val MAX_HEART_RATES = 100..230
    }
}

/** A Bluetooth sensor the user paired: its address and the name it advertised. */
data class PairedSensor(val address: String, val name: String)
