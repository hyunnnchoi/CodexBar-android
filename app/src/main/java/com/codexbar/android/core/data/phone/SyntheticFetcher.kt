package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.ratio
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import javax.inject.Inject

class SyntheticFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.SYNTHETIC

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val root = http.get(
            "https://api.synthetic.new/v2/quotas",
            mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        ).requireObject()
        val body = root.obj("data") ?: root

        // These limits grow back a few percent at a time. The time they report is that of the next such
        // step, not of a reset, so it is left out.
        val planWeekly = body.obj("planWeeklyLimit")?.number("percentRemaining")
            ?.let { UsageWindow("weekly", "Weekly", used(it)) }
        val current = planWeekly?.let(::listOf) ?: listOfNotNull(
            body.obj("rollingFiveHourLimit")?.let(::olderLimit)?.let { UsageWindow("session", "Session", it) },
            body.obj("weeklyTokenLimit")?.let(::olderLimit)?.let { UsageWindow("weekly", "Weekly", it) }
        )
        val search = body.obj("search")?.obj("hourly")?.let { limit ->
            ratio(limit.number("requests"), limit.number("limit"))?.let {
                UsageWindow("search-hourly", "Search hourly", it, limit.instant("renewsAt"), 3600)
            }
        }
        val subscription = body.obj("subscription")?.takeIf { current.isEmpty() }?.let { limit ->
            ratio(limit.number("requests"), limit.number("limit"))?.let {
                UsageWindow("subscription", "Requests", it, limit.instant("renewsAt"))
            }
        }
        val windows = listOfNotNull(subscription) + current + listOfNotNull(search)
        if (windows.isEmpty()) throw unexpected("No quota in response")
        val plan = listOf("plan", "planName", "tier").firstNotNullOfOrNull { body.string(it) }
        return service.usage(clock.instant(), windows, plan = plan)
    }

    private fun used(percentRemaining: Double) = ((100 - percentRemaining) / 100).coerceIn(0.0, 1.0)

    /** The older limits send a fraction, percentage points or plain counts, depending on the version. */
    private fun olderLimit(limit: JsonObject): Double? {
        limit.number("percentRemaining")?.let { return used(if (it <= 1) it * 100 else it) }
        val max = limit.number("max") ?: limit.number("limit") ?: return null
        val used = limit.number("remaining")?.let { max - it } ?: limit.number("used")
        return ratio(used, max)
    }
}
