/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.watch

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.jamesellette.trailmaster.core.integration.R
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Hike started", for a moment, over the lock screen (Session 24). Start on the watch opens this on the
 * phone, because Android gives GPS only to a recording begun with one of the app's screens on show. It
 * shows nothing of the hiker's, and starts a recording only with the token the watch was just given.
 */
class WatchStartActivity : Activity() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Links {
        fun watchLink(): WatchLink
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + Job())
    private lateinit var text: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        text = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 22f
            setTextColor(Color.WHITE)
            setBackgroundColor(BACKGROUND)
            setText(R.string.watch_starting)
        }
        setContentView(text)
    }

    private var tried = false

    override fun onResume() {
        super.onResume()
        if (tried) return
        tried = true
        val link = EntryPointAccessors.fromApplication(applicationContext, Links::class.java).watchLink()
        scope.launch {
            val started = link.startFromScreen(intent.data?.getQueryParameter(WatchLink.TOKEN))
            text.setText(if (started) R.string.watch_started else R.string.watch_start_failed)
            delay(SHOWN_MILLIS)
            finish()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val SHOWN_MILLIS = 2_000L

        /** The app's dark green. */
        const val BACKGROUND = 0xFF13522A.toInt()
    }
}
