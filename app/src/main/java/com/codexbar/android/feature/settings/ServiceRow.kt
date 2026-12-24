package com.codexbar.android.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.LoginKind
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.ui.ProviderBadge
import com.codexbar.android.ui.expandable
import com.codexbar.android.ui.format.errorText
import com.codexbar.android.ui.theme.UsageLevel
import com.codexbar.android.ui.theme.color

@Composable
internal fun ServiceRow(item: ServiceItem, isOpen: Boolean, onToggle: () -> Unit, actions: SettingsActions) {
    val service = item.service
    Column {
        Row(
            Modifier.fillMaxWidth().expandable(isOpen, onToggle)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderBadge(service.id, service.accentColor, size = 36.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(service.displayName, style = MaterialTheme.typography.bodyLarge)
                val error = item.error.takeIf { item.isConnected }
                Text(
                    when {
                        error != null -> LocalContext.current.resources.errorText(error, service.id)
                        item.isConnected -> stringResource(R.string.service_connected)
                        else -> stringResource(R.string.service_not_connected)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (isOpen) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    color = when {
                        error != null -> MaterialTheme.colorScheme.error
                        item.isConnected -> UsageLevel.PLENTY.color()
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Icon(
                if (isOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AnimatedVisibility(isOpen) { ServiceForm(item, actions) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceForm(item: ServiceItem, actions: SettingsActions) {
    val service = item.service
    val isRunning = item.check == ServiceCheck.Running
    Column(
        Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        helpText(service)?.let {
            SelectionContainer {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (service.regions.isNotEmpty()) {
            RegionPicker(service.regions, item.region ?: service.regions.first(), enabled = !isRunning) { region ->
                actions.editDraft(service) { it.copy(region = region) }
            }
        }
        fields(item).forEach { (field, label, isOptional) ->
            SecretField(
                value = item.draft.fields[field].orEmpty(),
                onValueChange = { text -> actions.editDraft(service) { it.copy(fields = it.fields + (field to text)) } },
                label = stringResource(label),
                placeholder = service.keyHint.takeIf { field == InputField.SECRET },
                supportingText = if (isOptional) stringResource(R.string.field_optional) else null,
                enabled = !isRunning
            )
        }
        if (service.login == LoginKind.CLAUDE_OAUTH || service.login == LoginKind.CODEX_OAUTH) {
            SwitchRow(
                title = stringResource(R.string.phone_only),
                text = stringResource(R.string.phone_only_text),
                checked = item.ownedByPhone,
                horizontalPadding = 0.dp,
                onChange = { on -> actions.editDraft(service) { it.copy(ownedByPhone = on) } }
            )
        }
        CheckResult(item.check, service)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { actions.saveService(service) }, enabled = !isRunning && item.canSave) {
                if (isRunning) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                } else {
                    Text(stringResource(R.string.service_save))
                }
            }
            service.keyPageUrl(item.region)?.let { url ->
                val context = LocalContext.current
                TextButton(onClick = { context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
                    Text(stringResource(R.string.service_open_key_page))
                }
            }
            if (item.isConnected) {
                TextButton(onClick = { actions.removeService(service) }, enabled = !isRunning) {
                    Text(stringResource(R.string.service_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private data class FieldSpec(val field: InputField, val label: Int, val isOptional: Boolean = false)

private fun fields(item: ServiceItem): List<FieldSpec> = when (item.service.login) {
    LoginKind.API_KEY -> listOf(
        FieldSpec(InputField.SECRET, if (item.service == AiService.COPILOT) R.string.field_token else R.string.field_api_key)
    )
    LoginKind.CLAUDE_OAUTH -> listOfNotNull(FieldSpec(InputField.SECRET, R.string.claude_json_field), refreshToken(item))
    LoginKind.CODEX_OAUTH -> listOfNotNull(FieldSpec(InputField.SECRET, R.string.codex_json_field), refreshToken(item))
    LoginKind.GEMINI_OAUTH -> listOf(
        FieldSpec(InputField.SECRET, R.string.gemini_json_field),
        FieldSpec(InputField.CLIENT_ID, R.string.field_client_id),
        FieldSpec(InputField.CLIENT_SECRET, R.string.field_client_secret)
    )
}

private fun refreshToken(item: ServiceItem): FieldSpec? =
    FieldSpec(InputField.REFRESH_TOKEN, R.string.field_refresh_token).takeIf { item.needsRefreshToken }

private fun helpText(service: AiService): Int? = when (service) {
    AiService.CLAUDE -> R.string.claude_help
    AiService.CODEX -> R.string.codex_help
    AiService.GEMINI -> R.string.gemini_help
    AiService.COPILOT -> R.string.copilot_help
    AiService.OLLAMA -> R.string.ollama_help
    AiService.KIMI -> R.string.kimi_help
    AiService.MOONSHOT -> R.string.moonshot_help
    AiService.ELEVENLABS -> R.string.elevenlabs_help
    AiService.MINIMAX -> R.string.minimax_help
    AiService.VENICE -> R.string.venice_help
    else -> null
}

@Composable
private fun RegionPicker(regions: List<Region>, selected: Region, enabled: Boolean, onSelect: (Region) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.field_region), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            regions.forEachIndexed { index, region ->
                SegmentedButton(
                    selected = region == selected,
                    onClick = { onSelect(region) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index, regions.size)
                ) {
                    Text(stringResource(if (region == Region.CHINA) R.string.region_china else R.string.region_global))
                }
            }
        }
    }
}

@Composable
private fun CheckResult(check: ServiceCheck, service: AiService) {
    val resources = LocalContext.current.resources
    val text = when (check) {
        ServiceCheck.Idle, ServiceCheck.Running -> return
        ServiceCheck.Works -> stringResource(R.string.service_saved)
        is ServiceCheck.Unchecked -> stringResource(R.string.service_saved_unchecked, resources.errorText(check.error, service.id))
        is ServiceCheck.Refused -> resources.errorText(check.error, service.id)
        ServiceCheck.InputMissing -> stringResource(R.string.input_missing)
        ServiceCheck.JsonUnusable -> stringResource(R.string.input_json_unusable)
    }
    ResultText(text, isGood = check == ServiceCheck.Works || check is ServiceCheck.Unchecked)
}

/** Hidden unless asked for, and kept out of keyboard suggestions. */
@Composable
internal fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    enabled: Boolean = true
) {
    var isVisible by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { isVisible = false } }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = supportingText?.let { { Text(it) } },
        visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { isVisible = !isVisible }) {
                Icon(
                    if (isVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    stringResource(if (isVisible) R.string.field_hide else R.string.field_show)
                )
            }
        },
        singleLine = true,
        enabled = enabled,
        modifier = modifier.fillMaxWidth()
    )
}
