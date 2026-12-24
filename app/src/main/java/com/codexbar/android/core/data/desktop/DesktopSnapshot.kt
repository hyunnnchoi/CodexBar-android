package com.codexbar.android.core.data.desktop

import com.codexbar.android.core.domain.model.AccountUsage
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.percentToFraction
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Instant

/** The part of CodexBar's `dashboard-v1` document the app uses. */
class DesktopSnapshot(
    val codexBarVersion: String?,
    val generatedAt: Instant?,
    val providers: List<ProviderUsage>
)

/**
 * Reads the document leniently: CodexBar adds fields and services between releases, and one entry the
 * app does not understand must not hide the others.
 */
internal fun parseSnapshot(root: JsonObject): DesktopSnapshot {
    val generatedAt = root.instant("generatedAt")
    val providers = root.objects("providers")
        .filter { it.boolean("enabled") != false }
        .sortedBy { it.obj("display")?.number("sortKey") ?: Double.MAX_VALUE }
        .mapNotNull { provider(it, generatedAt) }
        .distinctBy { it.id }
    return DesktopSnapshot(root.obj("host")?.string("codexBarVersion"), generatedAt, providers)
}

private fun provider(source: JsonObject, generatedAt: Instant?): ProviderUsage? {
    val id = source.string("id") ?: return null
    val windows = windows(source, id)
    val credits = source.obj("credits")?.let { credits ->
        credits.number("remaining")?.let {
            UsageAmount(AmountKind.BALANCE, it, unit = currencyOrUnit(credits.string("unit")))
        }
    }
    val cost = source.obj("cost")
    val amounts = listOfNotNull(
        credits,
        cost?.number("todayUSD")?.let { UsageAmount(AmountKind.ESTIMATE_TODAY, it, unit = "USD") },
        cost?.number("last30DaysUSD")?.let { UsageAmount(AmountKind.ESTIMATE_30_DAYS, it, unit = "USD") }
    )
    val accounts = source.objects("accounts").mapNotNull { account(it, id) }
    val error = source.obj("error")?.let { UsageError(UsageError.Kind.REPORTED, it.string("message")) }
    return ProviderUsage(
        id = id,
        name = source.string("name") ?: id,
        accentColor = source.obj("display")?.string("accentColor")?.let(::color),
        plan = source.obj("identity")?.string("plan"),
        windows = windows,
        amounts = amounts,
        // One account repeats what the service itself already shows.
        accounts = if (accounts.size > 1) accounts else emptyList(),
        fetchedAt = source.instant("updatedAt") ?: generatedAt,
        error = error
    )
}

private fun account(source: JsonObject, provider: String): AccountUsage? {
    val id = source.string("id") ?: return null
    return AccountUsage(
        id = id,
        label = source.string("label") ?: id,
        active = source.boolean("active") == true,
        plan = source.obj("identity")?.string("plan"),
        windows = windows(source, provider),
        error = source.string("error")
    )
}

private fun windows(source: JsonObject, provider: String): List<UsageWindow> = source.objects("windows")
    // "idle" marks a window that has not started: there is nothing to show yet.
    .filter { it.boolean("idle") != true }
    .mapNotNull { window ->
        val kind = window.string("kind") ?: return@mapNotNull null
        val label = window.string("label") ?: kind
        UsageWindow(
            id = kind,
            label = label,
            usedFraction = percentToFraction(window.number("usedPercent")),
            // Synthetic gives a little back every few hours or minutes; that is no reset.
            resetsAt = window.instant("resetAt").takeUnless { provider == "synthetic" && kind in setOf("session", "weekly") },
            windowSeconds = windowLength(provider, kind, label)
        )
    }
    .distinctBy { it.id }

/**
 * The document carries no lengths, and [kind] is only a slot: Gemini's "session" is its Pro quota.
 * So a length is assumed only where label and service leave no doubt.
 */
private fun windowLength(provider: String, kind: String, label: String): Long? = when {
    label == "Weekly" || kind.startsWith("claude-weekly-scoped-") -> UsageWindow.WEEK
    label == "Session" && (provider == "claude" || provider == "codex") -> UsageWindow.FIVE_HOURS
    else -> null
}

private fun currencyOrUnit(unit: String?): String = when {
    unit == null -> "credits"
    unit.equals("usd", ignoreCase = true) || unit == "$" -> "USD"
    else -> unit
}

private fun color(hex: String): Long? = hex.removePrefix("#").takeIf { it.length == 6 }
    ?.toLongOrNull(16)?.or(0xFF000000)
