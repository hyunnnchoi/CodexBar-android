@file:UseSerializers(InstantSerializer::class)

package com.codexbar.android.core.domain.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

/** Where readings come from. */
@Serializable
enum class UsageSource {
    /** The phone calls each service itself with credentials stored on the phone. */
    PHONE,

    /** The phone reads the snapshot CodexBar serves on a computer, over Tailscale. */
    DESKTOP
}

/** Everything the dashboard, widget, tile and notifications show. Persisted as one document. */
@Serializable
data class UsageSnapshot(
    val source: UsageSource = UsageSource.PHONE,
    val providers: List<ProviderUsage> = emptyList(),
    /** Last time a refresh ran, whether or not it worked. */
    val attemptedAt: Instant? = null,
    /** Set when the source as a whole failed, e.g. the computer could not be reached. */
    val sourceError: UsageError? = null,
    /** Highest alert level already notified per window, see QuotaAlerts. */
    val alerted: Map<String, Int> = emptyMap()
) {
    /** When the most recent reading of any service was taken. */
    val measuredAt: Instant? get() = providers.mapNotNull { it.fetchedAt }.maxOrNull()

    fun provider(id: String): ProviderUsage? = providers.firstOrNull { it.id == id }

    /** Forgets what was read with a login that is gone. The next reading is a starting point again. */
    fun without(providerId: String): UsageSnapshot = copy(
        providers = providers.filter { it.id != providerId },
        alerted = alerted.filterKeys { it.substringBefore('/') != providerId }
    )

    /** The reading of [provider] is clearly older than others, so it needs a time of its own. */
    fun isBehind(provider: ProviderUsage): Boolean {
        val own = provider.fetchedAt ?: return false
        return provider.hasReading && measuredAt!!.isAfter(own.plusSeconds(BEHIND_SECONDS))
    }

    /** The service and window closest to a limit. */
    fun tightest(now: Instant): Pair<ProviderUsage, UsageWindow>? = providers
        .mapNotNull { provider -> provider.tightestWindow(now)?.let { provider to it } }
        .maxByOrNull { (_, window) -> window.usedFraction!! }
}

private const val BEHIND_SECONDS = 600L

@Serializable
data class ProviderUsage(
    val id: String,
    val name: String,
    /** ARGB, or null when the source sent none. */
    val accentColor: Long? = null,
    val plan: String? = null,
    val windows: List<UsageWindow> = emptyList(),
    val amounts: List<UsageAmount> = emptyList(),
    /** Other logins of the same service. Only the desktop source reports them. */
    val accounts: List<AccountUsage> = emptyList(),
    /** When [windows] and [amounts] were measured. Unchanged by a failed refresh. */
    val fetchedAt: Instant? = null,
    /** Why the latest refresh failed. Readings may still be present from an earlier one. */
    val error: UsageError? = null
) {
    val hasReading: Boolean get() = windows.isNotEmpty() || amounts.isNotEmpty() || accounts.isNotEmpty()

    /** The window closest to its limit, ignoring ones that have reset since they were measured. */
    fun tightestWindow(now: Instant): UsageWindow? = windows
        .filter { it.usedFraction != null && !it.hasRolledOver(now) }
        .maxByOrNull { it.usedFraction!! }
}

@Serializable
data class AccountUsage(
    val id: String,
    val label: String,
    val active: Boolean = false,
    val plan: String? = null,
    val windows: List<UsageWindow> = emptyList(),
    val error: String? = null
)

@Serializable
data class UsageWindow(
    /** Stable key within its provider. */
    val id: String,
    val label: String,
    /** 0.0–1.0, or null when the service did not report a value. Unknown is not zero. */
    val usedFraction: Double?,
    val resetsAt: Instant? = null,
    /** Length of the window, when known. Lets the UI compare usage with elapsed time. */
    val windowSeconds: Long? = null
) {
    /** The window ended after it was measured, so [usedFraction] describes the previous period. */
    fun hasRolledOver(now: Instant): Boolean = resetsAt != null && !resetsAt.isAfter(now)

    /** Share of the window that has passed, 0.0–1.0. */
    fun elapsedFraction(now: Instant): Double? {
        val length = windowSeconds?.takeIf { it > 0 } ?: return null
        val end = resetsAt?.takeIf { it.isAfter(now) } ?: return null
        val left = (end.toEpochMilli() - now.toEpochMilli()) / 1000.0
        return if (left > length) null else 1.0 - left / length
    }

    companion object {
        const val FIVE_HOURS = 5 * 3600L
        const val DAY = 24 * 3600L
        const val WEEK = 7 * DAY
    }
}

/** A quantity that is not a percentage window: a balance, or money spent. */
@Serializable
data class UsageAmount(
    val kind: AmountKind,
    val value: Double,
    /** Spending cap, when there is one. */
    val limit: Double? = null,
    /** ISO 4217 code, or a plain unit such as "credits" or "points". */
    val unit: String
)

@Serializable
enum class AmountKind {
    BALANCE,

    /** Paid on top of a subscription. */
    EXTRA_USAGE,

    /** Used in this calendar month by the account. */
    SPEND_MONTH,

    /** Spent with this one key, not by the whole account. */
    KEY_TODAY, KEY_MONTH,

    /** What the tokens would cost at API prices. CodexBar estimates it from local logs; nobody is charged. */
    ESTIMATE_TODAY, ESTIMATE_30_DAYS
}

object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("InstantMillis", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeLong(value.toEpochMilli())
    override fun deserialize(decoder: Decoder): Instant = Instant.ofEpochMilli(decoder.decodeLong())
}
