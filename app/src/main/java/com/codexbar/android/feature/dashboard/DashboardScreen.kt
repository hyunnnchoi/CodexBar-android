package com.codexbar.android.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.refresh.RefreshTrigger
import com.codexbar.android.ui.format.ageText
import com.codexbar.android.ui.format.errorText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun DashboardScreen(
    onOpenSettings: () -> Unit,
    viewModel: DashboardViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableStateOf(viewModel.now()) }
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.refreshWhileVisible() }
    }
    // Countdowns and ages move on without new data.
    LaunchedEffect(lifecycle, state) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = viewModel.now()
                delay(20_000)
            }
        }
    }
    DashboardContent(state, now, onRefresh = viewModel::refresh, onOpenSettings = onOpenSettings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    now: Instant,
    onRefresh: suspend () -> Unit,
    onOpenSettings: () -> Unit
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val scope = rememberCoroutineScope()
    var isPulling by remember { mutableStateOf(false) }
    val fontScale = LocalDensity.current.fontScale
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Title(state, now) },
                actions = {
                    if (state.content is DashboardUiState.Content.Usage) RefreshButton(state.activity) { scope.launch { onRefresh() } }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, stringResource(R.string.action_settings))
                    }
                },
                // The second line needs room with large fonts.
                expandedHeight = TopAppBarDefaults.TopAppBarExpandedHeight * fontScale.coerceAtLeast(1f),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        when (val content = state.content) {
            DashboardUiState.Content.Loading -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }
            DashboardUiState.Content.NotSetUp -> Welcome(onOpenSettings, Modifier.padding(padding))
            is DashboardUiState.Content.Usage -> PullToRefreshBox(
                isRefreshing = isPulling,
                onRefresh = {
                    scope.launch {
                        isPulling = true
                        // A refresh that was not needed ends at once, and the indicator, which would then
                        // never see it as started, would stay.
                        launch { onRefresh() }
                        delay(MIN_INDICATOR_MILLIS)
                    }.invokeOnCompletion { isPulling = false }
                },
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
            ) {
                UsageGrid(content.snapshot, now, padding, onOpenSettings)
            }
        }
    }
}

private const val MIN_INDICATOR_MILLIS = 500L

@Composable
private fun Title(state: DashboardUiState, now: Instant) {
    val resources = LocalContext.current.resources
    Column {
        Text(stringResource(R.string.dashboard_title), fontWeight = FontWeight.SemiBold)
        val measuredAt = (state.content as? DashboardUiState.Content.Usage)?.snapshot?.measuredAt
        if (measuredAt != null) {
            val source = if (state.source == UsageSource.DESKTOP) R.string.source_desktop else R.string.source_phone
            Text(
                "${stringResource(source)} · ${resources.ageText(measuredAt, now)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RefreshButton(activity: RefreshTrigger?, onRefresh: () -> Unit) {
    IconButton(onClick = onRefresh, enabled = activity == null) {
        if (activity != null) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Outlined.Refresh, stringResource(R.string.action_refresh))
        }
    }
}

@Composable
private fun UsageGrid(
    snapshot: UsageSnapshot,
    now: Instant,
    insets: PaddingValues,
    onOpenSettings: () -> Unit
) {
    val direction = LocalLayoutDirection.current
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(320.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp + insets.calculateStartPadding(direction),
            end = 16.dp + insets.calculateEndPadding(direction),
            top = 8.dp,
            bottom = 24.dp + insets.calculateBottomPadding()
        ),
        verticalItemSpacing = 12.dp,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        snapshot.sourceError?.let { error ->
            item(key = "error", span = StaggeredGridItemSpan.FullLine) {
                SourceProblem(error, hasReadings = snapshot.providers.isNotEmpty(), onOpenSettings)
            }
        }
        if (snapshot.providers.isEmpty()) {
            if (snapshot.sourceError == null) {
                item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                    Message(stringResource(R.string.empty_desktop_title), stringResource(R.string.empty_desktop_text))
                }
            }
            return@LazyVerticalStaggeredGrid
        }
        if (snapshot.providers.sumOf { it.windows.size } > 1) {
            item(key = "summary", span = StaggeredGridItemSpan.FullLine) { SummaryCard(snapshot, now) }
        }
        items(snapshot.providers, key = { "provider-${it.id}" }) { provider ->
            ProviderCard(provider, now, showsAge = snapshot.isBehind(provider))
        }
        if (snapshot.providers.any { provider -> provider.windows.any { it.elapsedFraction(now) != null } }) {
            item(key = "legend", span = StaggeredGridItemSpan.FullLine) {
                Text(
                    stringResource(R.string.pace_legend),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SourceProblem(error: UsageError, hasReadings: Boolean, onOpenSettings: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                Text(LocalContext.current.resources.errorText(error), style = MaterialTheme.typography.bodyMedium)
                if (hasReadings) Text(stringResource(R.string.stale_since), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.action_settings), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun Welcome(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 420.dp).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                Icons.Outlined.Computer, contentDescription = null,
                modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary
            )
            Text(stringResource(R.string.empty_phone_title), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.empty_phone_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(onClick = onOpenSettings, Modifier.padding(top = 8.dp)) {
                Text(stringResource(R.string.empty_phone_action))
            }
        }
    }
}

@Composable
private fun Message(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}
