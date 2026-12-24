package com.codexbar.android.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.ui.format.errorText
import com.codexbar.android.ui.theme.UsageLevel
import com.codexbar.android.ui.theme.color

@Composable
internal fun SourceSection(state: SettingsUiState, actions: SettingsActions) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val options = listOf(UsageSource.DESKTOP to R.string.source_desktop, UsageSource.PHONE to R.string.source_phone)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (source, label) ->
                SegmentedButton(
                    selected = state.shownSource == source,
                    onClick = { actions.showSource(source) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size)
                ) { Text(stringResource(label)) }
            }
        }
        val isDesktop = state.shownSource == UsageSource.DESKTOP
        Text(
            stringResource(if (isDesktop) R.string.source_desktop_text else R.string.source_phone_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // On the phone's side only a failed switch has something to report.
        if (isDesktop) DesktopConnectionForm(state, actions) else DesktopCheckResult(state.desktop)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopConnectionForm(state: SettingsUiState, actions: SettingsActions) {
    val form = state.desktop
    val isRunning = form.check == DesktopCheck.Running

    Text(
        form.connectedUrl?.let { stringResource(R.string.desktop_connected_to, it) }
            ?: stringResource(R.string.desktop_not_connected),
        style = MaterialTheme.typography.labelLarge
    )
    OutlinedTextField(
        value = form.address,
        onValueChange = { actions.editDesktopAddress(it) },
        label = { Text(stringResource(R.string.desktop_address)) },
        placeholder = { Text(stringResource(R.string.desktop_address_hint)) },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        singleLine = true,
        enabled = !isRunning,
        isError = form.check is DesktopCheck.BadAddress,
        modifier = Modifier.fillMaxWidth()
    )
    SecretField(
        value = form.token,
        onValueChange = { actions.editDesktopToken(it) },
        label = stringResource(R.string.desktop_token),
        supportingText = if (form.keepsToken) stringResource(R.string.desktop_token_saved) else null,
        enabled = !isRunning
    )
    DesktopCheckResult(form)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = actions.connectDesktop, enabled = !isRunning && form.address.isNotBlank()) {
            if (isRunning) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            } else {
                Text(stringResource(R.string.desktop_connect))
            }
        }
        if (form.connectedUrl != null) {
            TextButton(onClick = actions.disconnectDesktop, enabled = !isRunning) {
                Text(stringResource(R.string.desktop_disconnect))
            }
        }
    }

    var isHelpOpen by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isHelpOpen = !isHelpOpen }) { Text(stringResource(R.string.desktop_help_title)) }
    AnimatedVisibility(isHelpOpen) {
        SelectionContainer {
            Text(stringResource(R.string.desktop_help_steps), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DesktopCheckResult(form: DesktopForm) {
    val check = form.check
    val text = when (check) {
        DesktopCheck.Idle, DesktopCheck.Running -> return
        is DesktopCheck.Connected -> pluralStringResource(
            R.plurals.desktop_ok, check.serviceCount, check.version ?: "?", check.serviceCount
        )
        is DesktopCheck.Failed -> LocalContext.current.resources.errorText(check.error)
        DesktopCheck.BadAddress.MALFORMED -> stringResource(R.string.address_malformed)
        DesktopCheck.BadAddress.POINTS_TO_PHONE -> stringResource(R.string.address_points_to_phone)
        DesktopCheck.BadAddress.NOT_ENCRYPTED -> stringResource(R.string.address_not_encrypted)
        DesktopCheck.TokenMissing ->
            stringResource(if (form.connectedUrl == null) R.string.input_missing else R.string.desktop_token_needed)
    }
    ResultText(text, isGood = check is DesktopCheck.Connected)
}

@Composable
internal fun ResultText(text: String, isGood: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isGood) UsageLevel.PLENTY.color() else MaterialTheme.colorScheme.error
    )
}
