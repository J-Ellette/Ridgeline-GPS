/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout

/** A provider's sign-in page to open in the browser (or the provider's own app). */
data class SignInRequest(val url: String, val state: String)

/**
 * The provider's sign-in page in the browser (Session 19B: Strava's OAuth). A provider asks for a
 * sign-in and waits; the Connected apps screen opens the page; the provider's answer comes back
 * through [SignInRedirectActivity] (ridgelinegps://...). The state value ties the answer to the request,
 * so a link from anywhere else is ignored.
 */
@Singleton
class SignInBroker @Inject constructor() {
    private val _request = MutableStateFlow<SignInRequest?>(null)

    /** A sign-in page waiting to be opened, or open now. */
    val request: StateFlow<SignInRequest?> = _request.asStateFlow()

    private var pending: CompletableDeferred<Map<String, String>>? = null

    /** A fresh, unguessable state value. */
    fun newState(): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * Asks for [url] to be opened and waits for the answer's query parameters. Throws
     * [SignInDeclinedException] if the user backs out (see [cancel]) or doesn't finish in time.
     */
    suspend fun signIn(url: String, state: String): Map<String, String> {
        val answer = CompletableDeferred<Map<String, String>>()
        synchronized(this) {
            pending?.completeExceptionally(SignInDeclinedException("Superseded"))
            pending = answer
            _request.value = SignInRequest(url, state)
        }
        return try {
            withTimeout(TIMEOUT_MS) { answer.await() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw SignInDeclinedException("Timed out")
        } finally {
            synchronized(this) {
                if (pending === answer) {
                    pending = null
                    _request.value = null
                }
            }
        }
    }

    /** The provider's answer arrived; false (and ignored) unless it's for the sign-in in progress. */
    fun complete(params: Map<String, String>): Boolean = synchronized(this) {
        val waiting = pending ?: return false
        val state = _request.value?.state ?: return false
        if (params["state"] != state) return false
        waiting.complete(params)
    }

    /** The user came back without finishing (closed the browser). */
    fun cancel() = synchronized(this) {
        pending?.completeExceptionally(SignInDeclinedException("Cancelled"))
        Unit
    }

    /** Whether a sign-in is waiting for its answer. */
    val waiting: Boolean get() = synchronized(this) { pending?.isActive == true }

    private companion object {
        const val TIMEOUT_MS = 10 * 60_000L
    }
}

/**
 * Where a provider's sign-in comes back to the app (ridgelinegps://strava-auth?code=...&state=...): hands
 * the answer to the [SignInBroker] and brings the app back to the front, closing the browser tab on top.
 */
class SignInRedirectActivity : Activity() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BrokerEntryPoint {
        fun broker(): SignInBroker
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data != null) {
            val params = data.queryParameterNames.associateWith { data.getQueryParameter(it).orEmpty() }
            EntryPointAccessors.fromApplication(applicationContext, BrokerEntryPoint::class.java).broker().complete(params)
        }
        backToApp(this)
        finish()
    }

    companion object {
        fun backToApp(context: Context) {
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                context.startActivity(it)
            }
        }
    }
}
