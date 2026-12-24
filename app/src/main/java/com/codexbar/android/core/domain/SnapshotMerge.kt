package com.codexbar.android.core.domain

import com.codexbar.android.core.data.Reading
import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageError
import com.codexbar.android.core.domain.model.UsageSnapshot
import com.codexbar.android.core.domain.model.UsageSource
import java.time.Instant

/*
 * How a refresh changes the stored snapshot. A failed refresh never erases a reading: it stays with
 * its original time and the error is shown next to it.
 */

/** Adds one answer. Services no longer in [configured] disappear, and the rest stay as they are. */
fun UsageSnapshot.withPhoneReading(reading: Reading, configured: Set<AiService>, now: Instant): UsageSnapshot {
    val base = forSource(UsageSource.PHONE)
    val service = reading.service
    val known = base.provider(service.id)
    val updated = when (reading) {
        is Reading.Fresh -> reading.usage.takeUnless { known.isNewerThan(it.fetchedAt, now) }
        is Reading.Failed ->
            (known ?: ProviderUsage(service.id, service.displayName, service.accentColor))
                .copy(error = reading.error)
                .takeUnless { known.isNewerThan(reading.at, now) }
    } ?: known
    return base.copy(
        providers = AiService.entries.filter { it in configured }
            .mapNotNull { if (it == service) updated else base.provider(it.id) }
    )
}

/**
 * True when a check in the settings overtook a refresh that was started before it. A time in the
 * future only shows that the phone's clock was wrong back then.
 */
private fun ProviderUsage?.isNewerThan(time: Instant?, now: Instant): Boolean =
    this?.fetchedAt != null && time != null && fetchedAt.isAfter(time) && !fetchedAt.isAfter(now)

/** Ends a refresh of the phone's own services. */
fun UsageSnapshot.finishedOnPhone(configured: Set<AiService>, now: Instant): UsageSnapshot =
    forSource(UsageSource.PHONE).let { base ->
        base.copy(
            providers = base.providers.filter { provider -> configured.any { it.id == provider.id } },
            attemptedAt = now,
            sourceError = null
        )
    }

fun UsageSnapshot.withDesktopReadings(providers: List<ProviderUsage>, now: Instant): UsageSnapshot {
    val base = forSource(UsageSource.DESKTOP)
    return base.copy(
        providers = providers.map { it.completedFrom(base.provider(it.id)) },
        attemptedAt = now,
        sourceError = null
    )
}

/**
 * CodexBar reads limits and estimates costs separately, so a row with an error may still bring one of the
 * two. The missing part is kept from the last reading.
 */
private fun ProviderUsage.completedFrom(previous: ProviderUsage?): ProviderUsage {
    if (error == null || previous == null) return this
    val lacksLimits = !hasReading || windows.isEmpty() && previous.windows.isNotEmpty()
    return copy(
        plan = plan ?: previous.plan,
        windows = if (lacksLimits) previous.windows else windows,
        amounts = amounts + previous.amounts.filter { old ->
            // Next to new limits, which set the time shown, the costs of "today" could be yesterday's.
            amounts.none { it.kind == old.kind } && (lacksLimits || old.kind != AmountKind.ESTIMATE_TODAY)
        },
        accounts = accounts.ifEmpty { previous.accounts },
        fetchedAt = if (lacksLimits) previous.fetchedAt else fetchedAt
    )
}

fun UsageSnapshot.withSourceError(source: UsageSource, error: UsageError, now: Instant): UsageSnapshot =
    forSource(source).copy(attemptedAt = now, sourceError = error)

/** Readings of the phone and of the computer can belong to different accounts, so they are never mixed. */
private fun UsageSnapshot.forSource(source: UsageSource): UsageSnapshot =
    if (this.source == source) this else UsageSnapshot(source = source)
