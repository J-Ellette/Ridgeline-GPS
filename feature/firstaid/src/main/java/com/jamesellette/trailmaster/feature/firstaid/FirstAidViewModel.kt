/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.jamesellette.trailmaster.feature.firstaid

import android.content.Context
import android.telephony.TelephonyManager
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.EmergencyNumbers
import com.jamesellette.trailmaster.core.model.FirstAidHelp
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HelpKind
import com.jamesellette.trailmaster.core.model.NearbyHelp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.cos
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One first aid guide: its title and summary, and arrays of "call for help if", steps and "don't". */
data class Guide(
    val id: String,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @ArrayRes val call: Int,
    @ArrayRes val steps: Int,
    @ArrayRes val dont: Int,
)

/** The guides, in the order the screen lists them: what to do first, then the most urgent. */
val GUIDES: List<Guide> = listOf(
    Guide("check", R.string.fa_check_title, R.string.fa_check_summary, R.array.fa_check_call, R.array.fa_check_steps, R.array.fa_check_dont),
    Guide("cpr", R.string.fa_cpr_title, R.string.fa_cpr_summary, R.array.fa_cpr_call, R.array.fa_cpr_steps, R.array.fa_cpr_dont),
    Guide("bleeding", R.string.fa_bleeding_title, R.string.fa_bleeding_summary, R.array.fa_bleeding_call, R.array.fa_bleeding_steps, R.array.fa_bleeding_dont),
    Guide("choking", R.string.fa_choking_title, R.string.fa_choking_summary, R.array.fa_choking_call, R.array.fa_choking_steps, R.array.fa_choking_dont),
    Guide("allergy", R.string.fa_allergy_title, R.string.fa_allergy_summary, R.array.fa_allergy_call, R.array.fa_allergy_steps, R.array.fa_allergy_dont),
    Guide("cold", R.string.fa_cold_title, R.string.fa_cold_summary, R.array.fa_cold_call, R.array.fa_cold_steps, R.array.fa_cold_dont),
    Guide("heat", R.string.fa_heat_title, R.string.fa_heat_summary, R.array.fa_heat_call, R.array.fa_heat_steps, R.array.fa_heat_dont),
    Guide("fracture", R.string.fa_fracture_title, R.string.fa_fracture_summary, R.array.fa_fracture_call, R.array.fa_fracture_steps, R.array.fa_fracture_dont),
    Guide("burns", R.string.fa_burns_title, R.string.fa_burns_summary, R.array.fa_burns_call, R.array.fa_burns_steps, R.array.fa_burns_dont),
    Guide("altitude", R.string.fa_altitude_title, R.string.fa_altitude_summary, R.array.fa_altitude_call, R.array.fa_altitude_steps, R.array.fa_altitude_dont),
    Guide("snake", R.string.fa_snake_title, R.string.fa_snake_summary, R.array.fa_snake_call, R.array.fa_snake_steps, R.array.fa_snake_dont),
    Guide("sugar", R.string.fa_sugar_title, R.string.fa_sugar_summary, R.array.fa_sugar_call, R.array.fa_sugar_steps, R.array.fa_sugar_dont),
    Guide("seizure", R.string.fa_seizure_title, R.string.fa_seizure_summary, R.array.fa_seizure_call, R.array.fa_seizure_steps, R.array.fa_seizure_dont),
)

/** Where the phone is: the point, how sure, and when it was fixed. */
data class Fix(val point: GeoPoint, val accuracyMeters: Float?, val atMillis: Long)

/**
 * The First aid screen (Session 23B): the emergency number for where the phone is, the position,
 * and the nearest hospitals, urgent care, ranger stations and rescue bases from
 * the trail files on the phone. All of it works without signal.
 */
@HiltViewModel
class FirstAidViewModel @Inject constructor(
    @param:ApplicationContext context: Context,
    private val pois: PoiRepository,
) : ViewModel() {
    /** The SIM's or network's country; the phone's region setting when neither is known. */
    val emergencyNumber: String = run {
        val tm = context.getSystemService(TelephonyManager::class.java)
        val iso = tm?.networkCountryIso?.takeIf { it.isNotBlank() } ?: tm?.simCountryIso?.takeIf { it.isNotBlank() } ?: Locale.getDefault().country
        EmergencyNumbers.forCountry(iso)
    }

    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix

    /**
     * The nearest help to where the phone is, re-read when it moves more than about a kilometre. Searched
     * within [SEARCH_DEGREES] of latitude (about 110 km) on each side.
     */
    val help: StateFlow<List<NearbyHelp>?> = _fix.filterNotNull()
        .map { it.point }
        .distinctUntilChanged { a, b -> abs(a.latitude - b.latitude) < 0.01 && abs(a.longitude - b.longitude) < 0.01 }
        .flatMapLatest { at ->
            val dLon = SEARCH_DEGREES / cos(Math.toRadians(at.latitude)).coerceAtLeast(0.2)
            val box = BoundingBox(at.latitude - SEARCH_DEGREES, at.longitude - dLon, at.latitude + SEARCH_DEGREES, at.longitude + dLon)
            pois.poisInArea(box, HelpKind.entries.flatMapTo(HashSet()) { it.categories }, limit = 2_000)
                .map { FirstAidHelp.nearest(at, it) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun onFix(fix: Fix) {
        _fix.value = fix
    }

    private companion object {
        const val SEARCH_DEGREES = 1.0
    }
}
