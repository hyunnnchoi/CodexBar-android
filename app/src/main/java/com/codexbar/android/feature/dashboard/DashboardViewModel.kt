package com.codexbar.android.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.refresh.QuotaRefresher
import com.codexbar.android.core.refresh.RefreshTrigger
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.core.security.CredentialStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.Instant
import javax.inject.Inject

data class DashboardUiState(
    val source: UsageSource = UsageSource.PHONE,
    val content: Content = Content.Loading,
    /** The refresh in progress, if any. */
    val activity: RefreshTrigger? = null
) {
    sealed interface Content {
        data object Loading : Content

        /** Nothing is set up for the chosen source. */
        data object NotSetUp : Content
        data class Usage(val snapshot: UsageSnapshot) : Content
    }
}

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val refresher: QuotaRefresher,
    private val clock: Clock,
    settings: SettingsStore,
    credentials: CredentialStore,
    snapshots: SnapshotStore
) : ViewModel() {

    val uiState: StateFlow<DashboardUiState> = combine(
        settings.data, credentials.logins, credentials.desktopUrl, snapshots.data, refresher.activity
    ) { current, logins, desktopUrl, snapshot, activity ->
        DashboardUiState(current.source, contentOf(current.source, logins?.keys, desktopUrl, snapshot), activity)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    fun now(): Instant = clock.instant()

    /** Returns when the refresh is done. It goes on even if the caller does not wait for it. */
    suspend fun refresh() {
        refresher.refresh(RefreshTrigger.MANUAL)
    }

    /** Keeps usage current for as long as the caller, a visible screen, does not cancel it. */
    suspend fun refreshWhileVisible() {
        while (true) {
            refresher.refresh(RefreshTrigger.FOREGROUND)
            delay(CHECK_EVERY_MILLIS)
        }
    }

    internal companion object {
        // Shortly over a minute, the age at which the refresher considers a reading old.
        const val CHECK_EVERY_MILLIS = 61_000L

        fun contentOf(
            source: UsageSource,
            /** Null while the logins cannot be read. */
            services: Set<AiService>?,
            desktopUrl: String?,
            snapshot: UsageSnapshot
        ): DashboardUiState.Content {
            val isSetUp = if (source == UsageSource.DESKTOP) desktopUrl != null else !services.isNullOrEmpty()
            val isAnswered = snapshot.source == source && (snapshot.attemptedAt != null || snapshot.providers.isNotEmpty())
            return when {
                !isSetUp && services != null -> DashboardUiState.Content.NotSetUp
                !isAnswered -> DashboardUiState.Content.Loading
                else -> DashboardUiState.Content.Usage(snapshot)
            }
        }
    }
}
