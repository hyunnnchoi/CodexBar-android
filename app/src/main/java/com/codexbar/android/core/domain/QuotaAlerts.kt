package com.codexbar.android.core.domain

import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageWindow
import java.time.Instant

data class QuotaAlert(val type: Type, val provider: ProviderUsage, val window: UsageWindow) {
    enum class Type { LOW, USED_UP, AVAILABLE_AGAIN }

    /** Alerts about the same window replace each other. */
    val key: String get() = "${provider.id}/${window.id}"
}

/** The alerts a new snapshot calls for, and the levels to remember so that none repeats. */
data class AlertResult(val alerts: List<QuotaAlert>, val alerted: Map<String, Int>)

/**
 * Compares a new snapshot with what was already notified. A level is announced once per window. It is
 * announced again only after usage fell clearly below it, so a value moving around 80 % stays quiet.
 */
fun evaluateAlerts(previous: UsageSnapshot, current: UsageSnapshot, now: Instant): AlertResult {
    // The first reading after setup or a change of source is a starting point, not news.
    val before = if (previous.source == current.source) previous else UsageSnapshot(current.source)
    val levels = current.alerted
    val alerts = mutableListOf<QuotaAlert>()
    val alerted = mutableMapOf<String, Int>()

    for (provider in current.providers) {
        val known = before.provider(provider.id)
        for (window in provider.windows) {
            val key = "${provider.id}/${window.id}"
            val previousWindow = known?.windows?.firstOrNull { it.id == window.id }
            val used = window.usedFraction
            // Usage of a period nobody has been told about yet, although the last one ended high too.
            val isHighAgain = used != null && used >= REARM_BELOW && !window.hasRolledOver(now) &&
                previousWindow?.hasRolledOver(now) == true && startedAgain(previousWindow, window)
            val lastLevel = if (isHighAgain) 0 else levels[key] ?: 0
            if (used == null || window.hasRolledOver(now)) {
                if (lastLevel > 0) alerted[key] = lastLevel
                continue
            }
            val level = levelOf(used)
            // The first reading of a service is a starting point as well.
            if (known?.hasReading != true && lastLevel == 0) {
                if (level > 0) alerted[key] = level
                continue
            }
            when {
                level > lastLevel -> {
                    alerted[key] = level
                    val type = if (level == USED_UP) QuotaAlert.Type.USED_UP else QuotaAlert.Type.LOW
                    alerts += QuotaAlert(type, provider, window)
                }
                lastLevel > 0 && used < REARM_BELOW -> {
                    if (startedAgain(previousWindow, window)) {
                        alerts += QuotaAlert(QuotaAlert.Type.AVAILABLE_AGAIN, provider, window)
                    }
                }
                lastLevel > 0 -> alerted[key] = lastLevel
            }
        }
        for ((key, level) in levels) {
            if (key.substringBefore('/') != provider.id || provider.windows.any { "${provider.id}/${it.id}" == key }) continue
            // Some services stop reporting a window once it has reset and until it is used again.
            val ended = known?.windows?.firstOrNull { "${provider.id}/${it.id}" == key }
                ?.takeIf { provider.error == null && it.hasRolledOver(now) }
            if (ended == null) {
                alerted[key] = level
            } else {
                val fresh = ended.copy(usedFraction = 0.0, resetsAt = null)
                alerts += QuotaAlert(QuotaAlert.Type.AVAILABLE_AGAIN, provider, fresh)
            }
        }
    }
    // A service missing from one refresh keeps its levels, or its return would repeat every alert.
    levels.filterKeys { key -> current.provider(key.substringBefore('/')) == null }
        .let(alerted::putAll)
    return AlertResult(alerts, alerted)
}

/** Usage also falls when a rolling window slides on. Only a later reset time means a new window. */
private fun startedAgain(before: UsageWindow?, after: UsageWindow): Boolean {
    val oldReset = before?.resetsAt ?: return false
    val newReset = after.resetsAt ?: return true
    return newReset.isAfter(oldReset)
}

private const val LOW = 1
private const val USED_UP = 2
private const val REARM_BELOW = 0.75

private fun levelOf(used: Double): Int = when {
    used >= 0.995 -> USED_UP
    used >= 0.80 -> LOW
    else -> 0
}
