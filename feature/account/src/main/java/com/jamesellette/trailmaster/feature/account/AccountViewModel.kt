/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.feature.account

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamesellette.trailmaster.core.data.repository.UserPreferencesRepository
import com.jamesellette.trailmaster.core.integration.locator.Account
import com.jamesellette.trailmaster.core.integration.locator.AccountActions
import com.jamesellette.trailmaster.core.integration.locator.AccountRepository
import com.jamesellette.trailmaster.core.integration.locator.LocatorException
import com.jamesellette.trailmaster.core.integration.locator.Profile
import com.jamesellette.trailmaster.core.integration.locator.ProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AccountUiState(
    val available: Boolean,
    val account: Account? = null,
    val profile: Profile? = null,
    val bodyStatsSync: Boolean = false,
    val busy: Boolean = false,
    val error: LocatorException.Reason? = null,
    /** The picked photo couldn't be read. */
    val pictureFailed: Boolean = false,
    /** Name and bio saved since the last edit. */
    val saved: Boolean = false,
)

/** The account and profile (Session 22B): the Profile tab's header, the Account screen and first launch. */
@HiltViewModel
class AccountViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    accounts: AccountRepository,
    private val profiles: ProfileRepository,
    private val actions: AccountActions,
    preferences: UserPreferencesRepository,
) : ViewModel() {
    private data class Transient(
        val busy: Boolean = false,
        val error: LocatorException.Reason? = null,
        val pictureFailed: Boolean = false,
        val saved: Boolean = false,
    )

    private val transient = MutableStateFlow(Transient())

    val state: StateFlow<AccountUiState> = combine(accounts.account, profiles.profile, preferences.preferences, transient) { a, p, prefs, t ->
        AccountUiState(accounts.available, a, p, prefs.bodyStatsSync, t.busy, t.error, t.pictureFailed, t.saved)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountUiState(accounts.available, accounts.account.value, profiles.profile.value))

    /** Re-reads the profile when a screen opens; quiet, as the copy on the phone is shown meanwhile. */
    fun refresh() = run(quiet = true) { if (state.value.account != null) profiles.refresh() }

    fun save(name: String, bio: String) = run {
        profiles.save(name, bio)
        transient.update { it.copy(saved = true) }
    }

    fun edited() = transient.update { it.copy(saved = false) }

    fun setPicture(uri: Uri) = run {
        val jpeg = PictureMaker.fromUri(context, uri)
        if (jpeg == null) transient.update { it.copy(pictureFailed = true) } else profiles.setPicture(jpeg)
    }

    fun removePicture() = run { profiles.removePicture() }

    fun setBodyStatsSync(on: Boolean) = run { profiles.setBodyStatsSync(on) }

    fun signOut() = run { actions.signOut() }

    fun deleteAccount() = run { actions.deleteAccount() }

    fun dismissError() = transient.update { it.copy(error = null, pictureFailed = false) }

    private fun run(quiet: Boolean = false, block: suspend () -> Unit) {
        viewModelScope.launch {
            transient.update { it.copy(busy = !quiet, error = null, pictureFailed = false) }
            try {
                block()
            } catch (e: LocatorException) {
                if (!quiet) transient.update { it.copy(error = e.reason) }
            } finally {
                transient.update { it.copy(busy = false) }
            }
        }
    }
}
