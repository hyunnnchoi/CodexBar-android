package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.objects
import com.codexbar.android.core.network.string
import java.time.Clock
import javax.inject.Inject

class DeepSeekFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.DEEPSEEK

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val body = http.get(
            "https://api.deepseek.com/user/balance",
            mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        ).requireObject()
        // One entry per currency; adding them up would mix yuan and dollars.
        val balances = body.objects("balance_infos").mapNotNull { entry ->
            val total = entry.number("total_balance") ?: return@mapNotNull null
            UsageAmount(AmountKind.BALANCE, total, unit = entry.string("currency") ?: "USD")
        }
        if (balances.isEmpty()) throw unexpected("No balance in response")
        return service.usage(clock.instant(), amounts = balances.filter { it.value > 0 }.ifEmpty { balances.take(1) })
    }
}
