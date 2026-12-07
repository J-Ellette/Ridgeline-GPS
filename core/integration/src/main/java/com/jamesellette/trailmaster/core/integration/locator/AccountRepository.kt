/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration.locator

import com.jamesellette.trailmaster.core.integration.CredentialStore
import com.jamesellette.trailmaster.core.integration.Credentials
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/** Who's signed in, as the UI shows it. */
data class Account(val userId: String, val email: String?, val name: String? = null)

/**
 * The Ridgeline account (Session 22): sign-in with an emailed code or Google, kept encrypted on the phone
 * (never in backups), renewed as needed. Trip plans, the live track and the profile (Session 22B) use it.
 */
@Singleton
class AccountRepository internal constructor(
    private val client: SupabaseClient,
    private val store: CredentialStore,
    private val clock: Clock,
    val config: LocatorConfig,
) {
    @Inject constructor(store: CredentialStore, clock: Clock) :
        this(SupabaseClient(LocatorConfig(), OkHttpClient()), store, clock, LocatorConfig())

    private val lock = Mutex()
    private var session: Session? = load()
    private val _account = MutableStateFlow(session?.let { Account(it.userId, it.email, it.name) })

    /** Null when signed out. */
    val account: StateFlow<Account?> = _account.asStateFlow()

    val available: Boolean get() = config.configured

    suspend fun sendEmailCode(email: String) = client.sendEmailCode(email.trim())

    suspend fun verifyEmailCode(email: String, code: String) =
        keep(client.verifyEmailCode(email.trim(), code.filter { it.isDigit() }))

    suspend fun signInWithGoogle(idToken: String, nonce: String) = keep(client.signInWithGoogle(idToken, nonce))

    suspend fun signOut() {
        val ending = lock.withLock { session.also { forget() } }
        ending?.let { client.signOut(it.accessToken) }
    }

    /** Deletes the account and all its trip plans and positions on the server, then signs out here. */
    suspend fun deleteAccount() {
        client.deleteAccount(accessToken())
        lock.withLock { forget() }
    }

    /** A current access token, renewed first if it's about to run out. Throws SIGNED_OUT when there's none. */
    suspend fun accessToken(): String = lock.withLock {
        val current = session ?: throw LocatorException(LocatorException.Reason.SIGNED_OUT, "Not signed in")
        if (current.expiresAt.isAfter(clock.instant().plus(RENEW_BEFORE))) return@withLock current.accessToken
        val renewed = try {
            client.refresh(current.refreshToken)
        } catch (e: LocatorException) {
            if (e.reason == LocatorException.Reason.SIGNED_OUT || e.reason == LocatorException.Reason.BAD_CODE) forget()
            throw e
        }
        save(renewed)
        renewed.accessToken
    }

    /** Runs [block] with a token; if the server says the session has ended, renews once and tries again. */
    suspend fun <T> authorized(block: suspend (String) -> T): T {
        val token = accessToken()
        return try {
            block(token)
        } catch (e: LocatorException) {
            if (e.reason != LocatorException.Reason.SIGNED_OUT) throw e
            lock.withLock { session = session?.copy(expiresAt = Instant.EPOCH) }
            block(accessToken())
        }
    }

    private suspend fun keep(new: Session): Account = lock.withLock {
        save(new)
        Account(new.userId, new.email, new.name)
    }

    private fun save(new: Session) {
        session = new
        store.save(
            STORE_ID,
            Credentials(
                buildMap {
                    put("access_token", new.accessToken)
                    put("refresh_token", new.refreshToken)
                    put("expires_at", new.expiresAt.epochSecond.toString())
                    put("user_id", new.userId)
                    new.email?.let { put("email", it) }
                    new.name?.let { put("name", it) }
                },
            ),
        )
        _account.value = Account(new.userId, new.email, new.name)
    }

    private fun forget() {
        session = null
        store.delete(STORE_ID)
        _account.value = null
    }

    private fun load(): Session? {
        val v = store.load(STORE_ID)?.values ?: return null
        return runCatching {
            Session(
                accessToken = v.getValue("access_token"),
                refreshToken = v.getValue("refresh_token"),
                expiresAt = Instant.ofEpochSecond(v.getValue("expires_at").toLong()),
                userId = v.getValue("user_id"),
                email = v["email"],
                name = v["name"],
            )
        }.getOrNull()
    }

    private companion object {
        const val STORE_ID = "ridgeline-account"
        val RENEW_BEFORE: Duration = Duration.ofMinutes(2)
    }
}
