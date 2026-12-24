package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.percentToFraction
import java.time.Clock
import javax.inject.Inject

class OpenCodeGoFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.OPENCODE_GO

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val usage = http.get(
            "https://opencode.ai/zen/go/v1/usage",
            mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        ).requireObject().obj("usage") ?: throw unexpected("No usage in response")
        val windows = listOf(
            Triple("rolling", "session" to "Session", UsageWindow.FIVE_HOURS),
            Triple("weekly", "weekly" to "Weekly", UsageWindow.WEEK),
            Triple("monthly", "monthly" to "Monthly", null)
        ).mapNotNull { (key, name, seconds) ->
            val source = usage.obj(key) ?: return@mapNotNull null
            val used = percentToFraction(source.number("percent")) ?: return@mapNotNull null
            UsageWindow(name.first, name.second, used, source.instant("resetsAt"), seconds)
        }
        if (windows.isEmpty()) throw unexpected("No usage in response")
        return service.usage(clock.instant(), windows)
    }
}
