/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster

import android.app.Application
import io.sentry.android.core.SentryAndroid

/**
 * Sentry crash reporting. Off when the build has no DSN (SENTRY_DSN), e.g. contributor builds.
 *
 * Privacy: this is a location app, so nothing that could show where someone hikes is sent.
 * No screenshots, view hierarchies or Session Replay (they would capture the map), and no
 * default PII (IP address, user info). Keep the privacy policy in docs/privacy-policy.md in sync.
 */
internal object CrashReporting {
    fun init(application: Application) {
        val dsn = BuildConfig.SENTRY_DSN
        if (dsn.isBlank()) return

        SentryAndroid.init(application) { options ->
            options.dsn = dsn
            options.environment = if (BuildConfig.DEBUG) "debug" else "production"

            // Every trace while developing; a sample in production.
            options.tracesSampleRate = if (BuildConfig.DEBUG) 1.0 else 0.1
            options.isEnableUserInteractionTracing = true

            options.logs.isEnabled = true
            // Richer context for native (MapLibre) crashes.
            options.isTombstoneEnabled = true

            options.isSendDefaultPii = false
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.sessionReplay.sessionSampleRate = 0.0
            options.sessionReplay.onErrorSampleRate = 0.0
        }
    }
}
