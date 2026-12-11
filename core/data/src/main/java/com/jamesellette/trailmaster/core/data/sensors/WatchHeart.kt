/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.sensors

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/** Heart rate from our watch app (Session 24), as it arrives. The recording takes it when no strap is sending. */
@Singleton
class WatchHeart @Inject constructor() {
    private val _readings = MutableSharedFlow<HeartRateReading>(extraBufferCapacity = 16)
    val readings: SharedFlow<HeartRateReading> = _readings.asSharedFlow()

    /** The latest, for the screen; null once it's gone quiet. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val live: Flow<Int?> = _readings.transformLatest<HeartRateReading, Int?> {
        emit(it.bpm)
        delay(QUIET_MILLIS)
        emit(null)
    }.onStart { emit(null) }

    fun offer(bpm: Int, atMillis: Long) {
        if (bpm in 25..250) _readings.tryEmit(HeartRateReading(bpm, atMillis))
    }

    private companion object {
        const val QUIET_MILLIS = 20_000L
    }
}
