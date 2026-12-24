package com.codexbar.android.feature.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.codexbar.android.R
import com.codexbar.android.core.data.AppSettings

@Composable
internal fun NotificationSection(settings: AppSettings, actions: SettingsActions) {
    val context = LocalContext.current
    var isAllowed by remember { mutableStateOf(context.allowsNotifications()) }
    // Also notices what was changed in Android's own settings meanwhile.
    LifecycleResumeEffect(Unit) {
        val wasAllowed = isAllowed
        isAllowed = context.allowsNotifications()
        if (isAllowed && !wasAllowed) actions.notificationsAllowed()
        onPauseOrDispose {}
    }
    var couldExplain by rememberSaveable { mutableStateOf(false) }
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (!isAllowed) actions.notificationsAllowed()
            isAllowed = true
        } else if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !couldExplain && !context.canExplainPermission() &&
            SystemClock.elapsedRealtime() - askedAt < UNSHOWN_QUESTION_MILLIS
        ) {
            // After two refusals Android answers by itself, so nothing has appeared so far. The time tells
            // that from a question the user has just closed without an answer.
            context.openNotificationSettings()
        }
    }
    val ask = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            couldExplain = context.canExplainPermission()
            askedAt = SystemClock.elapsedRealtime()
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.openNotificationSettings()
        }
    }
    if (!isAllowed && settings.wantsNotifications) {
        ActionRow(title = stringResource(R.string.notify_permission), text = null, isProblem = true, onClick = { ask() })
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    SwitchRow(stringResource(R.string.notify_status), null, settings.statusNotification) { on ->
        actions.update { it.copy(statusNotification = on) }
        if (on && !isAllowed) ask()
    }
    SwitchRow(stringResource(R.string.notify_low), stringResource(R.string.notify_low_text), settings.lowQuotaAlerts) { on ->
        actions.update { it.copy(lowQuotaAlerts = on) }
        if (on && !isAllowed) ask()
    }
    SwitchRow(stringResource(R.string.notify_reset), stringResource(R.string.notify_reset_text), settings.resetAlerts) { on ->
        actions.update { it.copy(resetAlerts = on) }
        if (on && !isAllowed) ask()
    }
}

/** Notifications are on by default, but from Android 13 on they need a permission nobody would look for. */
@Composable
internal fun AskForNotificationsOnce(settings: AppSettings, actions: SettingsActions) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        actions.update { it.copy(askedForNotifications = true) }
        if (granted) actions.notificationsAllowed()
    }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            settings.wantsNotifications && !context.allowsNotifications()
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

private const val UNSHOWN_QUESTION_MILLIS = 700

private val AppSettings.wantsNotifications get() = statusNotification || lowQuotaAlerts || resetAlerts

private fun Context.allowsNotifications(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Context.canExplainPermission(): Boolean =
    findActivity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.POST_NOTIFICATIONS) } == true

private fun Context.openNotificationSettings() {
    startSafely(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )
}
