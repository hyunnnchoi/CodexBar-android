package com.codexbar.android.feature.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codexbar.android.R
import com.codexbar.android.core.domain.model.AccountUsage
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.ui.ProviderBadge
import com.codexbar.android.ui.UsageGauge
import com.codexbar.android.ui.expandable
import com.codexbar.android.ui.accentOnSurface
import com.codexbar.android.ui.format.ageText
import com.codexbar.android.ui.format.amountLabel
import com.codexbar.android.ui.format.amountText
import com.codexbar.android.ui.format.errorText
import com.codexbar.android.ui.format.percentLeft
import com.codexbar.android.ui.format.percentLeftText
import com.codexbar.android.ui.format.resetText
import com.codexbar.android.ui.format.windowLabel
import com.codexbar.android.ui.theme.UsageLevel
import com.codexbar.android.ui.theme.color
import com.codexbar.android.ui.theme.usageLevel
import java.time.Instant

/** The one limit to watch, in large type. */
@Composable
fun SummaryCard(snapshot: UsageSnapshot, now: Instant) {
    val (provider, window) = snapshot.tightest(now) ?: return
    val resources = LocalContext.current.resources
    val level = usageLevel(window.usedFraction)
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.summary_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Text(
                    "${provider.name} · ${resources.windowLabel(window.label)}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(top = 2.dp)
                )
                val age = provider.fetchedAt.takeIf { snapshot.isBehind(provider) }?.let { resources.ageText(it, now) }
                val details = listOfNotNull(resources.resetText(window, now), age)
                if (details.isNotEmpty()) {
                    Text(
                        details.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Text(
                resources.getString(R.string.percent_left, percentLeft(window.usedFraction!!)),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (level == UsageLevel.PLENTY) MaterialTheme.colorScheme.onSecondaryContainer else level.color()
            )
        }
    }
}

/** @param showsAge for a reading that is older than the time at the top of the screen. */
@Composable
fun ProviderCard(provider: ProviderUsage, now: Instant, showsAge: Boolean) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Header(provider, now, showsAge)
            val accent = accentOnSurface(provider.accentColor)
            provider.windows.forEach { WindowRow(it, accent, now) }
            if (provider.amounts.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { provider.amounts.forEach { AmountRow(it) } }
            }
            provider.error?.let { error ->
                Text(
                    LocalContext.current.resources.errorText(error, provider.id),
                    style = MaterialTheme.typography.bodySmall,
                    // With readings on screen the problem is a side note, not the main message.
                    color = if (provider.hasReading) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }
            if (!provider.hasReading && provider.error == null) {
                Text(
                    stringResource(if (provider.fetchedAt == null) R.string.no_reading_yet else R.string.no_limit_reported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (provider.accounts.isNotEmpty()) Accounts(provider, accent, now)
        }
    }
}

@Composable
private fun Header(provider: ProviderUsage, now: Instant, showsAge: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProviderBadge(provider.id, provider.accentColor)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                provider.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val measuredAt = provider.fetchedAt.takeIf { showsAge }
            if (measuredAt != null) {
                Text(
                    LocalContext.current.resources.ageText(measuredAt, now),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        provider.plan?.let { Tag(it) }
    }
}

@Composable
private fun Tag(text: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(8.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun WindowRow(window: UsageWindow, accent: Color, now: Instant) {
    val resources = LocalContext.current.resources
    val used = window.usedFraction?.takeUnless { window.hasRolledOver(now) }
    val level = usageLevel(used)
    val left = resources.percentLeftText(window, now)
    val label = resources.windowLabel(window.label)
    val reset = resources.resetText(window, now)
    val description = listOfNotNull(label, left, reset).joinToString(", ")
    Column(Modifier.clearAndSetSemantics { contentDescription = description }) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(
                left,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = when (level) {
                    UsageLevel.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                    UsageLevel.PLENTY -> MaterialTheme.colorScheme.onSurface
                    else -> level.color()
                }
            )
        }
        UsageGauge(
            left = used?.let { (1 - it).toFloat() },
            color = if (level == UsageLevel.PLENTY) accent else level.color(),
            timeLeft = window.elapsedFraction(now)?.let { (1 - it).toFloat() },
            modifier = Modifier.padding(top = 6.dp)
        )
        if (reset != null) {
            Text(
                reset,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun AmountRow(amount: UsageAmount) {
    val resources = LocalContext.current.resources
    Row(Modifier.semantics(mergeDescendants = true) {}) {
        Text(
            resources.amountLabel(amount.kind),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(resources.amountText(amount), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Accounts(provider: ProviderUsage, accent: Color, now: Instant) {
    var isOpen by rememberSaveable(provider.id) { mutableStateOf(false) }
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).expandable(isOpen) { isOpen = !isOpen },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${stringResource(R.string.accounts_more)} ${provider.accounts.size}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            Icon(if (isOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(isOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                provider.accounts.forEach { AccountSection(it, accent, now) }
            }
        }
    }
}

@Composable
private fun AccountSection(account: AccountUsage, accent: Color, now: Instant) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                account.label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (account.active) Tag(stringResource(R.string.account_active))
            account.plan?.let { Tag(it) }
        }
        account.windows.forEach { WindowRow(it, accent, now) }
        account.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
