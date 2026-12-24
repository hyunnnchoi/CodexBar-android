package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.number
import java.time.Clock
import javax.inject.Inject

class PoeFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.POE

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val body = http.get(
            "https://api.poe.com/usage/current_balance",
            mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        ).requireObject()
        val points = body.number("current_point_balance") ?: throw unexpected("No balance in response")
        return service.usage(
            clock.instant(),
            amounts = listOf(UsageAmount(AmountKind.BALANCE, points, unit = "points"))
        )
    }
}
