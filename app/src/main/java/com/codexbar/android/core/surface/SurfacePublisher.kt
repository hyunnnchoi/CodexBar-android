package com.codexbar.android.core.surface

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import android.util.Log
import androidx.glance.appwidget.updateAll
import com.codexbar.android.core.data.SettingsStore
import com.codexbar.android.core.domain.QuotaAlert
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.notification.QuotaNotifications
import com.codexbar.android.core.refresh.RefreshScheduler
import com.codexbar.android.core.refresh.SnapshotPublisher
import com.codexbar.android.core.tile.QuotaTileService
import com.codexbar.android.core.widget.QuotaGlanceWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SurfacePublisher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsStore,
    private val notifications: QuotaNotifications,
    private val scheduler: RefreshScheduler
) : SnapshotPublisher {

    override suspend fun publish(snapshot: UsageSnapshot, alerts: List<QuotaAlert>) {
        val current = settings.data.first()
        isolated("widget") { QuotaGlanceWidget().updateAll(context) }
        isolated("tile") {
            TileService.requestListeningState(context, ComponentName(context, QuotaTileService::class.java))
        }
        isolated("notification") {
            notifications.updateStatus(snapshot, current)
            notifications.showAlerts(alerts, current)
        }
        isolated("reset refresh") {
            if (current.refreshIntervalMinutes > 0) scheduler.scheduleNextReset(snapshot)
        }
    }

    /** A launcher or system service that misbehaves must not keep the others from being updated. */
    private suspend fun isolated(name: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SurfacePublisher", "Could not update the $name", e)
        }
    }
}
