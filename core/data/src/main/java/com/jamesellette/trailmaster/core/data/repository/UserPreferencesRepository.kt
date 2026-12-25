/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.jamesellette.trailmaster.core.model.BodyStats
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.Sex
import com.jamesellette.trailmaster.core.model.SheetHeight
import com.jamesellette.trailmaster.core.model.PairedSensor
import com.jamesellette.trailmaster.core.model.EnvironmentalProtocol
import com.jamesellette.trailmaster.core.model.EnvironmentalSensorPair
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.NavigationSettings
import com.jamesellette.trailmaster.core.model.OffRouteSettings
import com.jamesellette.trailmaster.core.model.PoiGroup
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import com.jamesellette.trailmaster.core.model.CoordinateFormat
import com.jamesellette.trailmaster.core.model.ExplorePanel
import com.jamesellette.trailmaster.core.model.HikeStat
import com.jamesellette.trailmaster.core.model.HikingPace
import com.jamesellette.trailmaster.core.model.NorthReference
import com.jamesellette.trailmaster.core.model.RecordingMode

interface UserPreferencesRepository {
    val preferences: Flow<UserPreferences>
    suspend fun setUnitSystem(unitSystem: UnitSystem)
    suspend fun setThemeMode(themeMode: ThemeMode)
    suspend fun setHighContrast(enabled: Boolean)
    suspend fun setMapLayers(selection: LayerSelection)

    /** Changes the layer selection in one atomic read-modify-write, so quick taps all count. */
    suspend fun updateMapLayers(transform: (LayerSelection) -> LayerSelection)

    /** Changes the POI chips in one atomic read-modify-write. */
    suspend fun updatePoiGroups(transform: (Set<PoiGroup>) -> Set<PoiGroup>)

    suspend fun setHikingPace(pace: HikingPace)
    suspend fun setRecordingMode(mode: RecordingMode)
    suspend fun setOnboardingDone()
    /** The hiking screen's stats sheet height (Session 23C2). */
    suspend fun setHikeSheet(height: SheetHeight)

    /** The stats shown at the sheet's Peek height, in order (Session 23C2). */
    suspend fun setPeekStats(stats: List<HikeStat>)

    /** Slides an Explore panel away to its tab, or back (Session 23C3). */
    suspend fun setPanelHidden(panel: ExplorePanel, hidden: Boolean)

    suspend fun setBatteryPromptShown()
    suspend fun setCoordinateFormat(format: CoordinateFormat)
    suspend fun setNorthReference(north: NorthReference)
    suspend fun setBodyWeight(kg: Double?)
    suspend fun setHealthConnectRoutes(enabled: Boolean)

    /** Pairs (or, with null, forgets) the heart-rate strap. */
    suspend fun setHeartRateStrap(sensor: PairedSensor?)
    suspend fun setEnvironmentalSensor(sensor: EnvironmentalSensorPair?)

    suspend fun setMaxHeartRate(bpm: Int?)

    /** Starts following [target] (Session 20A), or with null stops. */
    suspend fun setFollowing(target: FollowTarget?)

    suspend fun setOffRouteSettings(settings: OffRouteSettings)

    /** Junction cues, spoken cues and the battery-saving screen (Session 20B). */
    suspend fun setNavigationSettings(settings: NavigationSettings)

    suspend fun setBirthYear(year: Int?)
    suspend fun setSex(sex: Sex?)
    suspend fun setHeight(cm: Double?)

    /** Replaces all body stats at once, e.g. with the account's copy; [changedAt] is when they last changed. */
    suspend fun setBodyStats(stats: BodyStats, changedAt: Long?)

    suspend fun setBodyStatsSync(enabled: Boolean)

    /** The hardest trails "Good today" calls good (Session 23H); null for any. */
    suspend fun setHardestDifficulty(difficulty: com.jamesellette.trailmaster.core.model.Difficulty?)

    /** The Outdoors map under the watch's map (Session 24F). */
    suspend fun setWatchMapPicture(enabled: Boolean)
}

internal class DataStoreUserPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : UserPreferencesRepository {

    override val preferences: Flow<UserPreferences> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            val defaults = UserPreferences()
            UserPreferences(
                unitSystem = prefs[UNIT_SYSTEM].toEnum(defaults.unitSystem),
                themeMode = prefs[THEME_MODE].toEnum(defaults.themeMode),
                highContrast = prefs[HIGH_CONTRAST] ?: defaults.highContrast,
                mapLayers = prefs.mapLayers(),
                poiGroups = prefs.poiGroups(),
                hikingPace = prefs[HIKING_PACE].toEnum(defaults.hikingPace),
                recordingMode = prefs[RECORDING_MODE].toEnum(defaults.recordingMode),
                onboardingDone = prefs[ONBOARDING_DONE] ?: false,
                batteryPromptShown = prefs[BATTERY_PROMPT] ?: false,
                coordinateFormat = prefs[COORDINATE_FORMAT].toEnum(defaults.coordinateFormat),
                northReference = prefs[NORTH_REFERENCE].toEnum(defaults.northReference),
                bodyWeightKg = prefs[BODY_WEIGHT]?.takeIf { it > 0 },
                healthConnectRoutes = prefs[HEALTH_CONNECT_ROUTES] ?: false,
                heartRateStrap = prefs[HR_STRAP_ADDRESS]?.let { PairedSensor(it, prefs[HR_STRAP_NAME].orEmpty()) },
                environmentalSensor = prefs[ENV_ADDRESS]?.let { address ->
                    prefs[ENV_PROTOCOL]?.let { protocol -> EnvironmentalProtocol.entries.firstOrNull { it.name == protocol } }?.let {
                        EnvironmentalSensorPair(address, prefs[ENV_NAME] ?: address, it)
                    }
                },
                maxHeartRate = prefs[MAX_HEART_RATE]?.takeIf { it > 0 },
                birthYear = prefs[BIRTH_YEAR]?.takeIf { it > 0 },
                sex = prefs[SEX]?.let { v -> Sex.entries.firstOrNull { it.name == v } },
                heightCm = prefs[HEIGHT_CM]?.takeIf { it > 0 },
                bodyStatsSync = prefs[BODY_STATS_SYNC] ?: false,
                bodyStatsChangedAt = prefs[BODY_STATS_CHANGED_AT],
                hikeSheet = prefs[HIKE_SHEET].toEnum(defaults.hikeSheet),
                peekStats = HikeStat.parse(prefs[PEEK_STATS]),
                hiddenPanels = prefs[HIDDEN_PANELS]?.mapNotNullTo(HashSet()) { n -> ExplorePanel.entries.firstOrNull { it.name == n } }.orEmpty(),
                hardestDifficulty = prefs[HARDEST]?.let { v -> com.jamesellette.trailmaster.core.model.Difficulty.entries.firstOrNull { it.name == v } },
                watchMapPicture = prefs[WATCH_MAP_PICTURE] ?: defaults.watchMapPicture,
                following = prefs.following(),
                offRoute = OffRouteSettings(
                    enabled = prefs[OFF_ROUTE_ON] ?: true,
                    distanceMeters = prefs[OFF_ROUTE_DISTANCE]?.takeIf { it > 0 } ?: OffRouteSettings.DEFAULT_DISTANCE,
                    delaySeconds = prefs[OFF_ROUTE_DELAY]?.takeIf { it > 0 } ?: OffRouteSettings.DEFAULT_DELAY,
                    sound = prefs[OFF_ROUTE_SOUND] ?: true,
                    vibrate = prefs[OFF_ROUTE_VIBRATE] ?: true,
                ),
                navigation = NavigationSettings(
                    turnCues = prefs[NAV_TURN_CUES] ?: true,
                    spoken = prefs[NAV_SPOKEN] ?: false,
                    batterySavingScreen = prefs[NAV_SAVING_SCREEN] ?: true,
                    waypointCues = prefs[NAV_WAYPOINTS] ?: true,
                    storyPassages = prefs[NAV_STORY_PASSAGES] ?: false,
                ),
            )
        }
        .distinctUntilChanged()

    override suspend fun setUnitSystem(unitSystem: UnitSystem) {
        dataStore.edit { it[UNIT_SYSTEM] = unitSystem.name }
    }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { it[THEME_MODE] = themeMode.name }
    }

    override suspend fun setHighContrast(enabled: Boolean) {
        dataStore.edit { it[HIGH_CONTRAST] = enabled }
    }

    override suspend fun setMapLayers(selection: LayerSelection) = updateMapLayers { selection }

    override suspend fun updateMapLayers(transform: (LayerSelection) -> LayerSelection) {
        dataStore.edit {
            val selection = transform(it.mapLayers())
            it[MAP_BASE_LAYER] = selection.baseId
            it[MAP_OVERLAYS] = selection.overlayIds
            val carrier = selection.carrier
            if (carrier == null) it.remove(MAP_CARRIER) else it[MAP_CARRIER] = carrier
        }
    }

    override suspend fun updatePoiGroups(transform: (Set<PoiGroup>) -> Set<PoiGroup>) {
        dataStore.edit { it[POI_GROUPS] = transform(it.poiGroups()).mapTo(HashSet()) { g -> g.name } }
    }

    override suspend fun setHikingPace(pace: HikingPace) {
        dataStore.edit { it[HIKING_PACE] = pace.name }
    }

    override suspend fun setRecordingMode(mode: RecordingMode) {
        dataStore.edit { it[RECORDING_MODE] = mode.name }
    }

    override suspend fun setOnboardingDone() {
        dataStore.edit { it[ONBOARDING_DONE] = true }
    }

    override suspend fun setHikeSheet(height: SheetHeight) {
        dataStore.edit { it[HIKE_SHEET] = height.name }
    }

    override suspend fun setPeekStats(stats: List<HikeStat>) {
        dataStore.edit { it[PEEK_STATS] = HikeStat.format(stats) }
    }

    override suspend fun setPanelHidden(panel: ExplorePanel, hidden: Boolean) {
        dataStore.edit {
            val now = it[HIDDEN_PANELS].orEmpty()
            it[HIDDEN_PANELS] = if (hidden) now + panel.name else now - panel.name
        }
    }

    override suspend fun setBatteryPromptShown() {
        dataStore.edit { it[BATTERY_PROMPT] = true }
    }

    override suspend fun setCoordinateFormat(format: CoordinateFormat) {
        dataStore.edit { it[COORDINATE_FORMAT] = format.name }
    }

    override suspend fun setNorthReference(north: NorthReference) {
        dataStore.edit { it[NORTH_REFERENCE] = north.name }
    }

    override suspend fun setBodyWeight(kg: Double?) {
        dataStore.edit {
            if (kg == null || kg <= 0) it.remove(BODY_WEIGHT) else it[BODY_WEIGHT] = kg
            it[BODY_STATS_CHANGED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun setHealthConnectRoutes(enabled: Boolean) {
        dataStore.edit { it[HEALTH_CONNECT_ROUTES] = enabled }
    }

    override suspend fun setHeartRateStrap(sensor: PairedSensor?) {
        dataStore.edit {
            if (sensor == null) {
                it.remove(HR_STRAP_ADDRESS)
                it.remove(HR_STRAP_NAME)
            } else {
                it[HR_STRAP_ADDRESS] = sensor.address
                it[HR_STRAP_NAME] = sensor.name
            }
        }
    }

    override suspend fun setEnvironmentalSensor(sensor: EnvironmentalSensorPair?) {
        dataStore.edit {
            if (sensor == null) {
                it.remove(ENV_ADDRESS); it.remove(ENV_NAME); it.remove(ENV_PROTOCOL)
            } else {
                it[ENV_ADDRESS] = sensor.address
                it[ENV_NAME] = sensor.name
                it[ENV_PROTOCOL] = sensor.protocol.name
            }
        }
    }

    override suspend fun setBirthYear(year: Int?) = editStat { if (year == null || year <= 0) it.remove(BIRTH_YEAR) else it[BIRTH_YEAR] = year }

    override suspend fun setSex(sex: Sex?) = editStat { if (sex == null) it.remove(SEX) else it[SEX] = sex.name }

    override suspend fun setHeight(cm: Double?) = editStat { if (cm == null || cm <= 0) it.remove(HEIGHT_CM) else it[HEIGHT_CM] = cm }

    override suspend fun setBodyStats(stats: BodyStats, changedAt: Long?) {
        dataStore.edit {
            fun <T> put(key: Preferences.Key<T>, value: T?) { if (value == null) it.remove(key) else it[key] = value }
            put(BIRTH_YEAR, stats.birthYear)
            put(SEX, stats.sex?.name)
            put(HEIGHT_CM, stats.heightCm)
            put(BODY_WEIGHT, stats.weightKg)
            put(MAX_HEART_RATE, stats.maxHeartRate)
            put(BODY_STATS_CHANGED_AT, changedAt)
        }
    }

    override suspend fun setBodyStatsSync(enabled: Boolean) {
        dataStore.edit { it[BODY_STATS_SYNC] = enabled }
    }

    override suspend fun setHardestDifficulty(difficulty: com.jamesellette.trailmaster.core.model.Difficulty?) {
        dataStore.edit { if (difficulty == null) it.remove(HARDEST) else it[HARDEST] = difficulty.name }
    }

    override suspend fun setWatchMapPicture(enabled: Boolean) {
        dataStore.edit { it[WATCH_MAP_PICTURE] = enabled }
    }

    private suspend fun editStat(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        dataStore.edit {
            change(it)
            it[BODY_STATS_CHANGED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun setMaxHeartRate(bpm: Int?) {
        dataStore.edit {
            if (bpm == null || bpm <= 0) it.remove(MAX_HEART_RATE) else it[MAX_HEART_RATE] = bpm
            it[BODY_STATS_CHANGED_AT] = System.currentTimeMillis()
        }
    }

    override suspend fun setFollowing(target: FollowTarget?) {
        dataStore.edit {
            listOf(FOLLOW_KIND, FOLLOW_ID, FOLLOW_NAME).forEach { k -> it.remove(k) }
            listOf(FOLLOW_LAT, FOLLOW_LON).forEach { k -> it.remove(k) }
            it.remove(FOLLOW_REVERSED)
            if (target != null) {
                it[FOLLOW_KIND] = target.kind.name
                it[FOLLOW_ID] = target.id
                it[FOLLOW_NAME] = target.name
                it[FOLLOW_REVERSED] = target.reversed
                target.point?.let { p ->
                    it[FOLLOW_LAT] = p.latitude
                    it[FOLLOW_LON] = p.longitude
                }
            }
        }
    }

    override suspend fun setOffRouteSettings(settings: OffRouteSettings) {
        dataStore.edit {
            it[OFF_ROUTE_ON] = settings.enabled
            it[OFF_ROUTE_DISTANCE] = settings.distanceMeters
            it[OFF_ROUTE_DELAY] = settings.delaySeconds
            it[OFF_ROUTE_SOUND] = settings.sound
            it[OFF_ROUTE_VIBRATE] = settings.vibrate
        }
    }

    override suspend fun setNavigationSettings(settings: NavigationSettings) {
        dataStore.edit {
            it[NAV_TURN_CUES] = settings.turnCues
            it[NAV_SPOKEN] = settings.spoken
            it[NAV_SAVING_SCREEN] = settings.batterySavingScreen
            it[NAV_WAYPOINTS] = settings.waypointCues
            it[NAV_STORY_PASSAGES] = settings.storyPassages
        }
    }

    private companion object {
        val FOLLOW_KIND = stringPreferencesKey("follow_kind")
        val FOLLOW_ID = stringPreferencesKey("follow_id")
        val FOLLOW_NAME = stringPreferencesKey("follow_name")
        val FOLLOW_REVERSED = booleanPreferencesKey("follow_reversed")
        val FOLLOW_LAT = doublePreferencesKey("follow_lat")
        val FOLLOW_LON = doublePreferencesKey("follow_lon")
        val OFF_ROUTE_ON = booleanPreferencesKey("off_route_on")
        val OFF_ROUTE_DISTANCE = intPreferencesKey("off_route_distance_m")
        val OFF_ROUTE_DELAY = intPreferencesKey("off_route_delay_s")
        val OFF_ROUTE_SOUND = booleanPreferencesKey("off_route_sound")
        val OFF_ROUTE_VIBRATE = booleanPreferencesKey("off_route_vibrate")
        val NAV_TURN_CUES = booleanPreferencesKey("nav_turn_cues")
        val NAV_SPOKEN = booleanPreferencesKey("nav_spoken")
        val NAV_SAVING_SCREEN = booleanPreferencesKey("nav_saving_screen")
        val NAV_WAYPOINTS = booleanPreferencesKey("nav_waypoints")
        val NAV_STORY_PASSAGES = booleanPreferencesKey("nav_story_passages")

        /** The followed target; an unknown kind (from a future version) or a broken point means none. */
        fun Preferences.following(): FollowTarget? {
            val kind = this[FOLLOW_KIND]?.let { k -> FollowKind.entries.firstOrNull { it.name == k } } ?: return null
            val point = this[FOLLOW_LAT]?.let { lat -> this[FOLLOW_LON]?.let { lon -> runCatching { GeoPoint(lat, lon) }.getOrNull() } }
            if (kind == FollowKind.POINT && point == null) return null
            return FollowTarget(kind, this[FOLLOW_ID].orEmpty(), this[FOLLOW_NAME].orEmpty(), this[FOLLOW_REVERSED] ?: false, point)
        }

        val HR_STRAP_ADDRESS = stringPreferencesKey("hr_strap_address")
        val HR_STRAP_NAME = stringPreferencesKey("hr_strap_name")
        val ENV_ADDRESS = stringPreferencesKey("environmental_address")
        val ENV_NAME = stringPreferencesKey("environmental_name")
        val ENV_PROTOCOL = stringPreferencesKey("environmental_protocol")
        val MAX_HEART_RATE = intPreferencesKey("max_heart_rate")
        val BODY_WEIGHT = doublePreferencesKey("body_weight_kg")
        val BIRTH_YEAR = intPreferencesKey("birth_year")
        val SEX = stringPreferencesKey("sex")
        val HEIGHT_CM = doublePreferencesKey("height_cm")
        val BODY_STATS_SYNC = booleanPreferencesKey("body_stats_sync")
        val BODY_STATS_CHANGED_AT = longPreferencesKey("body_stats_changed_at")
        val HEALTH_CONNECT_ROUTES = booleanPreferencesKey("health_connect_routes")
        val COORDINATE_FORMAT = stringPreferencesKey("coordinate_format")
        val NORTH_REFERENCE = stringPreferencesKey("north_reference")
        val HIKING_PACE = stringPreferencesKey("hiking_pace")
        val RECORDING_MODE = stringPreferencesKey("recording_mode")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val BATTERY_PROMPT = booleanPreferencesKey("battery_prompt_shown")
        val HIKE_SHEET = stringPreferencesKey("hike_sheet")
        val PEEK_STATS = stringPreferencesKey("peek_stats")
        val HIDDEN_PANELS = stringSetPreferencesKey("explore_hidden_panels")
        val HARDEST = stringPreferencesKey("good_today_hardest")
        val WATCH_MAP_PICTURE = booleanPreferencesKey("watch_map_picture")
        val UNIT_SYSTEM = stringPreferencesKey("unit_system")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val MAP_BASE_LAYER = stringPreferencesKey("map_base_layer")
        val MAP_OVERLAYS = stringSetPreferencesKey("map_overlays")
        val MAP_CARRIER = stringPreferencesKey("map_cell_carrier")
        val POI_GROUPS = stringSetPreferencesKey("poi_groups")

        /** Unknown names (from a future version) are dropped; never set means the defaults. */
        fun Preferences.poiGroups(): Set<PoiGroup> =
            this[POI_GROUPS]?.mapNotNullTo(HashSet()) { name -> PoiGroup.entries.firstOrNull { it.name == name } } ?: PoiGroup.DEFAULT

        val DEFAULT_LAYERS = UserPreferences().mapLayers

        fun Preferences.mapLayers() = LayerSelection(
            baseId = this[MAP_BASE_LAYER] ?: DEFAULT_LAYERS.baseId,
            overlayIds = this[MAP_OVERLAYS] ?: DEFAULT_LAYERS.overlayIds,
            carrier = this[MAP_CARRIER],
        ).sanitized()

        /** Unknown or missing values (e.g. from a future version) fall back to the default. */
        inline fun <reified E : Enum<E>> String?.toEnum(default: E): E =
            enumValues<E>().firstOrNull { it.name == this } ?: default
    }
}
