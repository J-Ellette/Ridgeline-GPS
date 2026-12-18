package com.jamesellette.trailmaster.core.guardian

import android.content.Context

internal object PushTransport {
    const val available = false
    fun reconcile(context: Context, zones: Set<String>) = Unit
}
