/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.trails

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.jamesellette.trailmaster.core.database.dao.TrailRegionDao
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.TrailRegionFile
import com.jamesellette.trailmaster.core.model.isLongDistance
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fetches a state's trails by itself the first time the user browses there with a signal, so Explore
 * works anywhere without a trip to the Offline tab. States are small (the largest, California, is about
 * 6 MB). A state the user deleted isn't fetched again automatically, and it can be switched off.
 */
@Singleton
class TrailAutoDownload @Inject constructor(
    @ApplicationContext private val context: Context,
    private val files: TrailFiles,
    private val dao: TrailRegionDao,
    private val scheduler: TrailRegionScheduler,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))

    /** Automatic trail downloads are on (the default). */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** States already started this run, so panning around doesn't queue them again. */
    private val started = mutableSetOf<String>()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    /** The user deleted [code]: leave it alone until they download it again themselves. */
    fun declined(code: String) {
        prefs.edit().putStringSet(KEY_DECLINED, declinedCodes() + code).apply()
        synchronized(started) { started.remove(code) }
    }

    /** The user downloaded [code] themselves. */
    fun accepted(code: String) {
        if (code in declinedCodes()) prefs.edit().putStringSet(KEY_DECLINED, declinedCodes() - code).apply()
    }

    private fun declinedCodes(): Set<String> = prefs.getStringSet(KEY_DECLINED, emptySet()).orEmpty().toSet()

    /**
     * The map came to rest at [center] and [zoom]: downloads the trails of the state(s) there that
     * aren't on the phone. Returns the codes started (none when off, offline or zoomed far out).
     */
    suspend fun onView(center: GeoPoint, zoom: Double): List<String> {
        if (!_enabled.value || zoom < MIN_ZOOM || !online()) return emptyList()
        val manifest = files.manifest.value ?: runCatching { files.refresh() }.getOrNull() ?: return emptyList()
        val skip = declinedCodes() + synchronized(started) { started.toSet() }
        val candidates = statesAt(manifest.regions, center).filter { it.code !in skip }
        val wanted = candidates.filter { dao.get(it.code) == null }.map { it.code }
        synchronized(started) { started += candidates.map { it.code } }
        wanted.forEach { scheduler.start(it, wifiOnly = false) }
        return wanted
    }

    private fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    companion object {
        private const val PREFS = "trail-auto-download"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DECLINED = "declined"

        /** About a county's worth of map: zoomed out further, the user is looking at the country, not a place. */
        const val MIN_ZOOM = 8.0

        /** At most this many states for one view (near a corner where several meet). */
        const val MAX_STATES = 2

        /**
         * The state files whose bounds hold [center], smallest first. Bounds are rectangles, so near a
         * border a neighbour's box can hold the point too; the smallest box is the likeliest state.
         */
        fun statesAt(regions: List<TrailRegionFile>, center: GeoPoint): List<TrailRegionFile> = regions
            .filter { !it.isLongDistance && center in it.bounds }
            .sortedBy { (it.bounds.north - it.bounds.south) * (it.bounds.east - it.bounds.west) }
            .take(MAX_STATES)
    }
}
