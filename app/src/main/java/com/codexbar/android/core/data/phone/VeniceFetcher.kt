package com.codexbar.android.core.data.phone

import com.codexbar.android.core.domain.model.AiService
import com.codexbar.android.core.domain.model.AmountKind
import com.codexbar.android.core.domain.model.ProviderUsage
import com.codexbar.android.core.domain.model.UsageAmount
import com.codexbar.android.core.domain.model.UsageWindow
import com.codexbar.android.core.network.HttpJson
import com.codexbar.android.core.network.number
import com.codexbar.android.core.network.obj
import com.codexbar.android.core.network.string
import kotlinx.serialization.json.JsonObject
import java.time.Clock
import javax.inject.Inject

class VeniceFetcher @Inject constructor(
    private val http: HttpJson,
    private val clock: Clock
) : UsageFetcher {

    override val service = AiService.VENICE

    override suspend fun fetch(session: CredentialSession): ProviderUsage {
        val auth = mapOf("Authorization" to "Bearer ${session.apiKey().key}")
        val billing = http.get("$BASE/billing/balance", auth)
        // Only admin keys may read billing. Inference keys find the same balances under their limits.
        if (billing.code == 401 || billing.code == 403) {
            val data = http.get("$BASE/api_keys/rate_limits", auth).requireObject().obj("data")
                ?: throw unexpected("No data in response")
            val amounts = balances(data.obj("balances"), usd = "USD", diem = "DIEM")
            return result(emptyList(), amounts, data.obj("apiTier")?.string("id"))
        }
        val body = billing.requireObject()
        val balances = body.obj("balances")
        val diem = balances?.number("diem")
        val allowance = body.number("diemEpochAllocation")?.takeIf { it > 0 }
        val window = if (diem != null && allowance != null) {
            UsageWindow("diem", "DIEM", ((allowance - diem) / allowance).coerceIn(0.0, 1.0))
        } else {
            null
        }
        val amounts = balances(balances, usd = "usd", diem = "diem").filterNot { window != null && it.unit == "DIEM" }
        return result(listOfNotNull(window), amounts, null)
    }

    private fun result(windows: List<UsageWindow>, amounts: List<UsageAmount>, plan: String?): ProviderUsage {
        if (windows.isEmpty() && amounts.isEmpty()) throw unexpected("No balance in response")
        return service.usage(clock.instant(), windows, amounts, plan?.replaceFirstChar { it.uppercase() })
    }

    private fun balances(source: JsonObject?, usd: String, diem: String): List<UsageAmount> {
        val dollars = source?.number(usd)?.let { UsageAmount(AmountKind.BALANCE, it, unit = "USD") }
        val tokens = source?.number(diem)?.let { UsageAmount(AmountKind.BALANCE, it, unit = "DIEM") }
        val all = listOfNotNull(dollars, tokens)
        return all.filter { it.value > 0 }.ifEmpty { all.take(1) }
    }

    private companion object {
        const val BASE = "https://api.venice.ai/api/v1"
    }
}
