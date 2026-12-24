package com.codexbar.android.core.surface

import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.notification.QuotaNotifications
import com.codexbar.android.core.refresh.RefreshScheduler
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Keeps the background job and the overview notification in line with the settings. */
class AppStartup @Inject constructor(
    private val settings: SettingsStore,
    private val snapshots: SnapshotStore,
    private val scheduler: RefreshScheduler,
    private val notifications: QuotaNotifications,
    @ApplicationScope private val scope: CoroutineScope
) {
    fun run() {
        scope.launch {
            settings.data.map { it.refreshIntervalMinutes }.distinctUntilChanged().collect(scheduler::setInterval)
        }
        scope.launch {
            settings.data.distinctUntilChangedBy { it.statusNotification }.collect {
                notifications.updateStatus(snapshots.data.first(), it)
            }
        }
    }
}
