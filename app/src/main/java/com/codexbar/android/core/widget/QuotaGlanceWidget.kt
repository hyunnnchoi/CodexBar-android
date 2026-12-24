package com.codexbar.android.core.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.codexbar.android.MainActivity
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.refresh.RefreshScheduler
import com.codexbar.android.core.refresh.SnapshotStore
import com.codexbar.android.ui.format.amountLabel
import com.codexbar.android.ui.format.amountText
import com.codexbar.android.ui.format.errorText
import com.codexbar.android.ui.format.headline
import com.codexbar.android.ui.format.percentLeftText
import com.codexbar.android.ui.format.providerIcon
import com.codexbar.android.ui.format.resetAtText
import com.codexbar.android.ui.format.updatedAtText
import com.codexbar.android.ui.format.windowLabel
import com.codexbar.android.ui.theme.UsageLevel
import com.codexbar.android.ui.theme.usageLevel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.time.Instant

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun snapshots(): SnapshotStore
    fun selection(): WidgetSelection
    fun scheduler(): RefreshScheduler
}

internal fun widgetEntryPoint(context: Context): WidgetEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)

class QuotaGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT, REGULAR))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = widgetEntryPoint(context)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val initial = entryPoint.snapshots().data.first()

        provideContent {
            // Glance keeps this composition alive for a while and ignores further updates meanwhile, so
            // everything that can change is observed here instead of being read once above.
            val snapshot by entryPoint.snapshots().data.collectAsState(initial)
            val revision by entryPoint.selection().revision.collectAsState()
            val selected = revision.let { entryPoint.selection().get(appWidgetId) }
            GlanceTheme {
                WidgetContent(snapshot, snapshot.providers.selected(selected), Instant.now())
            }
        }
    }

    companion object {
        /** One line per service. */
        val COMPACT = DpSize(180.dp, 48.dp)

        /** Every window with its bar and reset time. */
        val REGULAR = DpSize(250.dp, 150.dp)
    }
}

@Composable
internal fun WidgetContent(snapshot: UsageSnapshot, providers: List<ProviderUsage>, now: Instant) {
    val compact = LocalSize.current.height < QuotaGlanceWidget.REGULAR.height
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.widgetBackground)
            .clickable(actionStartActivity<MainActivity>())
            .padding(bottom = 10.dp)
    ) {
        Header(snapshot, now)
        if (providers.isEmpty()) {
            EmptyWidget(snapshot)
        } else {
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(providers, itemId = { it.id.hashCode().toLong() }) { provider ->
                    // Each list item is a view of its own; the click of the widget does not reach it.
                    Box(
                        // Padded here and not around the list, so that the scroll bar does not cover the numbers.
                        modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 14.dp)
                            .clickable(actionStartActivity<MainActivity>())
                    ) {
                        val age = provider.fetchedAt.takeIf { snapshot.isBehind(provider) }
                            ?.let { LocalContext.current.resources.updatedAtText(it, now) }
                        if (compact) CompactProvider(provider, age, now) else ProviderSection(provider, age, now)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(snapshot: UsageSnapshot, now: Instant) {
    val resources = LocalContext.current.resources
    val text = listOfNotNull(
        snapshot.measuredAt?.let { resources.updatedAtText(it, now) },
        // Without readings there is room to say it in full below.
        snapshot.sourceError?.takeIf { snapshot.providers.isNotEmpty() }?.let { resources.errorText(it) }
    ).joinToString(" · ")
    Row(modifier = GlanceModifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            maxLines = 1,
            style = TextStyle(
                color = if (snapshot.sourceError != null) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant,
                fontSize = 11.sp
            ),
            modifier = GlanceModifier.defaultWeight()
        )
        Image(
            provider = ImageProvider(R.drawable.ic_refresh),
            contentDescription = resources.getString(R.string.widget_refresh),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant),
            modifier = GlanceModifier.size(48.dp).padding(16.dp).cornerRadius(24.dp)
                .clickable(actionRunCallback<RefreshWidgetAction>())
        )
    }
}

@Composable
private fun EmptyWidget(snapshot: UsageSnapshot) {
    val resources = LocalContext.current.resources
    val error = snapshot.sourceError
    Box(modifier = GlanceModifier.fillMaxSize().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(
            text = when {
                snapshot.providers.isNotEmpty() -> resources.getString(R.string.no_reading_yet)
                error != null -> resources.errorText(error)
                snapshot.source == UsageSource.DESKTOP && snapshot.attemptedAt != null ->
                    resources.getString(R.string.empty_desktop_text)
                else -> resources.getString(R.string.widget_empty)
            },
            style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp)
        )
    }
}

@Composable
private fun ProviderTitle(provider: ProviderUsage, age: String?, modifier: GlanceModifier = GlanceModifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(providerIcon(provider.id)),
            contentDescription = null,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
            modifier = GlanceModifier.size(14.dp)
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(
            text = provider.name,
            maxLines = 1,
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        )
        if (age != null) {
            Text(
                text = "  $age",
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp)
            )
        }
    }
}

@Composable
private fun CompactProvider(provider: ProviderUsage, age: String?, now: Instant) {
    val resources = LocalContext.current.resources
    val window = provider.tightestWindow(now)
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProviderTitle(provider, age, GlanceModifier.defaultWeight())
        Text(
            text = resources.headline(provider, now) ?: resources.getString(R.string.value_unknown),
            style = TextStyle(color = levelColor(window, now), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        )
    }
}

@Composable
private fun ProviderSection(provider: ProviderUsage, age: String?, now: Instant) {
    val resources = LocalContext.current.resources
    Column(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 6.dp)) {
        ProviderTitle(provider, age)
        // Glance draws at most ten children of a column and drops the rest without a word.
        provider.windows.take(MAX_WINDOWS).forEach { WindowRow(it, now) }
        if (provider.windows.isEmpty()) {
            val amount = provider.amounts.firstOrNull()
            val error = provider.error
            Text(
                text = when {
                    amount != null -> "${resources.amountLabel(amount.kind)}  ${resources.amountText(amount)}"
                    error != null -> resources.errorText(error, provider.id)
                    else -> resources.getString(if (provider.fetchedAt == null) R.string.no_reading_yet else R.string.no_limit_reported)
                },
                maxLines = 2,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                modifier = GlanceModifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun WindowRow(window: UsageWindow, now: Instant) {
    val resources = LocalContext.current.resources
    val left = resources.percentLeftText(window, now)
    val label = resources.windowLabel(window.label)
    Column(
        modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp)
            .semantics { contentDescription = "$label, $left" }
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = listOfNotNull(label, resources.resetAtText(window, now)).joinToString(" · "),
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp),
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = left,
                style = TextStyle(color = levelColor(window, now), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            )
        }
        Spacer(GlanceModifier.height(3.dp))
        val used = window.usedFraction?.takeUnless { window.hasRolledOver(now) }
        LinearProgressIndicator(
            progress = used?.let { (1 - it).toFloat() } ?: 0f,
            color = levelColor(window, now),
            backgroundColor = GlanceTheme.colors.surfaceVariant,
            modifier = GlanceModifier.fillMaxWidth().height(5.dp)
        )
    }
}

@Composable
private fun levelColor(window: UsageWindow?, now: Instant) =
    when (val level = usageLevel(window?.usedFraction?.takeUnless { window.hasRolledOver(now) })) {
        UsageLevel.UNKNOWN -> GlanceTheme.colors.onSurfaceVariant
        else -> ColorProvider(day = Color(level.light), night = Color(level.dark))
    }

private const val MAX_WINDOWS = 8

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        widgetEntryPoint(context).scheduler().refreshNow()
}
