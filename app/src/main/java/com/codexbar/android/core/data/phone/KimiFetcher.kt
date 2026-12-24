package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlin.math.abs

class KimiFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.KIMI

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val credential = session.apiKey()
        val host = if (credential.region == Region.CHINA) "api.kimi.com" else "api.kimi.ai"
        val response = http.get(
            "https://$host/coding/v1/usages",
            mapOf("Authorization" to "Bearer ${credential.key}")
        )
        if (response.code == 403) throw UsageException(Kind.MISSING_PERMISSION, "HTTP 403")
        val body = response.requireObject()

        val ratios = body.obj("usages")
        val shortLimit = body.objects("limits").firstOrNull()
        val windows = listOfNotNull(
            merge(
                "session", "Session", UsageWindow.FIVE_HOURS,
                ratios?.obj("limit_5h"), shortLimit?.obj("detail"), shortLimit?.obj("window")?.let(::seconds)
            ),
            merge(
                "weekly", "Weekly", UsageWindow.WEEK,
                ratios?.obj("limit_7d"), body.obj("usage"), UsageWindow.WEEK
            ),
            merge("monthly", "Monthly", 30 * UsageWindow.DAY, ratios?.obj("limit_month_total"), null, null)
        )
        if (windows.isEmpty()) throw unexpected("No usage in response")
        return service.usage(clock.instant(), windows, plan = planName(body))
    }

    /**
     * The API reports the same window twice: as a ratio and as counts. The ratio is newer but can be
     * a zero placeholder, so counts win when they describe the same period and are higher.
     */
    private fun merge(
        id: String,
        label: String,
        length: Long,
        ratio: JsonObject?,
        counts: JsonObject?,
        countLength: Long?
    ): UsageWindow? {
        val ratioUsed = ratio?.number("used_ratio")?.takeIf { it >= 0 }?.coerceAtMost(1.0)
        val ratioReset = ratio?.instant("reset_time")
        val countUsed = counts?.let(::countFraction)
        val countReset = counts?.let(::resetTime)
        val useCounts = when {
            countUsed == null -> false
            ratioUsed == null -> true
            else -> countLength == length && countUsed > ratioUsed && sameMoment(ratioReset, countReset)
        }
        return when {
            useCounts -> UsageWindow(id, label, countUsed, countReset, countLength ?: length)
            ratioUsed != null -> UsageWindow(id, label, ratioUsed, ratioReset, length)
            else -> null
        }
    }

    private fun countFraction(counts: JsonObject): Double? {
        val limit = counts.number("limit")?.takeIf { it > 0 } ?: return null
        val used = counts.number("used")?.takeIf { it >= 0 }
            ?: counts.number("remaining")?.takeIf { it in 0.0..limit }?.let { limit - it }
            ?: return null
        return (used / limit).coerceIn(0.0, 1.0)
    }

    private fun resetTime(counts: JsonObject): Instant? =
        listOf("resetTime", "resetAt", "reset_time", "reset_at").firstNotNullOfOrNull { counts.instant(it) }

    private fun sameMoment(a: Instant?, b: Instant?): Boolean =
        a != null && b != null && abs(Duration.between(a, b).seconds) <= 2

    private fun seconds(window: JsonObject): Long? {
        val count = window.number("duration")?.toLong()?.takeIf { it > 0 } ?: return null
        return when (window.string("timeUnit")) {
            "TIME_UNIT_MINUTE" -> count * 60
            "TIME_UNIT_HOUR" -> count * 3600
            "TIME_UNIT_DAY" -> count * UsageWindow.DAY
            else -> null
        }
    }

    private fun planName(body: JsonObject): String? {
        val level = body.obj("user")?.obj("membership")?.string("level") ?: return null
        return when (level) {
            "LEVEL_UNSPECIFIED" -> null
            "LEVEL_FREE" -> "Adagio"
            "LEVEL_TRIAL" -> "Andante"
            "LEVEL_BASIC" -> "Moderato"
            "LEVEL_INTERMEDIATE" -> "Allegretto"
            "LEVEL_ADVANCED" -> "Allegro"
            else -> level
        }
    }
}
