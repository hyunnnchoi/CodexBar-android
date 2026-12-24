package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import java.time.Duration
import javax.inject.Inject

/** Ollama's cloud plan, not a local Ollama server. */
class OllamaFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.OLLAMA

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val body = http.get(
            "https://ollama.com/api/balance",
            mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        ).requireObject()
        val included = body.obj("included")
        val windows = listOfNotNull(
            included?.obj("session")?.let { percentLeft(it, "session", "Session", UsageWindow.FIVE_HOURS) },
            included?.obj("weekly")?.let { percentLeft(it, "weekly", "Weekly", UsageWindow.WEEK) }
        ).ifEmpty { listOfNotNull(included?.let(::monthly)) }
        val purchased = body.obj("purchased")?.number("balance_usd")
            ?.let { UsageAmount(AmountKind.BALANCE, it, unit = "USD") }
        if (windows.isEmpty() && purchased == null) throw unexpected("No balance in response")
        return service.usage(clock.instant(), windows, listOfNotNull(purchased))
    }

    private fun percentLeft(source: JsonObject, id: String, label: String, seconds: Long): UsageWindow? {
        val left = source.number("remaining_percent") ?: return null
        return UsageWindow(id, label, ((100 - left) / 100).coerceIn(0.0, 1.0), source.instant("resets_at"), seconds)
    }

    private fun monthly(included: JsonObject): UsageWindow? {
        val allowance = included.number("allowance_usd")?.takeIf { it > 0 } ?: return null
        val left = included.number("balance_usd") ?: return null
        val from = included.obj("period")?.instant("from")
        val until = included.obj("period")?.instant("until")
        val seconds = if (from != null && until != null) Duration.between(from, until).seconds else null
        return UsageWindow(
            "monthly", "Monthly", ((allowance - left) / allowance).coerceIn(0.0, 1.0), until, seconds?.takeIf { it > 0 }
        )
    }
}
