package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.instant
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import javax.inject.Inject

/** Uses the endpoint GitHub's own editors use. GitHub does not document it. */
class CopilotFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.COPILOT

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val body = http.get(
            URL,
            mapOf("Authorization" to "token ${session.apiKey().key}", "X-GitHub-Api-Version" to "2025-04-01")
        ).requireObject()
        if (body.string("access_type_sku") == "subscription_ended") {
            throw UsageException(Kind.NO_PLAN, "Copilot subscription ended")
        }

        val resetsAt = body.instant("quota_reset_date")
        val snapshots = body.obj("quota_snapshots")
        val premium = snapshots?.obj("premium_interactions")
        val chat = snapshots?.obj("chat")
        var windows = listOfNotNull(
            premium?.let(::usedFraction)?.let { UsageWindow("premium", "Premium requests", it, resetsAt) },
            chat?.let(::usedFraction)?.let { UsageWindow("chat", "Chat", it, resetsAt) }
        )
        if (windows.isEmpty()) windows = freePlanWindows(body)

        val unlimited = listOfNotNull(premium, chat).any { it.boolean("unlimited") == true }
        val tokenBilled = body.boolean("token_based_billing") == true
        // Without a quota, "0 used" is all there is to tell.
        val creditsUsed = (premium?.number("credits_used") ?: chat?.number("credits_used"))
            ?.takeIf { it > 0 || unlimited || tokenBilled }
        val amounts = listOfNotNull(
            creditsUsed?.let { UsageAmount(AmountKind.SPEND_MONTH, it, unit = "credits") }
        )
        if (windows.isEmpty() && amounts.isEmpty() && !unlimited && !tokenBilled) {
            throw unexpected("No quota in response")
        }
        val plan = body.string("copilot_plan")?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
        return service.usage(clock.instant(), windows, amounts, plan)
    }

    private fun usedFraction(snapshot: JsonObject): Double? {
        if (snapshot.boolean("unlimited") == true) return null
        val entitlement = snapshot.number("entitlement")
        val remaining = snapshot.number("remaining")
        // Plans without this quota still send "100 % remaining" of nothing.
        if (entitlement == 0.0 && (remaining ?: 0.0) == 0.0) return null
        val percentLeft = snapshot.number("percent_remaining")
            ?: if (remaining != null && entitlement != null && entitlement > 0) remaining / entitlement * 100 else null
        // Overage while everything is reported as unused: the two contradict, so neither is shown.
        if (percentLeft == 100.0 && (snapshot.number("overage_count") ?: 0.0) > 0) return null
        return percentLeft?.let { ((100 - it) / 100).coerceIn(0.0, 1.0) }
    }

    private fun freePlanWindows(body: JsonObject): List<UsageWindow> {
        val totals = body.obj("monthly_quotas") ?: return emptyList()
        val left = body.obj("limited_user_quotas") ?: return emptyList()
        val resetsAt = body.instant("limited_user_reset_date") ?: body.instant("quota_reset_date")
        return listOf("completions" to "Completions", "chat" to "Chat").mapNotNull { (key, label) ->
            val total = totals.number(key)?.takeIf { it > 0 } ?: return@mapNotNull null
            val remaining = left.number(key) ?: return@mapNotNull null
            UsageWindow(key, label, (1 - remaining / total).coerceIn(0.0, 1.0), resetsAt)
        }
    }

    private companion object {
        const val URL = "https://api.github.com/copilot_internal/user"
    }
}
