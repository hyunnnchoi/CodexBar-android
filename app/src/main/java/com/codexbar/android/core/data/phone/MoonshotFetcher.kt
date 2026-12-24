package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.Region
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.boolean
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import java.time.Clock
import javax.inject.Inject

/** Balance of the Kimi Open Platform. Its keys are unrelated to Kimi Code. */
class MoonshotFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.MOONSHOT

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val credential = session.apiKey()
        val isChina = credential.region == Region.CHINA
        val host = if (isChina) "api.moonshot.cn" else "api.moonshot.ai"
        val body = http.get(
            "https://$host/v1/users/me/balance",
            mapOf("Authorization" to "Bearer ${credential.key}")
        ).requireObject()
        val code = body.number("code")
        if ((code != null && code != 0.0) || body.boolean("status") == false) {
            throw unexpected("Status ${code?.toInt()}")
        }
        val balance = body.obj("data")?.number("available_balance") ?: throw unexpected("No balance in response")
        // The response names no currency; it follows from the platform.
        val unit = if (isChina) "CNY" else "USD"
        return service.usage(clock.instant(), amounts = listOf(UsageAmount(AmountKind.BALANCE, balance, unit = unit)))
    }
}
