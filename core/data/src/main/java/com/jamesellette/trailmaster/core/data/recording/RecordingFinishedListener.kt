/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.recording

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

/**
 * Told when a recording is stopped (Session 19A), so others can act on it, e.g. Health Connect,
 * without the recorder knowing about them. Called on the recorder's coroutine: hand long work to
 * WorkManager.
 */
fun interface RecordingFinishedListener {
    fun onRecordingFinished(recordingId: Long)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RecordingListenersModule {
    @Multibinds
    abstract fun listeners(): Set<RecordingFinishedListener>
}
