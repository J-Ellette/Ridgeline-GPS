/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import com.jamesellette.trailmaster.core.data.BuildConfig as DataConfig
import com.jamesellette.trailmaster.core.interop.Track
import com.jamesellette.trailmaster.core.interop.TrackPoint
import com.jamesellette.trailmaster.core.model.GeoPoint
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import javax.inject.Inject
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A pretend service for trying the framework in debug builds (never in a release build). Connecting
 * needs nothing; each sync reaches our map host (so it fails with no signal, like a real service) and
 * returns today's sample hike: a 2 km loop above Boulder.
 */
class TestServiceProvider @Inject constructor(private val clock: Clock) : IntegrationProvider {
    override val id = ID
    override val name = R.string.integration_test_name
    override val description = R.string.integration_test_description
    override val consentText = R.string.integration_test_consent
    override val consentVersion = 1
    override val capabilities = setOf(Capability.IMPORT_ACTIVITIES)
    override val termsCheck: TermsCheck? = null
    override val debugOnly = true

    private val http by lazy { OkHttpClient() }

    override suspend fun connect() = Credentials(mapOf("token" to UUID.randomUUID().toString()))

    override suspend fun disconnect(credentials: Credentials) = Unit

    override suspend fun sync(credentials: Credentials, since: Instant?): SyncResult = withContext(Dispatchers.IO) {
        val base = DataConfig.MAP_BASE_URL.ifBlank { throw IOException("No map host") }
        http.newCall(Request.Builder().url("$base/trails/manifest.json").head().build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        }
        val day = LocalDate.now(clock)
        SyncResult(listOf(ExternalActivity("hike-$day", "Test hike $day", sampleLoop(day.atTime(8, 0).toInstant(ZoneOffset.UTC)))))
    }

    private fun sampleLoop(start: Instant): Track {
        val centre = GeoPoint(40.0177, -105.2930)
        val points = (0..60).map { i ->
            val a = 2 * Math.PI * i / 60
            TrackPoint(
                GeoPoint(centre.latitude + 0.0029 * sin(a), centre.longitude + 0.0038 * cos(a), 1750.0 + 60 * sin(a)),
                time = start.plusSeconds(i * 40L),
            )
        }
        return Track("Test hike", listOf(points))
    }

    companion object {
        const val ID = "test-service"
    }
}
