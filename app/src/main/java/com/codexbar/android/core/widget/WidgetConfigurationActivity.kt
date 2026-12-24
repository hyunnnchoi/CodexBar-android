package com.codexbar.android.core.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.ui.ProviderBadge
import com.codexbar.android.ui.theme.CodexBarTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Shown when a widget is placed and when its settings are opened later. */
@AndroidEntryPoint
class WidgetConfigurationActivity : ComponentActivity() {

    @Inject
    lateinit var snapshots: SnapshotStore

    @Inject
    lateinit var selection: WidgetSelection

    private val appWidgetId: Int by lazy {
        intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Leaving without confirming means the widget is not added.
        setResult(RESULT_CANCELED, resultIntent())
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setContent {
            CodexBarTheme {
                val snapshot by snapshots.data.collectAsStateWithLifecycle(UsageSnapshot())
                WidgetConfiguration(snapshot.providers, selection.get(appWidgetId), ::confirm)
            }
        }
    }

    private fun confirm(providerIds: Set<String>?) {
        selection.set(appWidgetId, providerIds)
        lifecycleScope.launch {
            val id = GlanceAppWidgetManager(this@WidgetConfigurationActivity).getGlanceIdBy(appWidgetId)
            QuotaGlanceWidget().update(this@WidgetConfigurationActivity, id)
            setResult(RESULT_OK, resultIntent())
            finish()
        }
    }

    private fun resultIntent() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetConfiguration(
    providers: List<ProviderUsage>,
    initial: Set<String>?,
    onConfirm: (Set<String>?) -> Unit
) {
    var showsAll by rememberSaveable { mutableStateOf(initial == null) }
    var chosen by rememberSaveable { mutableStateOf(initial.orEmpty().toList()) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.widget_config_title)) }) },
        bottomBar = {
            Button(
                onClick = { onConfirm(if (showsAll) null else chosen.toSet()) },
                enabled = showsAll || chosen.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)
            ) { Text(stringResource(R.string.widget_config_confirm)) }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                ChoiceRow(showsAll, onChange = { showsAll = it }) {
                    Column {
                        Text(stringResource(R.string.widget_config_all), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.widget_config_all_text),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                HorizontalDivider()
            }
            items(providers, key = { it.id }) { provider ->
                ChoiceRow(
                    isChecked = showsAll || provider.id in chosen,
                    onChange = { on ->
                        // Taking one out of "all" keeps the others.
                        val current = if (showsAll) providers.map { it.id } else chosen
                        chosen = if (on) current + provider.id else current - provider.id
                        showsAll = false
                    }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProviderBadge(provider.id, provider.accentColor, size = 32.dp)
                        Text(
                            provider.name,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceRow(isChecked: Boolean, onChange: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isChecked, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null, modifier = Modifier.padding(end = 16.dp))
        content()
    }
}
