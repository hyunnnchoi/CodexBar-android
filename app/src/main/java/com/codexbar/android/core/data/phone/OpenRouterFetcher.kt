package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.ratio
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

class OpenRouterFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.OPENROUTER

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val auth = mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        val key = http.get("$BASE/key", auth).requireObject().obj("data") ?: throw unexpected("No key data")
        val limit = keyLimit(key)
        // A management key cannot be spent with, so its own usage is always zero.
        val isSpendable = key.boolean("is_management_key") != true
        val credits = try {
            http.get("$BASE/credits", auth).requireObject().obj("data")
        } catch (e: IOException) {
            // Keys of an organization may not read the balance; their own limit and usage are still useful.
            if (limit == null && !isSpendable) throw e
            null
        }
        val balance = credits?.let {
            val total = it.number("total_credits") ?: return@let null
            val used = it.number("total_usage") ?: return@let null
            UsageAmount(AmountKind.BALANCE, (total - used).coerceAtLeast(0.0), unit = "USD")
        }
        val amounts = listOfNotNull(
            balance,
            key.number("usage_daily")?.takeIf { isSpendable }?.let { UsageAmount(AmountKind.KEY_TODAY, it, unit = "USD") },
            key.number("usage_monthly")?.takeIf { isSpendable }?.let { UsageAmount(AmountKind.KEY_MONTH, it, unit = "USD") }
        )
        return service.usage(clock.instant(), listOfNotNull(limit), amounts)
    }

    /** The spending cap of this key, if it has one. It is not the account balance. */
    private fun keyLimit(key: JsonObject): UsageWindow? {
        val limit = key.number("limit")?.takeIf { it > 0 } ?: return null
        val period = key.string("limit_reset")?.lowercase()
        val used = key.number("limit_remaining")?.let { limit - it.coerceIn(0.0, limit) }
            ?: period?.let { key.number("usage_$it") }
            ?: key.number("usage")
        return UsageWindow(
            id = "key-limit",
            label = "Key limit",
            usedFraction = ratio(used, limit),
            resetsAt = nextReset(period),
            windowSeconds = when (period) {
                "daily" -> UsageWindow.DAY
                "weekly" -> UsageWindow.WEEK
                else -> null
            }
        )
    }

    /** Documented: midnight UTC, on Mondays for weekly limits and on the 1st for monthly ones. */
    private fun nextReset(period: String?): Instant? {
        val today = clock.instant().atZone(ZoneOffset.UTC).toLocalDate()
        val date = when (period) {
            "daily" -> today.plusDays(1)
            "weekly" -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            "monthly" -> today.with(TemporalAdjusters.firstDayOfNextMonth())
            else -> return null
        }
        return date.atStartOfDay(ZoneOffset.UTC).toInstant()
    }

    private companion object {
        const val BASE = "https://openrouter.ai/api/v1"
    }
}
