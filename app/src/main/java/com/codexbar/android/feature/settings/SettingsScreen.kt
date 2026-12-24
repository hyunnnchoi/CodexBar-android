package com.codexbar.android.feature.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codexbar.android.BuildConfig
import com.codexbar.android.R
import com.codexbar.android.core.data.AppSettings
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.util.BatteryOptimizationHelper
import com.codexbar.android.ui.format.errorText

/** What the settings screen can do. Lets previews and tests render it without a view model. */
class SettingsActions(
    val showSource: (UsageSource) -> Unit = {},
    val editDesktopAddress: (String) -> Unit = {},
    val editDesktopToken: (String) -> Unit = {},
    val connectDesktop: () -> Unit = {},
    val disconnectDesktop: () -> Unit = {},
    val editDraft: (AiService, (CredentialDraft) -> CredentialDraft) -> Unit = { _, _ -> },
    val discardDraft: (AiService) -> Unit = {},
    val saveService: (AiService) -> Unit = {},
    val removeService: (AiService) -> Unit = {},
    val update: ((AppSettings) -> AppSettings) -> Unit = {},
    val notificationsAllowed: () -> Unit = {},
    val deleteAll: () -> Unit = {},
    val back: () -> Unit = {}
)

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel, onBack) {
        SettingsActions(
            showSource = viewModel::showSource,
            editDesktopAddress = { viewModel.editDesktop(address = it) },
            editDesktopToken = { viewModel.editDesktop(token = it) },
            connectDesktop = viewModel::connectDesktop,
            disconnectDesktop = viewModel::disconnectDesktop,
            editDraft = viewModel::editDraft,
            discardDraft = viewModel::discardDraft,
            saveService = viewModel::saveService,
            removeService = viewModel::removeService,
            update = viewModel::update,
            notificationsAllowed = viewModel::onNotificationsAllowed,
            deleteAll = viewModel::deleteAllLogins,
            back = onBack
        )
    }
    if (state.holdsSecrets) HideFromRecents()
    if (state.hasNewConnection && !state.settings.askedForNotifications) AskForNotificationsOnce(state.settings, actions)
    SettingsContent(state, actions)
}

/** Keeps typed secrets out of screenshots and the list of recent apps. */
@Composable
private fun HideFromRecents() {
    val window = LocalContext.current.findActivity()?.window ?: return
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(state: SettingsUiState, actions: SettingsActions, expandedService: AiService? = null) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var openService by rememberSaveable { mutableStateOf(expandedService) }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.back) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        LazyColumn(
            // Shrinks with the keyboard, which brings the focused field into view.
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp
            ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item(key = "source") {
                Section(stringResource(R.string.section_source)) { SourceSection(state, actions) }
            }
            item(key = "services-title") {
                SectionTitle(stringResource(R.string.section_services))
                if (state.settings.source == UsageSource.DESKTOP) {
                    Text(
                        stringResource(R.string.services_unused_in_desktop_mode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.contentWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp)
                    )
                }
            }
            itemsIndexed(state.services, key = { _, item -> item.service.id }) { index, item ->
                val top = if (index == 0) 24.dp else 4.dp
                val bottom = if (index == state.services.lastIndex) 24.dp else 4.dp
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(top, top, bottom, bottom),
                    modifier = Modifier.contentWidth().padding(bottom = 2.dp)
                ) {
                    ServiceRow(
                        item = item,
                        isOpen = openService == item.service,
                        onToggle = {
                            if (openService == item.service) {
                                actions.discardDraft(item.service)
                                openService = null
                            } else {
                                openService = item.service
                            }
                        },
                        actions = actions
                    )
                }
            }
            item(key = "refresh") {
                Section(stringResource(R.string.section_refresh)) { RefreshSection(state.settings, actions) }
            }
            item(key = "notifications") {
                Section(stringResource(R.string.section_notifications)) { NotificationSection(state.settings, actions) }
            }
            item(key = "delete") {
                Section(title = null) { DeleteAllRow(state.deleteError, actions.deleteAll) }
                Text(
                    stringResource(R.string.version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.contentWidth().padding(start = 4.dp, top = 16.dp)
                )
            }
        }
    }
}

/** Long lines are hard to read on tablets. */
private fun Modifier.contentWidth(): Modifier = widthIn(max = 640.dp).fillMaxWidth()

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.contentWidth().padding(start = 4.dp, top = 24.dp, bottom = 8.dp)
    )
}

@Composable
private fun Section(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.contentWidth()) {
        if (title != null) SectionTitle(title)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth().padding(top = if (title == null) 24.dp else 0.dp),
            content = content
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RefreshSection(settings: AppSettings, actions: SettingsActions) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.refresh_interval), style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSettings.REFRESH_INTERVALS.forEach { minutes ->
                FilterChip(
                    selected = settings.refreshIntervalMinutes == minutes,
                    onClick = { actions.update { it.copy(refreshIntervalMinutes = minutes) } },
                    label = { Text(intervalText(minutes)) }
                )
            }
        }
        Text(
            stringResource(if (settings.refreshIntervalMinutes == 0) R.string.refresh_manual_note else R.string.refresh_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (settings.refreshIntervalMinutes > 0) {
        val context = LocalContext.current
        var isExempt by remember { mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)) }
        LifecycleResumeEffect(Unit) {
            isExempt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            onPauseOrDispose {}
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ActionRow(
            title = stringResource(R.string.battery_title),
            text = stringResource(if (isExempt) R.string.battery_exempt else R.string.battery_restricted),
            onClick = if (isExempt) null else {
                {
                    context.startSafely(BatteryOptimizationHelper.requestIgnoreBatteryOptimizationsIntent(context)) ||
                        context.startSafely(BatteryOptimizationHelper.openBatteryOptimizationSettingsIntent())
                }
            }
        )
    }
}

@Composable
private fun intervalText(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.refresh_manual)
    minutes < 60 -> stringResource(R.string.refresh_minutes, minutes)
    else -> stringResource(R.string.refresh_hours, minutes / 60)
}

@Composable
private fun DeleteAllRow(error: UsageError?, onDelete: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    ActionRow(
        title = stringResource(R.string.delete_all),
        text = error?.let { LocalContext.current.resources.errorText(it) },
        isProblem = true,
        onClick = { isAsking = true }
    )
    if (isAsking) {
        AlertDialog(
            onDismissRequest = { isAsking = false },
            title = { Text(stringResource(R.string.delete_all)) },
            text = { Text(stringResource(R.string.delete_all_text)) },
            confirmButton = {
                TextButton(onClick = { isAsking = false; onDelete() }) {
                    Text(stringResource(R.string.delete_all_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { isAsking = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
internal fun SwitchRow(
    title: String,
    text: String?,
    checked: Boolean,
    horizontalPadding: Dp = 20.dp,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) {
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun ActionRow(title: String, text: String?, isProblem: Boolean = false, onClick: (() -> Unit)?) {
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
        if (text != null) {
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Some manufacturers ship Android without these system screens. */
internal fun Context.startSafely(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
