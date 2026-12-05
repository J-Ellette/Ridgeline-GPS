/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.profile

import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.channels.awaitClose
import dagger.hilt.android.qualifiers.ApplicationContext
import android.net.NetworkCapabilities
import android.net.Network
import android.net.ConnectivityManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.integration.IntegrationManager
import com.jamesellette.trailmaster.core.integration.IntegrationStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ConnectedAppsViewModel @Inject constructor(
    private val manager: IntegrationManager,
    @ApplicationContext context: Context,
    val health: com.jamesellette.trailmaster.core.integration.health.HealthConnect,
    private val preferences: com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository,
    private val broker: com.jamesellette.trailmaster.core.integration.SignInBroker,
) : ViewModel() {
    /** A provider's sign-in page to open (Session 19B: Strava). */
    val signIn: StateFlow<com.jamesellette.trailmaster.core.integration.SignInRequest?> = broker.request

    val signInWaiting: Boolean get() = broker.waiting

    /** The user came back from the sign-in page without finishing. */
    fun cancelSignIn() = broker.cancel()

    /** Health Connect's route sharing (Session 19A), a separate opt-in. */
    val healthRoutes: StateFlow<Boolean> = preferences.preferences.map { it.healthConnectRoutes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setHealthRoutes(on: Boolean) {
        viewModelScope.launch { preferences.setHealthConnectRoutes(on) }
    }

    /** Whether the phone has a connection: queued syncs wait for one. */
    val online: StateFlow<Boolean> = callbackFlow {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        fun current() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            }
            override fun onLost(network: Network) {
                trySend(current())
            }
        }
        trySend(current())
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val statuses: StateFlow<List<IntegrationStatus>?> = manager.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Providers being connected or disconnected right now. */
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _failed = MutableStateFlow<String?>(null)

    /** A provider that couldn't be connected (shown once). */
    val failed: StateFlow<String?> = _failed.asStateFlow()

    fun consumeFailure() {
        _failed.value = null
    }

    fun connect(id: String) = work(id) {
        try {
            manager.connect(id)
        } catch (e: com.jamesellette.trailmaster.core.integration.SignInDeclinedException) {
            // They backed out at the provider's page: nothing to say.
        } catch (e: Exception) {
            android.util.Log.w("ConnectedApps", "Couldn't connect $id: ${e.javaClass.simpleName}: ${e.message}")
            _failed.value = id
        }
    }

    fun disconnect(id: String) = work(id) { manager.disconnect(id) }

    fun syncNow(id: String) = work(id) { manager.requestSync(id) }

    private fun work(id: String, block: suspend () -> Unit) {
        if (id in _busy.value) return
        _busy.value += id
        viewModelScope.launch {
            try {
                block()
            } finally {
                _busy.value -= id
            }
        }
    }
}
