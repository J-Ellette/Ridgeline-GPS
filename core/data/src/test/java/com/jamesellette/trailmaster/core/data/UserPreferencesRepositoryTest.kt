/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.jamesellette.trailmaster.core.data.repository.DataStoreUserPreferencesRepository
import com.jamesellette.trailmaster.core.model.LayerSelection
import com.jamesellette.trailmaster.core.model.MapLayers
import com.jamesellette.trailmaster.core.model.ThemeMode
import com.jamesellette.trailmaster.core.model.UnitSystem
import com.jamesellette.trailmaster.core.model.UserPreferences
import com.jamesellette.trailmaster.core.model.EnvironmentalProtocol
import com.jamesellette.trailmaster.core.model.EnvironmentalSensorPair
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Uses an in-memory DataStore: the file-backed one can't replace its file on the Windows JVM
 * (it works on Android, and the instrumented UnitsSettingTest covers the real store).
 */
class UserPreferencesRepositoryTest {
    private class InMemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val mutex = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }

    private fun newStore(): DataStore<Preferences> = InMemoryDataStore()

    @Test
    fun defaultsAreImperialSystemThemeNoHighContrast() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        assertEquals(UserPreferences(UnitSystem.IMPERIAL, ThemeMode.SYSTEM, false), repo.preferences.first())
    }

    @Test
    fun changesArePersisted() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        repo.setUnitSystem(UnitSystem.METRIC)
        repo.setThemeMode(ThemeMode.DARK)
        repo.setHighContrast(true)
        assertEquals(UserPreferences(UnitSystem.METRIC, ThemeMode.DARK, true), repo.preferences.first())
    }

    @Test
    fun unknownStoredValueFallsBackToDefault() = runTest {
        val store = newStore()
        store.edit { it[stringPreferencesKey("unit_system")] = "NAUTICAL" }
        val repo = DataStoreUserPreferencesRepository(store)
        assertEquals(UnitSystem.IMPERIAL, repo.preferences.first().unitSystem)
    }

    @Test
    fun environmentalPairPersistsAndCanBeForgotten() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        val pair = EnvironmentalSensorPair("AA:BB:CC:DD:EE:FF", "Ruuvi", EnvironmentalProtocol.RUUVI)
        repo.setEnvironmentalSensor(pair)
        assertEquals(pair, repo.preferences.first().environmentalSensor)
        repo.setEnvironmentalSensor(null)
        assertEquals(null, repo.preferences.first().environmentalSensor)
    }

    @Test
    fun mapLayersPersistIncludingNoOverlays() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        assertEquals(MapLayers.DEFAULT_SELECTION, repo.preferences.first().mapLayers)
        repo.setMapLayers(LayerSelection(MapLayers.AERIAL.id, emptySet()))
        assertEquals(LayerSelection(MapLayers.AERIAL.id, emptySet()), repo.preferences.first().mapLayers)
        repo.setMapLayers(LayerSelection(MapLayers.TOPO.id, setOf(MapLayers.PUBLIC_LANDS.id, MapLayers.HILLSHADE.id)))
        assertEquals(setOf(MapLayers.PUBLIC_LANDS.id, MapLayers.HILLSHADE.id), repo.preferences.first().mapLayers.overlayIds)
    }

    @Test
    fun removedLayersFallBackToDefaults() = runTest {
        val store = newStore()
        store.edit {
            it[stringPreferencesKey("map_base_layer")] = "old-layer"
            it[stringSetPreferencesKey("map_overlays")] = setOf("gone", MapLayers.TOPO.id, MapLayers.HILLSHADE.id)
        }
        val layers = DataStoreUserPreferencesRepository(store).preferences.first().mapLayers
        assertEquals(LayerSelection(MapLayers.TOPO.id, setOf(MapLayers.HILLSHADE.id)), layers)
    }

    @Test
    fun updatesBuildOnEachOther() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        repo.updateMapLayers { it.withBase(MapLayers.AERIAL.id) }
        repo.updateMapLayers { it.toggle(MapLayers.PUBLIC_LANDS.id) }
        repo.updateMapLayers { it.toggle(MapLayers.TRAILS.id) }
        assertEquals(LayerSelection(MapLayers.AERIAL.id, setOf(MapLayers.PUBLIC_LANDS.id)), repo.preferences.first().mapLayers)
    }

    @Test fun cellCarrierPersistsAndCanBeCleared() = runTest {
        val repo = DataStoreUserPreferencesRepository(newStore())
        repo.updateMapLayers { it.copy(carrier = "att") }
        repo.updateMapLayers { it.toggle(MapLayers.COVERAGE.id) }
        assertEquals("att", repo.preferences.first().mapLayers.carrier)
        repo.updateMapLayers { it.copy(carrier = null) }
        assertEquals(null, repo.preferences.first().mapLayers.carrier)
    }
}
