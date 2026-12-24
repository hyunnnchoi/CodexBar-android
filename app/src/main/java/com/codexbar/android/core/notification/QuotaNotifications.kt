package com.codexbar.android.core.notification

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.codexbar.android.MainActivity
import com.codexbar.android.R
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.domain.QuotaAlert
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.ui.format.headline
import com.codexbar.android.ui.format.percentLeftText
import com.codexbar.android.ui.format.resetAtText
import com.codexbar.android.ui.format.updatedAtText
import com.codexbar.android.ui.format.windowLabel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QuotaNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock
) {
    private val manager = NotificationManagerCompat.from(context)

    /** Shows or updates the overview, or removes it when it is turned off or has nothing to say. */
    @SuppressLint("MissingPermission") // areNotificationsEnabled covers the permission.
    fun updateStatus(snapshot: UsageSnapshot, settings: AppSettings) {
        val now = clock.instant()
        val lines = snapshot.providers.mapNotNull { statusLine(it, snapshot.isBehind(it), now) }
        if (!settings.statusNotification || lines.isEmpty() || !manager.areNotificationsEnabled()) {
            manager.cancel(STATUS_ID)
            return
        }
        createChannels()
        val style = NotificationCompat.InboxStyle()
        lines.take(MAX_LINES).forEach(style::addLine)
        if (lines.size > MAX_LINES) style.setSummaryText("+${lines.size - MAX_LINES}")
        val notification = NotificationCompat.Builder(context, STATUS_CHANNEL)
            .setSmallIcon(R.drawable.ic_quota)
            .setContentTitle(lines.first())
            .setContentText(lines.drop(1).joinToString("  ·  ").ifEmpty { null })
            .setStyle(style)
            .setContentIntent(openApp())
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .apply { snapshot.measuredAt?.let { setWhen(it.toEpochMilli()).setShowWhen(true) } }
            .addAction(R.drawable.ic_refresh, context.getString(R.string.action_refresh), refresh())
            .build()
        manager.notify(STATUS_ID, notification)
    }

    @SuppressLint("MissingPermission")
    fun showAlerts(alerts: List<QuotaAlert>, settings: AppSettings) {
        if (!manager.areNotificationsEnabled()) return
        val now = clock.instant()
        for (alert in alerts) {
            val wanted = if (alert.type == QuotaAlert.Type.AVAILABLE_AGAIN) settings.resetAlerts else settings.lowQuotaAlerts
            if (!wanted) continue
            createChannels()
            val notification = NotificationCompat.Builder(context, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_quota)
                .setContentTitle(title(alert, now))
                .setContentText(text(alert, now))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build()
            manager.notify(alert.key, ALERT_ID, notification)
        }
    }

    private fun statusLine(provider: ProviderUsage, isOld: Boolean, now: Instant): String? {
        val resources = context.resources
        val value = resources.headline(provider, now) ?: return null
        val age = provider.fetchedAt.takeIf { isOld }?.let { " · ${resources.updatedAtText(it, now)}" }
        return "${provider.name}  $value${age.orEmpty()}"
    }

    private fun title(alert: QuotaAlert, now: Instant): String = when (alert.type) {
        QuotaAlert.Type.LOW ->
            context.getString(R.string.alert_low_title, alert.provider.name, context.resources.percentLeftText(alert.window, now))
        QuotaAlert.Type.USED_UP -> context.getString(R.string.alert_used_up_title, alert.provider.name)
        QuotaAlert.Type.AVAILABLE_AGAIN -> context.getString(R.string.alert_available_title, alert.provider.name)
    }

    private fun text(alert: QuotaAlert, now: Instant): String {
        val resources = context.resources
        val window = resources.windowLabel(alert.window.label)
        return when (alert.type) {
            QuotaAlert.Type.LOW -> listOfNotNull(
                context.getString(R.string.alert_low_text, window),
                resources.resetAtText(alert.window, now)
            ).joinToString(" · ")
            QuotaAlert.Type.USED_UP -> listOfNotNull(window, resources.resetAtText(alert.window, now)).joinToString(" · ")
            QuotaAlert.Type.AVAILABLE_AGAIN ->
                context.getString(R.string.alert_available_text, window, resources.percentLeftText(alert.window, now))
        }
    }

    private fun createChannels() {
        val status = NotificationChannel(
            STATUS_CHANNEL, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.channel_status_description)
            setShowBadge(false)
        }
        val alerts = NotificationChannel(
            ALERT_CHANNEL, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = context.getString(R.string.channel_alerts_description) }
        manager.createNotificationChannels(listOf(status, alerts))
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, MainActivity.intent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun refresh(): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, RefreshReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    companion object {
        // Channel ids of earlier releases: what the user set for them in the system settings stays.
        private const val STATUS_CHANNEL = "quota_monitor"
        private const val ALERT_CHANNEL = "quota_reset_alert"
        const val STATUS_ID = 1001
        const val ALERT_ID = 2000
        private const val MAX_LINES = 6
    }
}
